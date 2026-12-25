
#include "AudioMixerEngine.h"

#include <algorithm>
#include <android/log.h>
#include <cmath>
#include <thread>

namespace {
    constexpr const char* LOG_TAG = "WaveSyncMixer";
    constexpr float HALF_PI = 1.57079632679489661923f;
}

AudioMixerEngine::~AudioMixerEngine() {
    stopStream();

    for (size_t i = 0; i < MAX_DECKS; ++i) {
        setDeck(i, nullptr);
    }
}

bool AudioMixerEngine::openAndStartStreamLocked() {
    oboe::AudioStreamBuilder builder;

    builder.setDirection(oboe::Direction::Output);
    builder.setPerformanceMode(oboe::PerformanceMode::LowLatency);
    builder.setSharingMode(oboe::SharingMode::Shared);
    builder.setFormat(oboe::AudioFormat::Float);
    builder.setChannelCount(oboe::ChannelCount::Stereo);
    builder.setSampleRate(STREAM_SAMPLE_RATE);
    builder.setDataCallback(this);
    builder.setErrorCallback(this);

    auto result = builder.openStream(stream_);

    if (result != oboe::Result::OK) {
        __android_log_print(
                ANDROID_LOG_ERROR,
                LOG_TAG,
                "openStream failed: %s",
                oboe::convertToText(result)
        );

        stream_.reset();
        streamRunning_.store(false, std::memory_order_release);
        return false;
    }

    result = stream_->requestStart();

    if (result != oboe::Result::OK) {
        __android_log_print(
                ANDROID_LOG_ERROR,
                LOG_TAG,
                "requestStart failed: %s",
                oboe::convertToText(result)
        );

        stream_->close();
        stream_.reset();
        streamRunning_.store(false, std::memory_order_release);
        return false;
    }

    streamRunning_.store(true, std::memory_order_release);

    __android_log_print(
            ANDROID_LOG_INFO,
            LOG_TAG,
            "Oboe stream started: sampleRate=%d channels=%d state=%s",
            stream_->getSampleRate(),
            stream_->getChannelCount(),
            oboe::convertToText(stream_->getState())
    );

    return true;
}

bool AudioMixerEngine::ensureStreamStarted() {
    std::lock_guard<std::mutex> lock(streamMutex_);

    if (streamRunning_.load(std::memory_order_acquire) && stream_) {
        const auto state = stream_->getState();

        if (state == oboe::StreamState::Started ||
            state == oboe::StreamState::Starting ||
            state == oboe::StreamState::Open) {
            return true;
        }

        __android_log_print(
                ANDROID_LOG_WARN,
                LOG_TAG,
                "Existing stream invalid (%s); reopening",
                oboe::convertToText(state)
        );

        stream_->close();
        waitForCallbackReaders();
        stream_.reset();

        streamRunning_.store(false, std::memory_order_release);
    }

    return openAndStartStreamLocked();
}

bool AudioMixerEngine::recoverStream() {
    bool expected = false;

    if (!recovering_.compare_exchange_strong(
            expected,
            true,
            std::memory_order_acq_rel
    )) {
        return false;
    }

    bool recovered = false;

    {
        std::lock_guard<std::mutex> lock(streamMutex_);

        bool anyDeckAttached = false;
        for (size_t i = 0; i < MAX_DECKS; ++i) {
            if (decks_[i].load(std::memory_order_acquire) != nullptr) {
                anyDeckAttached = true;
                break;
            }
        }

        if (!anyDeckAttached) {
            // All decks were destroyed while recovery was pending; do not
            // leave a stale Oboe stream running.
            streamRunning_.store(false, std::memory_order_release);

            if (stream_) {
                stream_->requestStop();
                stream_->close();
                stream_.reset();
            }

            recovering_.store(false, std::memory_order_release);
            return false;
        }

        __android_log_print(
                ANDROID_LOG_INFO,
                LOG_TAG,
                "Starting Oboe stream recovery"
        );

        streamRunning_.store(false, std::memory_order_release);

        if (stream_) {
            stream_->requestStop();
            stream_->close();
            stream_.reset();
        }

        recovered = openAndStartStreamLocked();
    }

    recovering_.store(false, std::memory_order_release);

    __android_log_print(
            recovered ? ANDROID_LOG_INFO : ANDROID_LOG_ERROR,
            LOG_TAG,
            "Oboe stream recovery %s",
            recovered ? "succeeded" : "failed"
    );

    return recovered;
}

void AudioMixerEngine::stopStream() {
    std::lock_guard<std::mutex> lock(streamMutex_);

    streamRunning_.store(false, std::memory_order_release);

    if (stream_) {
        stream_->requestStop();
        stream_->close();
        waitForCallbackReaders();
        stream_.reset();

        __android_log_print(
                ANDROID_LOG_INFO,
                LOG_TAG,
                "Oboe stream stopped and closed"
        );
    }

    limiterEnvelope_ = 0.0f;

    limiterActive_.store(false, std::memory_order_release);
    peakLevel_.store(0.0f, std::memory_order_release);
}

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

void AudioMixerEngine::onErrorBeforeClose(
        oboe::AudioStream* /* stream */,
        oboe::Result error
) {
    __android_log_print(
            ANDROID_LOG_WARN,
            LOG_TAG,
            "onErrorBeforeClose: %s",
            oboe::convertToText(error)
    );

    streamRunning_.store(false, std::memory_order_release);
}

void AudioMixerEngine::onErrorAfterClose(
        oboe::AudioStream* /* stream */,
        oboe::Result error
) {
    __android_log_print(
            ANDROID_LOG_WARN,
            LOG_TAG,
            "onErrorAfterClose: %s",
            oboe::convertToText(error)
    );

    streamRunning_.store(false, std::memory_order_release);

    if (error == oboe::Result::ErrorDisconnected) {
        recoverStream();
    }
}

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

            const float targetGain =
                    deck->getVolume() * crossGains[d];

            float currentGain = smoothedDeckGain_[d];

            if (channels == 2) {
                for (size_t i = 0; i + 1 < readCount; i += 2) {
                    float left = scratchBuffer_[i];
                    float right = scratchBuffer_[i + 1];

                    deck->processEqStereo(left, right);
                    deck->processEffectsStereo(left, right);

                    currentGain +=
                            (targetGain - currentGain) *
                            GAIN_SMOOTH_COEFF;

                    output[offset + i] += left * currentGain;
                    output[offset + i + 1] += right * currentGain;
                }
            } else {
                for (size_t i = 0; i < readCount; ++i) {
                    currentGain +=
                            (targetGain - currentGain) *
                            GAIN_SMOOTH_COEFF;

                    output[offset + i] +=
                            scratchBuffer_[i] * currentGain;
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
