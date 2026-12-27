
#include "AudioMixerEngine.h"

#include <algorithm>
#include <android/log.h>
#include <cerrno>
#include <cmath>
#include <system_error>
#include <thread>
#include <vector>

namespace {
    constexpr const char* LOG_TAG = "WaveSyncMixer";
    constexpr float HALF_PI = 1.57079632679489661923f;

    // Oboe 1.9.3 error-callback lifetime guard.
    //
    // With LowLatency + explicit sample rate + default conversion quality,
    // Oboe wraps the underlying AAudio stream in a FilterAudioStream. The
    // child AAudio stream's error callback is a raw FilterAudioStream* and
    // Oboe's detached error thread only retains the child shared_ptr, not the
    // FilterAudioStream parent. A late callback can therefore dereference a
    // destroyed FilterAudioStream (and, if the parent outlives the engine, a
    // destroyed AudioMixerEngine).
    //
    // This process-lifetime gate is installed as the Oboe error callback so
    // late callbacks safely become no-ops after the mixer is destroyed. The
    // gate itself is intentionally leaked to keep its lifetime valid for as
    // long as Oboe's retired streams can exist.
    class MixerErrorCallbackGate final : public oboe::AudioStreamErrorCallback {
    public:
        void attach(AudioMixerEngine* engine) noexcept {
            engine_.store(engine, std::memory_order_release);
        }

        void detachAndWait(AudioMixerEngine* engine) noexcept {
            AudioMixerEngine* expected = engine;
            engine_.compare_exchange_strong(
                    expected,
                    nullptr,
                    std::memory_order_acq_rel,
                    std::memory_order_acquire
            );

            while (activeCalls_.load(std::memory_order_acquire) != 0) {
                std::this_thread::yield();
            }
        }

        void onErrorBeforeClose(
                oboe::AudioStream* stream,
                oboe::Result error
        ) override {
            AudioMixerEngine* engine = nullptr;
            if (!enter(engine)) {
                return;
            }
            engine->onErrorBeforeClose(stream, error);
            leave();
        }

        void onErrorAfterClose(
                oboe::AudioStream* stream,
                oboe::Result error
        ) override {
            AudioMixerEngine* engine = nullptr;
            if (!enter(engine)) {
                return;
            }
            engine->onErrorAfterClose(stream, error);
            leave();
        }

    private:
        bool enter(AudioMixerEngine*& out) noexcept {
            AudioMixerEngine* engine =
                    engine_.load(std::memory_order_acquire);
            if (engine == nullptr) {
                return false;
            }

            activeCalls_.fetch_add(1, std::memory_order_acq_rel);

            if (engine_.load(std::memory_order_acquire) != engine) {
                activeCalls_.fetch_sub(1, std::memory_order_release);
                return false;
            }

            out = engine;
            return true;
        }

        void leave() noexcept {
            activeCalls_.fetch_sub(1, std::memory_order_release);
        }

        std::atomic<AudioMixerEngine*> engine_{nullptr};
        std::atomic<uint32_t> activeCalls_{0};
    };

    MixerErrorCallbackGate& errorGate() {
        static auto* gate = new MixerErrorCallbackGate();
        return *gate;
    }

    // Retired streams are intentionally retained for process lifetime.
    //
    // Closing/stopping an Oboe FilterAudioStream does not synchronize with
    // the detached error thread that may still hold a raw pointer to it.
    // Destroying the wrapper while that thread is unwinding causes the
    // observed low-address SIGBUS in Oboe's close/onErrorAfterClose path.
    // The objects are closed before retirement; only the C++ wrappers remain
    // so stale callbacks always dereference valid memory and are filtered by
    // the engine's stream identity checks.
    void quarantineStream(std::shared_ptr<oboe::AudioStream> stream) {
        if (!stream) {
            return;
        }

        static std::mutex* mutex = new std::mutex();
        static auto* streams =
                new std::vector<std::shared_ptr<oboe::AudioStream>>();

        std::lock_guard<std::mutex> lock(*mutex);
        streams->push_back(std::move(stream));
    }
}

static_assert(alignof(oboe::AudioStream) >= 4,
              "AudioMixerEngine stream state packs a phase into pointer bits");

