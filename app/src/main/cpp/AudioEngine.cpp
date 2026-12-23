
#include "AudioEngine.h"
#include <cmath>

AudioEngine::~AudioEngine() {
    stop();
}

bool AudioEngine::start() {
    if (isPlaying.load()) {
        return true;
    }

    oboe::AudioStreamBuilder builder;

    builder.setDirection(oboe::Direction::Output);
    builder.setPerformanceMode(oboe::PerformanceMode::LowLatency);
    builder.setSharingMode(oboe::SharingMode::Shared);
    builder.setFormat(oboe::AudioFormat::Float);
    builder.setChannelCount(oboe::ChannelCount::Stereo);
    builder.setDataCallback(this);

    oboe::Result result = builder.openStream(stream);

    if (result != oboe::Result::OK) {
        return false;
    }

    phase = 0.0;
    result = stream->requestStart();

    if (result != oboe::Result::OK) {
        stream->close();
        stream.reset();
        return false;
    }

    isPlaying.store(true);
    return true;
}

void AudioEngine::stop() {
    isPlaying.store(false);

    if (stream) {
        stream->requestStop();
        stream->close();
        stream.reset();
    }
}

oboe::DataCallbackResult AudioEngine::onAudioReady(
        oboe::AudioStream* audioStream,
        void* audioData,
        int32_t numFrames
) {
    auto* output = static_cast<float*>(audioData);

    const int32_t channels = audioStream->getChannelCount();
    const double sampleRate = audioStream->getSampleRate();
    const double phaseIncrement = 2.0 * M_PI * frequency / sampleRate;

    constexpr float amplitude = 0.15f;

    for (int32_t frame = 0; frame < numFrames; ++frame) {
        float sample = amplitude * static_cast<float>(sin(phase));

        for (int32_t channel = 0; channel < channels; ++channel) {
            output[frame * channels + channel] = sample;
        }

        phase += phaseIncrement;

        if (phase >= 2.0 * M_PI) {
            phase -= 2.0 * M_PI;
        }
    }

    return oboe::DataCallbackResult::Continue;
}
