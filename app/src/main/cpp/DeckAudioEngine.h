
#pragma once

#include <atomic>
#include <cstddef>
#include <cstdint>

#include "DeckEffects.h"
#include "SpscRingBuffer.h"
#include "FiveBandEQ.h"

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

    // Playback rate target (1.0 = original speed). Clamped to [0.5, 1.5].
    // Smoothing happens on the audio thread so changes are click-free.
    void setRate(float rate) noexcept;
    float getRate() const noexcept;

    void setEqGains(
            float lowDb,
            float lowMidDb,
            float midDb,
            float highMidDb,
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

    /**
     * Rate-aware fractional reader. In the normal stereo path this performs
     * 4-point cubic interpolation over source frames buffered in the ring,
     * advances at the smoothed playback rate, applies a short seek fade-in,
     * and updates the source-frame position clock. The ring is still consumed
     * inside the mixReaders_ quiesce handshake.
     */
    size_t readSamplesForMix(
            float* dest,
            size_t count,
            int32_t channels
    ) noexcept;

    /**
     * Resets the deck's buffered audio, resampler phase/history and DSP state.
     * Internally quiesces the audio-callback consumer (never blocks the audio
     * callback) before clearing the SPSC indices. The caller must ensure the
     * decoder producer is inactive or is the calling thread.
     */
    void clearBuffer() noexcept;

    void setEndOfStream(bool eos) noexcept;
    bool isEndOfStream() const noexcept;
    bool isPlaybackCompleted() const noexcept;

    // Position in source-track milliseconds: base + source frames played
    // (44,100 Hz normalised frames), advanced by playback rate per output
    // frame. Independent of output frames when tempo != 1.0.
    int64_t getPositionMs() const noexcept;
    void setBasePositionMs(int64_t positionMs) noexcept;
    void resetPosition() noexcept;

    static constexpr int32_t STREAM_SAMPLE_RATE = 44100;
    static constexpr float MIN_RATE = 0.5f;
    static constexpr float MAX_RATE = 1.5f;

private:
    static constexpr size_t BUFFER_CAPACITY = 1 << 19;
    static constexpr size_t INTERP_FIFO_FRAMES = 64;
    static constexpr uint32_t FADE_FRAMES = 220; // ~5 ms at 44.1 kHz
    static constexpr double RATE_SMOOTH_COEFF = 0.0015; // ~15 ms time constant

    // Must be called from a non-audio thread. Sets playing_ false and waits
    // until any in-flight audio-callback read of the ring buffer has exited.
    void quiesceMixConsumer() noexcept;

    void resetReaderState() noexcept;
    void fillInterpFifoFromRing() noexcept;
    bool popInterpFrame(float& left, float& right) noexcept;
    void peekInterpFrame(size_t offset, float& left, float& right) const noexcept;
    size_t renderResampledStereo(float* dest, size_t outFrames) noexcept;
    static float cubicHermite(float y0, float y1, float y2, float y3, float t) noexcept;

    SpscRingBuffer ringBuffer_;

    FiveBandEQ eq_;
    DeckEffects effects_;

    std::atomic<bool> playing_{false};
    std::atomic<bool> paused_{false};
    std::atomic<bool> endOfStream_{false};
    std::atomic<bool> playbackCompleted_{false};

    // Counts audio-callback sections currently accessing ringBuffer_.
    // Audio callback only increments/decrements; never waits.
    std::atomic<uint32_t> mixReaders_{0};

    std::atomic<float> volume_{1.0f};
    std::atomic<float> targetRate_{1.0f};

    std::atomic<int64_t> basePositionMs_{0};
    std::atomic<uint64_t> sourceFramesPlayed_{0};
    std::atomic<bool> resetExactPosition_{false};

    // Audio-thread reader state. Reset only after quiescing the consumer.
    float interpFifo_[INTERP_FIFO_FRAMES * 2]{};
    size_t fifoHead_{0};
    size_t fifoCount_{0};
    bool readerPrimed_{false};
    bool tailFinished_{false};
    float prevFrameL_{0.0f};
    float prevFrameR_{0.0f};
    float prev2FrameL_{0.0f};
    float prev2FrameR_{0.0f};
    double phase_{0.0};
    double currentRate_{1.0};
    double exactSourceFrames_{0.0};
    uint32_t fadeRemaining_{0};
};