AudioMixerEngine::AudioMixerEngine() {
    for (auto& slot : failedStreamSlots_) {
        slot.store(nullptr, std::memory_order_relaxed);
    }
    for (auto& slot : failedErrorSlots_) {
        slot.store(0, std::memory_order_relaxed);
    }
    for (auto& deck : decks_) {
        deck.store(nullptr, std::memory_order_relaxed);
    }
    for (auto& reduction : deckGainReductionDb_) {
        reduction.store(0.0f, std::memory_order_relaxed);
    }

    errorGate().attach(this);

    if (sem_init(&recoverySignal_, 0, 0) != 0) {
        __android_log_print(
                ANDROID_LOG_ERROR,
                LOG_TAG,
                "Failed to initialize recovery semaphore: errno=%d",
                errno
        );
        return;
    }

    recoverySemInitialized_ = true;
    recoveryWorkerAvailable_.store(true, std::memory_order_release);

    try {
        recoveryWorker_ =
                std::thread(&AudioMixerEngine::recoveryWorkerLoop, this);
    } catch (const std::system_error& error) {
        // Keep the engine usable for normal playback without a recovery
        // worker rather than letting construction unwind with the gate still
        // pointing at a partially constructed object.
        __android_log_print(
                ANDROID_LOG_ERROR,
                LOG_TAG,
                "Failed to start recovery worker: %s",
                error.what()
        );
        recoveryWorkerAvailable_.store(false, std::memory_order_release);
        recoverySemInitialized_ = false;
        sem_destroy(&recoverySignal_);
    }
}

AudioMixerEngine::~AudioMixerEngine() {
    destroying_.store(true, std::memory_order_release);
    workerStop_.store(true, std::memory_order_release);

    {
        std::lock_guard<std::mutex> lock(recoveryMutex_);
        pendingManualTickets_.clear();
    }
    automaticRecoveryPending_.store(false, std::memory_order_release);

    recoveryWaitCv_.notify_all();
    signalRecoveryWorker();

    if (recoveryWorker_.joinable()) {
        recoveryWorker_.join();
    }

    stopStream();

    // Wait for any in-flight Oboe error callbacks before tearing down the
    // atomics/semaphore they may use. Retired streams keep the gate and their
    // own wrappers alive; callbacks arriving later become no-ops.
    errorGate().detachAndWait(this);

    if (recoverySemInitialized_) {
        sem_destroy(&recoverySignal_);
        recoverySemInitialized_ = false;
    }

    for (size_t i = 0; i < MAX_DECKS; ++i) {
        setDeck(i, nullptr);
    }
}

uintptr_t AudioMixerEngine::encodeStreamState(
        oboe::AudioStream* stream,
        StreamPhase phase
) noexcept {
    return reinterpret_cast<uintptr_t>(stream) |
           static_cast<uintptr_t>(phase);
}

oboe::AudioStream* AudioMixerEngine::streamFromState(uintptr_t state) noexcept {
    return reinterpret_cast<oboe::AudioStream*>(state & STREAM_PTR_MASK);
}

AudioMixerEngine::StreamPhase AudioMixerEngine::phaseFromState(
        uintptr_t state
) noexcept {
    return static_cast<StreamPhase>(state & STREAM_PHASE_MASK);
}

bool AudioMixerEngine::anyDeckAttachedLocked() const noexcept {
    for (size_t i = 0; i < MAX_DECKS; ++i) {
        if (decks_[i].load(std::memory_order_acquire) != nullptr) {
            return true;
        }
    }
    return false;
}

bool AudioMixerEngine::activeStreamRunningLocked() noexcept {
    if (!stream_) {
        return false;
    }

    const uintptr_t state = activeStreamState_.load(std::memory_order_acquire);

    if (streamFromState(state) != stream_.get() ||
        phaseFromState(state) != StreamPhase::Running) {
        return false;
    }

    const auto oboeState = stream_->getState();
    return oboeState == oboe::StreamState::Started ||
           oboeState == oboe::StreamState::Starting ||
           oboeState == oboe::StreamState::Open;
}

void AudioMixerEngine::stopOrRetireActiveStreamLocked() {
    if (!stream_) {
        activeStreamState_.store(0, std::memory_order_release);
        return;
    }

    oboe::AudioStream* active = stream_.get();
    bool shouldClose = false;

    for (;;) {
        uintptr_t state =
                activeStreamState_.load(std::memory_order_acquire);

        if (streamFromState(state) != active) {
            // A stream that was never published as active can be closed once.
            // A different pointer here would violate the single-writer
            // invariant; do not risk a double close in that case.
            shouldClose = (state == 0);
            if (!shouldClose) {
                __android_log_print(
                        ANDROID_LOG_ERROR,
                        LOG_TAG,
                        "Active stream identity mismatch during close"
                );
            }
            break;
        }

        const StreamPhase phase = phaseFromState(state);

        if (phase == StreamPhase::Errored ||
            phase == StreamPhase::Closing) {
            // Oboe already closed this stream after an error, or another
            // transition is already closing it; never issue a second close.
            shouldClose = false;
            break;
        }

        const uintptr_t desired = encodeStreamState(
                active,
                StreamPhase::Closing
        );

        if (activeStreamState_.compare_exchange_weak(
                state,
                desired,
                std::memory_order_acq_rel,
                std::memory_order_acquire
        )) {
            shouldClose = true;
            break;
        }
    }

    activeStreamState_.store(0, std::memory_order_release);

    if (shouldClose) {
        stream_->requestStop();
        stream_->close();
        waitForCallbackReaders();
    }

    quarantineStream(std::move(stream_));
}

