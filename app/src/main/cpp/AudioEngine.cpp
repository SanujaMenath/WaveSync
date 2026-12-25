#include "AudioEngine.h"
#include <algorithm>

AudioEngine::AudioEngine()
    : ringBuffer(BUFFER_CAPACITY) {}

AudioEngine::~AudioEngine() {
    stop();
}

bool AudioEngine::start() {
    if (playing.load(std::memory_order_acquire)) {
        if (paused.load(std::memory_order_acquire)) {
            resume();
        }
        return true;
    }

    oboe::AudioStreamBuilder builder;

    builder.setDirection(oboe::Direction::Output);
    builder.setPerformanceMode(oboe::PerformanceMode::LowLatency);
    builder.setSharingMode(oboe::SharingMode::Shared);
    builder.setFormat(oboe::AudioFormat::Float);
    builder.setChannelCount(oboe::ChannelCount::Stereo);
    builder.setSampleRate(STREAM_SAMPLE_RATE);
    builder.setDataCallback(this);

    auto result = builder.openStream(stream);

    if (result != oboe::Result::OK) {
        return false;
    }

    result = stream->requestStart();

    if (result != oboe::Result::OK) {
        stream->close();
        stream.reset();
        return false;
    }

    playbackCompleted.store(false, std::memory_order_release);
    paused.store(false, std::memory_order_release);
    playing.store(true, std::memory_order_release);
    return true;
}

void AudioEngine::pause() {
    if (!playing.load(std::memory_order_acquire) ||
        paused.load(std::memory_order_acquire)) {
        return;
    }

    if (stream) {
        auto result = stream->requestPause();
        if (result == oboe::Result::OK) {
            paused.store(true, std::memory_order_release);
        }
    }
}

void AudioEngine::resume() {
    if (!playing.load(std::memory_order_acquire) ||
        !paused.load(std::memory_order_acquire)) {
        return;
    }

    if (stream) {
        auto result = stream->requestStart();
        if (result == oboe::Result::OK) {
            paused.store(false, std::memory_order_release);
        }
    }
}

void AudioEngine::stop() {
    playing.store(false, std::memory_order_release);
    paused.store(false, std::memory_order_release);

    if (stream) {
        stream->requestStop();
        stream->close();
        stream.reset();
    }

    ringBuffer.clear();
    endOfStream.store(false, std::memory_order_release);
    playbackCompleted.store(false, std::memory_order_release);
    framesPlayed.store(0, std::memory_order_release);
    basePositionMs.store(0, std::memory_order_release);
}

bool AudioEngine::isPlaying() const noexcept {
    return playing.load(std::memory_order_acquire) &&
           !paused.load(std::memory_order_acquire);
}

bool AudioEngine::isPaused() const noexcept {
    return paused.load(std::memory_order_acquire);
}

size_t AudioEngine::setAudioData(const float* samples, size_t count) {
    if (samples == nullptr || count == 0) {
        return 0;
    }
    return ringBuffer.write(samples, count);
}

void AudioEngine::clearBuffer() {
    ringBuffer.clear();
    endOfStream.store(false, std::memory_order_release);
    playbackCompleted.store(false, std::memory_order_release);
}

void AudioEngine::setEndOfStream(bool eos) {
    endOfStream.store(eos, std::memory_order_release);
    if (!eos) {
        playbackCompleted.store(false, std::memory_order_release);
    }
}

bool AudioEngine::isEndOfStream() const noexcept {
    return endOfStream.load(std::memory_order_acquire);
}

bool AudioEngine::isPlaybackCompleted() const noexcept {
    return playbackCompleted.load(std::memory_order_acquire);
}

int64_t AudioEngine::getPositionMs() const noexcept {
    const uint64_t frames = framesPlayed.load(std::memory_order_acquire);
    const int64_t baseMs = basePositionMs.load(std::memory_order_acquire);
    const int64_t elapsedMs = static_cast<int64_t>(
            (frames * 1000ULL) / static_cast<uint64_t>(STREAM_SAMPLE_RATE)
    );
    return baseMs + elapsedMs;
}

void AudioEngine::setBasePositionMs(int64_t positionMs) noexcept {
    basePositionMs.store(positionMs >= 0 ? positionMs : 0, std::memory_order_release);
    framesPlayed.store(0, std::memory_order_release);
}

void AudioEngine::resetPosition() noexcept {
    basePositionMs.store(0, std::memory_order_release);
    framesPlayed.store(0, std::memory_order_release);
}

oboe::DataCallbackResult AudioEngine::onAudioReady(
        oboe::AudioStream* audioStream,
        void* audioData,
        int32_t numFrames
) {
    auto* output = static_cast<float*>(audioData);
    const int32_t channels = audioStream->getChannelCount();
    const size_t required = static_cast<size_t>(numFrames) *
                            static_cast<size_t>(channels);

    const size_t samplesRead = ringBuffer.read(output, required);

    if (samplesRead > 0 && channels > 0) {
        const uint64_t framesRead = static_cast<uint64_t>(samplesRead / static_cast<size_t>(channels));
        framesPlayed.fetch_add(framesRead, std::memory_order_release);
    }

    if (samplesRead < required) {
        std::fill(output + samplesRead, output + required, 0.0f);
    }

    if (samplesRead == 0 &&
        endOfStream.load(std::memory_order_acquire) &&
        ringBuffer.availableToRead() == 0) {
        playbackCompleted.store(true, std::memory_order_release);
    }

    return oboe::DataCallbackResult::Continue;
}
