
#pragma once

#include <oboe/Oboe.h>
#include <array>
#include <atomic>
#include <condition_variable>
#include <cstddef>
#include <cstdint>
#include <memory>
#include <mutex>
#include <semaphore.h>
#include <thread>
#include <vector>

#include "DeckAudioEngine.h"
#include "DeckLimiter.h"

class AudioMixerEngine : public oboe::AudioStreamDataCallback,
                         public oboe::AudioStreamErrorCallback {
public:
    AudioMixerEngine();
    ~AudioMixerEngine() override;

    // Returns true only when the shared output stream is open and started.
    // When requireDeck is true, refuses to open a stream if no deck is
    // attached. Recording capture passes false so it can still start the
    // shared output stream for silence when independent of deck playback.
    bool ensureStreamStarted(bool requireDeck = true);

    // Manual/route-change recovery.
    // Serializes with automatic error recovery and only returns true after the
    // replacement stream was actually opened and started, and is still in a
    // running phase when this function returns. Returns false when no deck is
    // attached, when recovery fails, or when the mixer is shutting down.
    bool recoverStream();

    void stopStream();

    // Call only from a non-realtime thread.
    // Detaching waits until the audio callback has stopped using the old deck.
    void setDeck(size_t index, DeckAudioEngine* deck) noexcept;

    void setCrossfader(float position) noexcept;
    void setMasterVolume(float volume) noexcept;

    float consumePeakLevel() noexcept;
    bool isLimiterActive() const noexcept;

    // Consumes the maximum per-deck safety limiter gain reduction (in dB,
    // positive) observed since the last read by the non-audio UI thread.
    float consumeDeckGainReductionDb(size_t deckIndex) noexcept;

    // Lock-free tap of the final (post-limiter) stereo master mix for the
    // spectrum analyzer. Call from one non-realtime consumer thread only.
    size_t readSpectrumSamples(float* dest, size_t maxSamples) noexcept;

    void setRecordingCaptureEnabled(bool enabled) noexcept;
    void clearRecordingBuffer() noexcept;
    size_t readRecordedSamples(float* dest, size_t maxSamples) noexcept;
    uint64_t getDroppedRecordedFrames() const noexcept;

    oboe::DataCallbackResult onAudioReady(
            oboe::AudioStream* stream,
            void* audioData,
            int32_t numFrames
    ) override;

    // These callbacks run on Oboe's error thread. They must remain lock-free,
    // non-blocking, and must not perform stream recovery or teardown.
    void onErrorBeforeClose(
            oboe::AudioStream* stream,
            oboe::Result error
    ) override;

    void onErrorAfterClose(
            oboe::AudioStream* stream,
            oboe::Result error
    ) override;

private:
    // Low two bits of activeStreamState_ hold the stream lifecycle phase.
    // AudioStream allocations are at least 4-byte aligned.
    enum class StreamPhase : uintptr_t {
        Starting = 0,
        Running = 1,
        Errored = 2,
        Closing = 3,
    };

    static constexpr uintptr_t STREAM_PHASE_MASK = static_cast<uintptr_t>(3u);
    static constexpr uintptr_t STREAM_PTR_MASK = ~STREAM_PHASE_MASK;

    static uintptr_t encodeStreamState(
            oboe::AudioStream* stream,
            StreamPhase phase
    ) noexcept;

    static oboe::AudioStream* streamFromState(uintptr_t state) noexcept;
    static StreamPhase phaseFromState(uintptr_t state) noexcept;

    // All stream lifecycle changes (open/start/stop/close/retire) are
    // serialized by streamMutex_.
    bool openAndStartStreamLocked(bool requireDeck);
    void stopOrRetireActiveStreamLocked();
    void retireErroredActiveStreamLocked();
    bool anyDeckAttachedLocked() const noexcept;
    bool activeStreamRunningLocked() noexcept;

    void drainFailedStreamRecordsLocked(
            oboe::AudioStream* activeStream,
            bool& activeErrored,
            oboe::Result& activeError
    ) noexcept;

    bool performSerializedRecovery(bool manualRequest);

    void recoveryWorkerLoop();
    void signalRecoveryWorker() noexcept;

    void waitForCallbackReaders() noexcept;

    static constexpr size_t MAX_DECKS = 2;
    static constexpr size_t SCRATCH_SIZE = 4096;
    static constexpr int32_t STREAM_SAMPLE_RATE =
            DeckAudioEngine::STREAM_SAMPLE_RATE;

    static constexpr float GAIN_SMOOTH_COEFF = 0.002f;

    static constexpr float LIMITER_THRESHOLD = 0.95f;
    static constexpr float LIMITER_ATTACK = 0.05f;
    static constexpr float LIMITER_RELEASE = 0.0003f;

    std::mutex streamMutex_;
    std::shared_ptr<oboe::AudioStream> stream_;

    // Pointer to the active Oboe stream plus its lifecycle phase. This is the
    // only stream state read by the Oboe error callbacks; it is lock-free.
    std::atomic<uintptr_t> activeStreamState_{0};

    // Lock-free error notification from onErrorAfterClose to the recovery
    // worker. Oboe error callbacks may run concurrently for old/new streams.
    static constexpr size_t FAILED_STREAM_SLOTS = 32;
    std::array<std::atomic<oboe::AudioStream*>, FAILED_STREAM_SLOTS>
            failedStreamSlots_{};
    std::array<std::atomic<int>, FAILED_STREAM_SLOTS> failedErrorSlots_{};
    std::atomic<uint32_t> failedStreamWriteIndex_{0};

    // Dedicated recovery worker and manual-request completion tracking.
    std::mutex recoveryMutex_;
    std::condition_variable recoveryWaitCv_;
    sem_t recoverySignal_{};
    bool recoverySemInitialized_ = false;
    std::thread recoveryWorker_;

    std::atomic<bool> recoveryWorkerAvailable_{false};
    std::atomic<bool> automaticRecoveryPending_{false};
    std::atomic<bool> destroying_{false};
    std::atomic<bool> workerStop_{false};

    // One completion ticket per manual recovery caller. Requests queued
    // before the worker starts an attempt share that attempt's ticket result
    // (duplicate suppression); requests arriving during an attempt trigger a
    // serialized follow-up attempt. Fields are guarded by recoveryMutex_.
    struct ManualRecoveryTicket {
        bool completed = false;
        bool success = false;
    };

    std::vector<std::shared_ptr<ManualRecoveryTicket>>
            pendingManualTickets_;

    std::array<std::atomic<DeckAudioEngine*>, MAX_DECKS> decks_{};

    // Number of callbacks currently accessing deck pointers.
    // Modified atomically. Never waited on from the audio callback.
    std::atomic<uint32_t> callbackReaders_{0};

    std::array<float, SCRATCH_SIZE> scratchBuffer_{};

    std::atomic<float> crossfader_{0.5f};
    std::atomic<float> masterVolume_{0.8f};

    std::atomic<float> peakLevel_{0.0f};
    std::atomic<bool> limiterActive_{false};
    std::array<std::atomic<float>, MAX_DECKS> deckGainReductionDb_{};

    static constexpr size_t RECORD_BUFFER_CAPACITY = 1 << 19;
    static constexpr size_t SPECTRUM_BUFFER_CAPACITY = 1 << 14;

    SpscRingBuffer recordBuffer_{RECORD_BUFFER_CAPACITY};
    SpscRingBuffer spectrumBuffer_{SPECTRUM_BUFFER_CAPACITY};

    std::atomic<bool> recordingCaptureEnabled_{false};
    std::atomic<uint64_t> droppedRecordFrames_{0};

    // Audio-callback recording writers currently inside the capture section.
    // Used by non-audio threads to quiesce capture before clearing the ring.
    std::atomic<uint32_t> captureWriters_{0};

    // Audio-callback-owned state.
    std::array<DeckLimiter, MAX_DECKS> deckLimiters_{
            DeckLimiter(DeckLimiter::SAMPLE_RATE),
            DeckLimiter(DeckLimiter::SAMPLE_RATE)
    };
    std::array<float, MAX_DECKS> smoothedDeckGain_{0.7071f, 0.7071f};
    float smoothedMasterGain_{0.8f};
    float limiterEnvelope_{0.0f};
};