void AudioMixerEngine::retireErroredActiveStreamLocked() {
    if (!stream_) {
        activeStreamState_.store(0, std::memory_order_release);
        return;
    }

    // Oboe's error path already stopped and closed the child stream (and
    // FilterAudioStream::onErrorAfterClose closed the parent). Just detach the
    // stream without calling close() again.
    activeStreamState_.store(0, std::memory_order_release);
    waitForCallbackReaders();
    quarantineStream(std::move(stream_));
}

void AudioMixerEngine::drainFailedStreamRecordsLocked(
        oboe::AudioStream* activeStream,
        bool& activeErrored,
        oboe::Result& activeError
) noexcept {
    activeErrored = false;
    activeError = oboe::Result::OK;

    for (size_t i = 0; i < FAILED_STREAM_SLOTS; ++i) {
        oboe::AudioStream* failed =
                failedStreamSlots_[i].exchange(
                        nullptr,
                        std::memory_order_acq_rel
                );

        if (failed == nullptr) {
            continue;
        }

        const auto error = static_cast<oboe::Result>(
                failedErrorSlots_[i].exchange(
                        0,
                        std::memory_order_relaxed
                )
        );

        if (activeStream != nullptr && failed == activeStream) {
            activeErrored = true;
            activeError = error;
        } else {
            __android_log_print(
                    ANDROID_LOG_WARN,
                    LOG_TAG,
                    "Ignoring stale stream error callback: %s",
                    oboe::convertToText(error)
            );
        }
    }
}

bool AudioMixerEngine::openAndStartStreamLocked(bool requireDeck) {
    if (destroying_.load(std::memory_order_acquire) ||
        workerStop_.load(std::memory_order_acquire) ||
        (requireDeck && !anyDeckAttachedLocked())) {
        return false;
    }

    if (stream_) {
        // Callers must retire an existing stream before opening another one.
        stopOrRetireActiveStreamLocked();
    }

    // Ensure no data callback from a previous stream can still be running
    // while the replacement stream is published.
    waitForCallbackReaders();

    oboe::AudioStreamBuilder builder;

    builder.setDirection(oboe::Direction::Output);
    builder.setPerformanceMode(oboe::PerformanceMode::LowLatency);
    builder.setSharingMode(oboe::SharingMode::Shared);
    builder.setFormat(oboe::AudioFormat::Float);
    builder.setChannelCount(oboe::ChannelCount::Stereo);
    builder.setSampleRate(STREAM_SAMPLE_RATE);
    builder.setDataCallback(this);
    builder.setErrorCallback(&errorGate());

    auto result = builder.openStream(stream_);

    if (result != oboe::Result::OK) {
        __android_log_print(
                ANDROID_LOG_ERROR,
                LOG_TAG,
                "openStream failed: %s",
                oboe::convertToText(result)
        );

        stream_.reset();
        activeStreamState_.store(0, std::memory_order_release);
        return false;
    }

    oboe::AudioStream* newStream = stream_.get();

    activeStreamState_.store(
            encodeStreamState(newStream, StreamPhase::Starting),
            std::memory_order_release
    );

    if (destroying_.load(std::memory_order_acquire) ||
        workerStop_.load(std::memory_order_acquire) ||
        (requireDeck && !anyDeckAttachedLocked())) {
        // No deck wants playback anymore (or shutdown started); close and
        // retire the never-started stream exactly once.
        stopOrRetireActiveStreamLocked();
        return false;
    }

    result = newStream->requestStart();

    if (result != oboe::Result::OK) {
        __android_log_print(
                ANDROID_LOG_ERROR,
                LOG_TAG,
                "requestStart failed: %s",
                oboe::convertToText(result)
        );

        // An error callback may have already closed the stream; the helper
        // skips close in that case and otherwise closes it exactly once.
        stopOrRetireActiveStreamLocked();
        return false;
    }

    uintptr_t expected = encodeStreamState(
            newStream,
            StreamPhase::Starting
    );

    if (!activeStreamState_.compare_exchange_strong(
            expected,
            encodeStreamState(newStream, StreamPhase::Running),
            std::memory_order_acq_rel,
            std::memory_order_acquire
    )) {
        // Do not overwrite an Errored phase set by an Oboe callback that raced
        // with requestStart(). The stream remains active so the recovery
        // worker can retire it without double-closing.
        __android_log_print(
                ANDROID_LOG_ERROR,
                LOG_TAG,
                "Stream changed phase during start: phase=%u",
                static_cast<unsigned>(phaseFromState(expected))
        );
        return false;
    }

    __android_log_print(
            ANDROID_LOG_INFO,
            LOG_TAG,
            "Oboe stream started: sampleRate=%d channels=%d state=%s",
            newStream->getSampleRate(),
            newStream->getChannelCount(),
            oboe::convertToText(newStream->getState())
    );

    return true;
}

