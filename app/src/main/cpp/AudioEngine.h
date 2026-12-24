#pragma once

#include <oboe/Oboe.h>
#include <atomic>
#include <cstddef>
#include <cstdint>
#include <memory>
#include "SpscRingBuffer.h"

class AudioEngine : public oboe::AudioStreamDataCallback {

public:
    AudioEngine();
    ~AudioEngine();

    bool start();
    void pause();
    void resume();
    void stop();

    bool isPlaying() const noexcept;
    bool isPaused() const noexcept;

    size_t setAudioData(const float* samples, size_t count);
    void clearBuffer();
    void setEndOfStream(bool eos);
    bool isEndOfStream() const noexcept;
    bool isPlaybackCompleted() const noexcept;

    int64_t getPositionMs() const noexcept;
    void setBasePositionMs(int64_t positionMs) noexcept;
    void resetPosition() noexcept;

    oboe::DataCallbackResult onAudioReady(
            oboe::AudioStream* stream,
            void* audioData,
            int32_t numFrames
    ) override;

private:
    // 524,288 floats (~5.9 s of stereo 44.1 kHz audio, ~2 MB)
    static constexpr size_t BUFFER_CAPACITY = 1 << 19;
    static constexpr int32_t STREAM_SAMPLE_RATE = 44100;
    static constexpr int32_t STREAM_CHANNEL_COUNT = 2;

    std::shared_ptr<oboe::AudioStream> stream;
    SpscRingBuffer ringBuffer;

    std::atomic<bool> playing{false};
    std::atomic<bool> paused{false};
    std::atomic<bool> endOfStream{false};
    std::atomic<bool> playbackCompleted{false};

    std::atomic<int64_t> basePositionMs{0};
    std::atomic<uint64_t> framesPlayed{0};
};
