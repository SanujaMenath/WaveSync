
#pragma once

#include <atomic>
#include <cstddef>
#include <cstdint>

#include "DeckEffects.h"
#include "SpscRingBuffer.h"
#include "ThreeBandEQ.h"

class DeckAudioEngine {
public:
    DeckAudioEngine();
    ~DeckAudioEngine() = default;

    void start();
    void pause();
    void resume();
    void stop();

    bool isPlaying() const noexcept;
    bool isPaused() const noexcept;

    void setVolume(float volume) noexcept;
    float getVolume() const noexcept;

    void setEqGains(
            float lowDb,
            float midDb,
            float highDb
    ) noexcept;

    void processEqStereo(float& left, float& right) noexcept;

    void setFilter(
            bool enabled,
            int mode,
            float cutoffNorm
    ) noexcept;

    void setEcho(
            bool enabled,
            float delayMs,
            float feedback,
            float mix
    ) noexcept;

    void setReverb(
            bool enabled,
            float roomSize,
            float decay,
            float mix
    ) noexcept;

    void setFlanger(
            bool enabled,
            float rateHz,
            float depth,
            float mix
    ) noexcept;

    void resetEffects() noexcept;
    void processEffectsStereo(float& left, float& right) noexcept;

    size_t writeSamples(
            const float* samples,
            size_t count
    ) noexcept;

    size_t readSamplesForMix(
            float* dest,
            size_t count,
            int32_t channels
    ) noexcept;

    /**
     * Resets the deck's buffered audio and DSP state.
     * Internally quiesces the audio-callback consumer (never blocks the audio
     * callback) before clearing the SPSC indices. The caller must ensure the
     * decoder producer is inactive or is the calling thread.
     */
    void clearBuffer() noexcept;

    void setEndOfStream(bool eos) noexcept;
    bool isEndOfStream() const noexcept;
    bool isPlaybackCompleted() const noexcept;

    int64_t getPositionMs() const noexcept;
    void setBasePositionMs(int64_t positionMs) noexcept;
    void resetPosition() noexcept;

    static constexpr int32_t STREAM_SAMPLE_RATE = 44100;

private:
    static constexpr size_t BUFFER_CAPACITY = 1 << 19;

    // Must be called from a non-audio thread. Sets playing_ false and waits
    // until any in-flight audio-callback read of the ring buffer has exited.
    void quiesceMixConsumer() noexcept;

    SpscRingBuffer ringBuffer_;

    ThreeBandEQ eq_;
    DeckEffects effects_;

    std::atomic<bool> playing_{false};
    std::atomic<bool> paused_{false};
    std::atomic<bool> endOfStream_{false};
    std::atomic<bool> playbackCompleted_{false};

    // Counts audio-callback sections currently accessing ringBuffer_.
    // Audio callback only increments/decrements; never waits.
    std::atomic<uint32_t> mixReaders_{0};

    std::atomic<float> volume_{1.0f};

    std::atomic<int64_t> basePositionMs_{0};
    std::atomic<uint64_t> framesPlayed_{0};
};