bool AudioMixerEngine::ensureStreamStarted(bool requireDeck) {
    std::lock_guard<std::mutex> lock(streamMutex_);

    if (destroying_.load(std::memory_order_acquire) ||
        workerStop_.load(std::memory_order_acquire)) {
        return false;
    }

    if (activeStreamRunningLocked()) {
        return true;
    }

    if (stream_) {
        const auto state = stream_->getState();

        __android_log_print(
                ANDROID_LOG_WARN,
                LOG_TAG,
                "Existing stream invalid (%s); reopening",
                oboe::convertToText(state)
        );

        stopOrRetireActiveStreamLocked();
    } else {
        activeStreamState_.store(0, std::memory_order_release);
    }

    return openAndStartStreamLocked(requireDeck);
}

bool AudioMixerEngine::performSerializedRecovery(bool manualRequest) {
    std::lock_guard<std::mutex> lock(streamMutex_);

    if (destroying_.load(std::memory_order_acquire) ||
        workerStop_.load(std::memory_order_acquire)) {
        return false;
    }

    oboe::AudioStream* active = streamFromState(
            activeStreamState_.load(std::memory_order_acquire)
    );

    bool activeErrored = false;
    oboe::Result activeError = oboe::Result::OK;

    drainFailedStreamRecordsLocked(
            active,
            activeErrored,
            activeError
    );

    if (!manualRequest) {
        if (active == nullptr || !activeErrored) {
            // A delayed callback from an old stream must not tear down a
            // newer healthy stream.
            return false;
        }

        __android_log_print(
                ANDROID_LOG_WARN,
                LOG_TAG,
                "Recovering shared stream after error: %s",
                oboe::convertToText(activeError)
        );

        retireErroredActiveStreamLocked();
    } else {
        __android_log_print(
                ANDROID_LOG_INFO,
                LOG_TAG,
                "Starting Oboe stream recovery"
        );

        stopOrRetireActiveStreamLocked();
    }

    if (!anyDeckAttachedLocked()) {
        // All decks were destroyed while recovery was pending; do not leave a
        // stale Oboe stream running.
        __android_log_print(
                ANDROID_LOG_INFO,
                LOG_TAG,
                "Skipping stream reopen: no decks attached"
        );
        return false;
    }

    if (destroying_.load(std::memory_order_acquire) ||
        workerStop_.load(std::memory_order_acquire)) {
        return false;
    }

    const bool recovered = openAndStartStreamLocked(true);

    __android_log_print(
            recovered ? ANDROID_LOG_INFO : ANDROID_LOG_ERROR,
            LOG_TAG,
            "Oboe stream recovery %s",
            recovered ? "succeeded" : "failed"
    );

    return recovered;
}

bool AudioMixerEngine::recoverStream() {
    if (destroying_.load(std::memory_order_acquire) ||
        workerStop_.load(std::memory_order_acquire) ||
        !recoveryWorkerAvailable_.load(std::memory_order_acquire)) {
        return false;
    }

    auto ticket = std::make_shared<ManualRecoveryTicket>();

    {
        std::lock_guard<std::mutex> lock(recoveryMutex_);

        if (destroying_.load(std::memory_order_acquire) ||
            workerStop_.load(std::memory_order_acquire) ||
            !recoveryWorkerAvailable_.load(std::memory_order_acquire)) {
            return false;
        }

        pendingManualTickets_.push_back(ticket);
    }

    signalRecoveryWorker();

    std::unique_lock<std::mutex> lock(recoveryMutex_);

    recoveryWaitCv_.wait(lock, [&] {
        return ticket->completed ||
               destroying_.load(std::memory_order_acquire) ||
               workerStop_.load(std::memory_order_acquire) ||
               !recoveryWorkerAvailable_.load(std::memory_order_acquire);
    });

    if (destroying_.load(std::memory_order_acquire) ||
        workerStop_.load(std::memory_order_acquire) ||
        !recoveryWorkerAvailable_.load(std::memory_order_acquire)) {
        return false;
    }

    const bool reportedSuccess = ticket->success;
    lock.unlock();

    if (!reportedSuccess) {
        return false;
    }

    // Confirm the replacement stream is still actually running at the moment
    // the Boolean is returned (it may have been stopped or errored while
    // this thread was waking up).
    std::lock_guard<std::mutex> streamLock(streamMutex_);

    if (destroying_.load(std::memory_order_acquire) ||
        workerStop_.load(std::memory_order_acquire)) {
        return false;
    }

    return activeStreamRunningLocked();
}

