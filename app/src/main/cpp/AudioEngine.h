
#pragma once

#include <oboe/Oboe.h>
#include <atomic>
#include <memory>

class AudioEngine : public oboe::AudioStreamDataCallback {

public:
    AudioEngine() = default;
    ~AudioEngine();

    bool start();
    void stop();

    oboe::DataCallbackResult onAudioReady(
            oboe::AudioStream* stream,
            void* audioData,
            int32_t numFrames
    ) override;

private:
    std::shared_ptr<oboe::AudioStream> stream;
    std::atomic<bool> isPlaying{false};

    double phase = 0.0;
    double frequency = 440.0;
};
