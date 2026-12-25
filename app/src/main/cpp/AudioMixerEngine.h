
#pragma once

#include <oboe/Oboe.h>
#include <array>
#include <atomic>
#include <cstddef>
#include <cstdint>
#include <memory>
#include <mutex>

#include "DeckAudioEngine.h"

class AudioMixerEngine : public oboe::AudioStreamDataCallback,
                         public oboe::AudioStreamErrorCallback {
public:
    AudioMixerEngine() = default;
    ~AudioMixerEngine() override;

    bool ensureStreamStarted();
    bool recoverStream();
    void stopStream();

    // Call only from a non-realtime thread.
    // Detaching waits until the audio callback has stopped using the old deck.
    void setDeck(size_t index, DeckAudioEngine* deck) noexcept;

    void setCrossfader(float position) noexcept;
    void setMasterVolume(float volume) noexcept;

    float consumePeakLevel() noexcept;
    bool isLimiterActive() const noexcept;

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

    void onErrorBeforeClose(
            oboe::AudioStream* stream,
            oboe::Result error
    ) override;

    void onErrorAfterClose(
            oboe::AudioStream* stream,
            oboe::Result error
    ) override;

private:
    bool openAndStartStreamLocked();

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

    std::atomic<bool> streamRunning_{false};
    std::atomic<bool> recovering_{false};

    std::array<std::atomic<DeckAudioEngine*>, MAX_DECKS> decks_{};

    // Number of callbacks currently accessing deck pointers.
    // Modified atomically. Never waited on from the audio callback.
    std::atomic<uint32_t> callbackReaders_{0};

    std::array<float, SCRATCH_SIZE> scratchBuffer_{};

    std::atomic<float> crossfader_{0.5f};
    std::atomic<float> masterVolume_{0.8f};

    std::atomic<float> peakLevel_{0.0f};
    std::atomic<bool> limiterActive_{false};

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
    std::array<float, MAX_DECKS> smoothedDeckGain_{0.7071f, 0.7071f};
    float smoothedMasterGain_{0.8f};
    float limiterEnvelope_{0.0f};
};