void AudioMixerEngine::stopStream() {
    std::lock_guard<std::mutex> lock(streamMutex_);

    automaticRecoveryPending_.store(false, std::memory_order_release);

    // Discard pending failed-stream notifications; their streams are being
    // retired below and must not trigger recovery of a later stream.
    for (size_t i = 0; i < FAILED_STREAM_SLOTS; ++i) {
        failedStreamSlots_[i].exchange(nullptr, std::memory_order_acq_rel);
        failedErrorSlots_[i].store(0, std::memory_order_relaxed);
    }

    stopOrRetireActiveStreamLocked();
    activeStreamState_.store(0, std::memory_order_release);
    waitForCallbackReaders();

    limiterEnvelope_ = 0.0f;
    for (size_t d = 0; d < MAX_DECKS; ++d) {
        deckLimiters_[d].reset();
        deckGainReductionDb_[d].store(0.0f, std::memory_order_release);
    }

    limiterActive_.store(false, std::memory_order_release);
    peakLevel_.store(0.0f, std::memory_order_release);
}

void AudioMixerEngine::signalRecoveryWorker() noexcept {
    // sem_post is non-blocking and safe to call from the Oboe error callback
    // thread; no mutex or allocation is involved.
    if (recoverySemInitialized_ &&
        recoveryWorkerAvailable_.load(std::memory_order_acquire)) {
        sem_post(&recoverySignal_);
    }
}

void AudioMixerEngine::recoveryWorkerLoop() {
    for (;;) {
        int waitResult = 0;

        do {
            waitResult = sem_wait(&recoverySignal_);
        } while (waitResult != 0 && errno == EINTR);

        if (workerStop_.load(std::memory_order_acquire)) {
            break;
        }

        if (waitResult != 0) {
            __android_log_print(
                    ANDROID_LOG_ERROR,
                    LOG_TAG,
                    "Recovery worker semaphore wait failed: errno=%d",
                    errno
            );
            {
                // Update under recoveryMutex_ so a waiter cannot miss the
                // condition change between its predicate check and wait().
                std::lock_guard<std::mutex> lock(recoveryMutex_);
                recoveryWorkerAvailable_.store(
                        false,
                        std::memory_order_release
                );
            }
            recoveryWaitCv_.notify_all();
            return;
        }

        for (;;) {
            std::vector<std::shared_ptr<ManualRecoveryTicket>> attemptTickets;
            bool automaticRequested = false;

            {
                std::lock_guard<std::mutex> lock(recoveryMutex_);

                if (destroying_.load(std::memory_order_acquire) ||
                    workerStop_.load(std::memory_order_acquire)) {
                    recoveryWaitCv_.notify_all();
                    return;
                }

                if (!pendingManualTickets_.empty()) {
                    // All manual requests queued before this attempt starts
                    // are coalesced into one serialized recovery.
                    attemptTickets.swap(pendingManualTickets_);
                } else if (automaticRecoveryPending_.exchange(
                        false,
                        std::memory_order_acq_rel
                )) {
                    automaticRequested = true;
                }
            }

            const bool manualRequested = !attemptTickets.empty();

            if (!manualRequested && !automaticRequested) {
                break;
            }

            if (manualRequested) {
                // A manual recovery does a full stop/reopen, which also
                // resolves any already-pending automatic error notification.
                automaticRecoveryPending_.store(
                        false,
                        std::memory_order_release
                );

                const bool success = performSerializedRecovery(true);

                {
                    std::lock_guard<std::mutex> lock(recoveryMutex_);

                    for (const auto& ticket : attemptTickets) {
                        ticket->success = success;
                        ticket->completed = true;
                    }
                }

                recoveryWaitCv_.notify_all();

                if (destroying_.load(std::memory_order_acquire) ||
                    workerStop_.load(std::memory_order_acquire)) {
                    return;
                }
            } else {
                performSerializedRecovery(false);
            }
        }
    }

    recoveryWaitCv_.notify_all();
}

// ============================================================
// NON-AUDIO STATE MUTATORS
// ============================================================

