
#include "DeckAudioEngine.h"

#include <algorithm>
#include <cmath>
#include <thread>

DeckAudioEngine::DeckAudioEngine()
        : ringBuffer_(BUFFER_CAPACITY) {
}

void DeckAudioEngine::start() {
    playing_.store(true, std::memory_order_seq_cst);
    paused_.store(false, std::memory_order_release);
    playbackCompleted_.store(false, std::memory_order_release);
}

void DeckAudioEngine::pause() {
    // Stop new ring-buffer reads first, then let any in-flight callback read
    // finish naturally. Never block the audio callback.
    playing_.store(false, std::memory_order_seq_cst);
    paused_.store(true, std::memory_order_release);
}

void DeckAudioEngine::resume() {
    paused_.store(false, std::memory_order_release);
    playing_.store(true, std::memory_order_seq_cst);
}

void DeckAudioEngine::stop() {
    paused_.store(false, std::memory_order_release);

    // Quiesce the consumer before touching SPSC indices. The decoder producer
    // is stopped by the Kotlin controller (joined) or is the caller.
    quiesceMixConsumer();

    ringBuffer_.clear();

    eq_.requestReset();
    effects_.requestStateReset();

    endOfStream_.store(false, std::memory_order_release);
    playbackCompleted_.store(false, std::memory_order_release);

    resetPosition();
}

void DeckAudioEngine::quiesceMixConsumer() noexcept {
    playing_.store(false, std::memory_order_seq_cst);

    while (mixReaders_.load(std::memory_order_seq_cst) != 0) {
        std::this_thread::yield();
    }
}

bool DeckAudioEngine::isPlaying() const noexcept {
    return playing_.load(std::memory_order_seq_cst);
}

bool DeckAudioEngine::isPaused() const noexcept {
    return paused_.load(std::memory_order_acquire);
}

void DeckAudioEngine::setVolume(float volume) noexcept {
    volume_.store(
            std::clamp(volume, 0.0f, 1.0f),
            std::memory_order_release
    );
}

float DeckAudioEngine::getVolume() const noexcept {
    return volume_.load(std::memory_order_acquire);
}

void DeckAudioEngine::setEqGains(
        float lowDb,
        float midDb,
        float highDb
) noexcept {
    eq_.setGains(
            lowDb,
            midDb,
            highDb,
            static_cast<float>(STREAM_SAMPLE_RATE)
    );
}

void DeckAudioEngine::processEqStereo(
        float& left,
        float& right
) noexcept {
    // Pending reset requests are applied inside the audio-thread path.
    eq_.processStereo(left, right);
}

void DeckAudioEngine::setFilter(
        bool enabled,
        int mode,
        float cutoffNorm
) noexcept {
    effects_.setFilter(enabled, mode, cutoffNorm);
}

void DeckAudioEngine::setEcho(
        bool enabled,
        float delayMs,
        float feedback,
        float mix
) noexcept {
    effects_.setEcho(enabled, delayMs, feedback, mix);
}

void DeckAudioEngine::setReverb(
        bool enabled,
        float roomSize,
        float decay,
        float mix
) noexcept {
    effects_.setReverb(enabled, roomSize, decay, mix);
}

void DeckAudioEngine::setFlanger(
        bool enabled,
        float rateHz,
        float depth,
        float mix
) noexcept {
    effects_.setFlanger(enabled, rateHz, depth, mix);
}

void DeckAudioEngine::resetEffects() noexcept {
    // Thread-safe: only publishes atomic parameters and a reset request.
    // DSP buffers are cleared later on the audio callback thread.
    effects_.resetAll();
}

void DeckAudioEngine::processEffectsStereo(
        float& left,
        float& right
) noexcept {
    // Pending reset requests are applied on this audio callback thread.
    effects_.processStereo(left, right);
}

size_t DeckAudioEngine::writeSamples(
        const float* samples,
        size_t count
) noexcept {
    if (samples == nullptr || count < 2) {
        return 0;
    }

    // The decoder normalizes output to interleaved stereo frames. Always write
    // complete L/R frames so ring indices never become misaligned.
    const size_t frameCount = count / 2;

    const size_t writtenFrames =
            ringBuffer_.writeStereoFrames(samples, frameCount);

    return writtenFrames * 2;
}

size_t DeckAudioEngine::readSamplesForMix(
        float* dest,
        size_t count,
        int32_t channels
) noexcept {
    if (dest == nullptr || count == 0 || channels <= 0) {
        return 0;
    }

    if (!playing_.load(std::memory_order_seq_cst)) {
        return 0;
    }

    // Dekker-style handshake with clearBuffer()/stop(): the audio callback
    // never waits, it only announces that it is inside the consumer section.
    mixReaders_.fetch_add(1, std::memory_order_seq_cst);

    if (!playing_.load(std::memory_order_seq_cst)) {
        mixReaders_.fetch_sub(1, std::memory_order_seq_cst);
        return 0;
    }

    size_t readCount = 0;

    if (channels == 2) {
        const size_t framesRead =
                ringBuffer_.readStereoFrames(dest, count / 2);
        readCount = framesRead * 2;
    } else {
        readCount = ringBuffer_.read(dest, count);
    }

    if (readCount > 0) {
        const uint64_t frames =
                static_cast<uint64_t>(readCount) /
                static_cast<uint64_t>(channels);

        framesPlayed_.fetch_add(frames, std::memory_order_relaxed);

        if (endOfStream_.load(std::memory_order_acquire) &&
            ringBuffer_.availableToRead() == 0) {

            playbackCompleted_.store(true, std::memory_order_release);
            playing_.store(false, std::memory_order_seq_cst);
        }
    }

    mixReaders_.fetch_sub(1, std::memory_order_seq_cst);

    return readCount;
}

void DeckAudioEngine::clearBuffer() noexcept {
    // Quiesce the audio-callback consumer before touching SPSC indices.
    // The producer (decoder thread / caller) must not be writing concurrently.
    quiesceMixConsumer();

    ringBuffer_.clear();

    eq_.requestReset();
    effects_.requestStateReset();

    endOfStream_.store(false, std::memory_order_release);
    playbackCompleted_.store(false, std::memory_order_release);
}

void DeckAudioEngine::setEndOfStream(bool eos) noexcept {
    endOfStream_.store(eos, std::memory_order_release);
}

bool DeckAudioEngine::isEndOfStream() const noexcept {
    return endOfStream_.load(std::memory_order_acquire);
}

bool DeckAudioEngine::isPlaybackCompleted() const noexcept {
    return playbackCompleted_.load(std::memory_order_acquire);
}

int64_t DeckAudioEngine::getPositionMs() const noexcept {
    const uint64_t frames =
            framesPlayed_.load(std::memory_order_acquire);

    const int64_t base =
            basePositionMs_.load(std::memory_order_acquire);

    const int64_t elapsedMs =
            static_cast<int64_t>(
                    frames * 1000ULL /
                    static_cast<uint64_t>(STREAM_SAMPLE_RATE)
            );

    return base + elapsedMs;
}

void DeckAudioEngine::setBasePositionMs(int64_t positionMs) noexcept {
    basePositionMs_.store(
            std::max<int64_t>(0, positionMs),
            std::memory_order_release
    );

    framesPlayed_.store(0, std::memory_order_release);
}

void DeckAudioEngine::resetPosition() noexcept {
    basePositionMs_.store(0, std::memory_order_release);
    framesPlayed_.store(0, std::memory_order_release);
}