void AudioMixerEngine::waitForCallbackReaders() noexcept {
    while (callbackReaders_.load(std::memory_order_seq_cst) != 0) {
        std::this_thread::yield();
    }
}

void AudioMixerEngine::setDeck(
        size_t index,
        DeckAudioEngine* deck
) noexcept {
    if (index >= MAX_DECKS) {
        return;
    }

    // Remove the old pointer first.
    decks_[index].store(nullptr, std::memory_order_seq_cst);

    // Wait outside the audio callback until no callback can use the old deck.
    waitForCallbackReaders();

    // Per-deck limiter state is audio-callback-owned; safe to clear now.
    deckLimiters_[index].reset();
    deckGainReductionDb_[index].store(0.0f, std::memory_order_release);

    // Publish the new pointer only after the old pointer is safe.
    decks_[index].store(deck, std::memory_order_seq_cst);
}

void AudioMixerEngine::setCrossfader(float position) noexcept {
    crossfader_.store(
            std::clamp(position, 0.0f, 1.0f),
            std::memory_order_release
    );
}

void AudioMixerEngine::setMasterVolume(float volume) noexcept {
    masterVolume_.store(
            std::clamp(volume, 0.0f, 1.0f),
            std::memory_order_release
    );
}

float AudioMixerEngine::consumePeakLevel() noexcept {
    return peakLevel_.exchange(0.0f, std::memory_order_acq_rel);
}

bool AudioMixerEngine::isLimiterActive() const noexcept {
    return limiterActive_.load(std::memory_order_acquire);
}

float AudioMixerEngine::consumeDeckGainReductionDb(size_t deckIndex) noexcept {
    if (deckIndex >= MAX_DECKS) {
        return 0.0f;
    }
    return deckGainReductionDb_[deckIndex].exchange(
            0.0f,
            std::memory_order_acq_rel
    );
}

size_t AudioMixerEngine::readSpectrumSamples(
        float* dest,
        size_t maxSamples
) noexcept {
    if (dest == nullptr || maxSamples < 2) {
        return 0;
    }

    const size_t framesRead =
            spectrumBuffer_.readStereoFrames(dest, maxSamples / 2);

    return framesRead * 2;
}

void AudioMixerEngine::setRecordingCaptureEnabled(bool enabled) noexcept {
    if (enabled) {
        if (recordingCaptureEnabled_.load(std::memory_order_seq_cst)) {
            return;
        }

        droppedRecordFrames_.store(0, std::memory_order_release);
        recordingCaptureEnabled_.store(true, std::memory_order_seq_cst);
    } else {
        recordingCaptureEnabled_.store(false, std::memory_order_seq_cst);

        // Wait for any in-flight audio-callback capture write to finish.
        // The audio callback never waits.
        while (captureWriters_.load(std::memory_order_seq_cst) != 0) {
            std::this_thread::yield();
        }
    }
}

void AudioMixerEngine::clearRecordingBuffer() noexcept {
    // Stop capture and quiesce the audio-callback producer first. The caller
    // must also ensure the single recording consumer is not reading.
    setRecordingCaptureEnabled(false);

    recordBuffer_.clear();
    droppedRecordFrames_.store(0, std::memory_order_release);
}

size_t AudioMixerEngine::readRecordedSamples(
        float* dest,
        size_t maxSamples
) noexcept {
    if (dest == nullptr || maxSamples < 2) {
        return 0;
    }

    // Read complete stereo frames only.
    const size_t maxFrames = maxSamples / 2;

    const size_t framesRead =
            recordBuffer_.readStereoFrames(dest, maxFrames);

    return framesRead * 2;
}

uint64_t AudioMixerEngine::getDroppedRecordedFrames() const noexcept {
    return droppedRecordFrames_.load(std::memory_order_acquire);
}

// ============================================================
// OBOE CALLBACKS
// ============================================================

void AudioMixerEngine::onErrorBeforeClose(
        oboe::AudioStream* stream,
        oboe::Result /* error */
) {
    if (stream == nullptr) {
        return;
    }

    uintptr_t current = activeStreamState_.load(std::memory_order_acquire);

    for (;;) {
        if (streamFromState(current) != stream) {
            // Delayed callback from a stream that is no longer active.
            break;
        }

        const StreamPhase phase = phaseFromState(current);

        if (phase == StreamPhase::Errored ||
            phase == StreamPhase::Closing) {
            break;
        }

        const uintptr_t desired = encodeStreamState(
                stream,
                StreamPhase::Errored
        );

        if (activeStreamState_.compare_exchange_weak(
                current,
                desired,
                std::memory_order_acq_rel,
                std::memory_order_acquire
        )) {
            break;
        }
    }
}

void AudioMixerEngine::onErrorAfterClose(
        oboe::AudioStream* stream,
        oboe::Result error
) {
    if (stream == nullptr) {
        return;
    }

    // Mark the active stream as errored if it is still the one active. This is
    // a lock-free CAS; another stream's state is never modified.
    uintptr_t current = activeStreamState_.load(std::memory_order_acquire);

    for (;;) {
        if (streamFromState(current) != stream) {
            break;
        }

        const StreamPhase phase = phaseFromState(current);

        if (phase == StreamPhase::Errored ||
            phase == StreamPhase::Closing) {
            break;
        }

        const uintptr_t desired = encodeStreamState(
                stream,
                StreamPhase::Errored
        );

        if (activeStreamState_.compare_exchange_weak(
                current,
                desired,
                std::memory_order_acq_rel,
                std::memory_order_acquire
        )) {
            break;
        }
    }

    // Record failed stream identity/error without locking, allocation, close,
    // or recovery work. All teardown/reopen work belongs to the worker.
    const uint32_t slot = failedStreamWriteIndex_.fetch_add(
            1,
            std::memory_order_relaxed
    ) % FAILED_STREAM_SLOTS;

    failedErrorSlots_[slot].store(
            static_cast<int>(error),
            std::memory_order_relaxed
    );

    failedStreamSlots_[slot].store(
            stream,
            std::memory_order_release
    );

    if (destroying_.load(std::memory_order_acquire) ||
        workerStop_.load(std::memory_order_acquire) ||
        !recoveryWorkerAvailable_.load(std::memory_order_acquire)) {
        return;
    }

    automaticRecoveryPending_.store(true, std::memory_order_release);
    signalRecoveryWorker();
}

// ============================================================
// REAL-TIME AUDIO CALLBACK
// ============================================================

oboe::DataCallbackResult AudioMixerEngine::onAudioReady(
        oboe::AudioStream* audioStream,
        void* audioData,
        int32_t numFrames
) {
    // Enter callback reader section before loading any deck pointers.
    callbackReaders_.fetch_add(1, std::memory_order_seq_cst);

    auto* output = static_cast<float*>(audioData);

    const int32_t channels = audioStream->getChannelCount();

    if (channels <= 0 || numFrames <= 0) {
        callbackReaders_.fetch_sub(1, std::memory_order_seq_cst);
        return oboe::DataCallbackResult::Continue;
    }

    const size_t totalFrames = static_cast<size_t>(numFrames);
    const size_t totalSamples =
            totalFrames * static_cast<size_t>(channels);

    std::fill(output, output + totalSamples, 0.0f);

    const float xf = crossfader_.load(std::memory_order_acquire);

    const float crossGains[MAX_DECKS] = {
            std::cos(xf * HALF_PI),
            std::sin(xf * HALF_PI)
    };

    const float targetMaster =
            masterVolume_.load(std::memory_order_acquire);

    // Process complete frames per chunk so stereo frames are never split.
    const size_t maxChunkFrames =
            std::max<size_t>(1, SCRATCH_SIZE / static_cast<size_t>(channels));

    size_t frameOffset = 0;
    float blockPeak = 0.0f;
    bool blockLimited = false;
    std::array<float, MAX_DECKS> deckBlockGr{};
    std::array<bool, MAX_DECKS> deckActive{};

    while (frameOffset < totalFrames) {
        const size_t chunkFrames =
                std::min(maxChunkFrames, totalFrames - frameOffset);
        const size_t chunkSamples =
                chunkFrames * static_cast<size_t>(channels);
        const size_t offset =
                frameOffset * static_cast<size_t>(channels);

        for (size_t d = 0; d < MAX_DECKS; ++d) {
            DeckAudioEngine* deck =
                    decks_[d].load(std::memory_order_seq_cst);

            if (deck == nullptr || !deck->isPlaying()) {
                continue;
            }

            const size_t readCount = deck->readSamplesForMix(
                    scratchBuffer_.data(),
                    chunkSamples,
                    channels
            );

            if (readCount == 0) {
                continue;
            }

            deckActive[d] = true;

            const float targetGain =
                    deck->getVolume() * crossGains[d];

            float currentGain = smoothedDeckGain_[d];

            if (channels == 2) {
                for (size_t i = 0; i + 1 < readCount; i += 2) {
                    float left = scratchBuffer_[i];
                    float right = scratchBuffer_[i + 1];

                    deck->processEqStereo(left, right);
                    deck->processEffectsStereo(left, right);

                    // Per-deck stereo-linked safety limiter sits after
                    // EQ/effects and before deck volume and crossfader.
                    const float grDb =
                            deckLimiters_[d].processStereo(left, right);
                    if (grDb > deckBlockGr[d]) {
                        deckBlockGr[d] = grDb;
                    }

                    currentGain +=
                            (targetGain - currentGain) *
                            GAIN_SMOOTH_COEFF;

                    output[offset + i] += left * currentGain;
                    output[offset + i + 1] += right * currentGain;
                }
            } else {
                // Unexpected mono layout: process through the same
                // stereo-linked detector so gain reduction stays identical.
                for (size_t i = 0; i < readCount; ++i) {
                    float left = scratchBuffer_[i];
                    float right = left;

                    deck->processEqStereo(left, right);
                    deck->processEffectsStereo(left, right);

                    const float grDb =
                            deckLimiters_[d].processStereo(left, right);
                    if (grDb > deckBlockGr[d]) {
                        deckBlockGr[d] = grDb;
                    }

                    currentGain +=
                            (targetGain - currentGain) *
                            GAIN_SMOOTH_COEFF;

                    output[offset + i] += left * currentGain;
                }
            }

            smoothedDeckGain_[d] = currentGain;
        }

        for (size_t i = 0; i < chunkSamples; ++i) {
            smoothedMasterGain_ +=
                    (targetMaster - smoothedMasterGain_) *
                    GAIN_SMOOTH_COEFF;

            float sample =
                    output[offset + i] * smoothedMasterGain_;

            const float absSample = std::fabs(sample);

            if (absSample > limiterEnvelope_) {
                limiterEnvelope_ +=
                        (absSample - limiterEnvelope_) *
                        LIMITER_ATTACK;
            } else {
                limiterEnvelope_ +=
                        (absSample - limiterEnvelope_) *
                        LIMITER_RELEASE;
            }

            if (limiterEnvelope_ > LIMITER_THRESHOLD) {
                const float gainReduction =
                        LIMITER_THRESHOLD / limiterEnvelope_;

                sample *= gainReduction;
                blockLimited = true;
            }

            sample = std::clamp(sample, -1.0f, 1.0f);
            output[offset + i] = sample;

            const float outAbs = std::fabs(sample);

            if (outAbs > blockPeak) {
                blockPeak = outAbs;
            }
        }

        frameOffset += chunkFrames;
    }

    for (size_t d = 0; d < MAX_DECKS; ++d) {
        if (!deckActive[d]) {
            // Clear stale telemetry once a deck pauses or stops feeding.
            deckGainReductionDb_[d].store(
                    0.0f,
                    std::memory_order_release
            );
            continue;
        }
        float previousGr = deckGainReductionDb_[d].load(
                std::memory_order_relaxed
        );
        while (deckBlockGr[d] > previousGr &&
               !deckGainReductionDb_[d].compare_exchange_weak(
                       previousGr,
                       deckBlockGr[d],
                       std::memory_order_release,
                       std::memory_order_relaxed
               )) {
        }
    }

    float previousPeak =
            peakLevel_.load(std::memory_order_relaxed);

    while (blockPeak > previousPeak &&
           !peakLevel_.compare_exchange_weak(
                   previousPeak,
                   blockPeak,
                   std::memory_order_release,
                   std::memory_order_relaxed
           )) {
    }

    limiterActive_.store(blockLimited, std::memory_order_release);

    // Always-on lock-free tap of the final stereo master output after the
    // limiter. The audio callback only copies into a preallocated SPSC ring;
    // FFT and band processing happen on a non-realtime consumer thread.
    // If the consumer is stalled the ring drops new frames rather than
    // blocking the audio callback.
    if (channels == 2 && totalSamples >= 2) {
        spectrumBuffer_.writeStereoFrames(output, totalFrames);
    }

    // Capture final stereo master output after the limiter.
    if (channels == 2 &&
        totalSamples >= 2 &&
        recordingCaptureEnabled_.load(std::memory_order_seq_cst)) {

        captureWriters_.fetch_add(1, std::memory_order_seq_cst);

        if (recordingCaptureEnabled_.load(std::memory_order_seq_cst)) {
            const size_t writtenFrames =
                    recordBuffer_.writeStereoFrames(
                            output,
                            totalFrames
                    );

            if (writtenFrames < totalFrames) {
                const uint64_t droppedFrames =
                        static_cast<uint64_t>(
                                totalFrames - writtenFrames
                        );

                droppedRecordFrames_.fetch_add(
                        droppedFrames,
                        std::memory_order_relaxed
                );
            }
        }

        captureWriters_.fetch_sub(1, std::memory_order_seq_cst);
    }

    callbackReaders_.fetch_sub(1, std::memory_order_seq_cst);

    return oboe::DataCallbackResult::Continue;
}
