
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

    // Quiesce the consumer before touching SPSC indices or reader state.
    // The decoder producer is stopped by the Kotlin controller (joined) or
    // is the caller.
    quiesceMixConsumer();

    ringBuffer_.clear();

    eq_.requestReset();
    effects_.requestStateReset();

    endOfStream_.store(false, std::memory_order_release);
    playbackCompleted_.store(false, std::memory_order_release);

    basePositionMs_.store(0, std::memory_order_release);
    resetReaderState();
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

void DeckAudioEngine::setRate(float rate) noexcept {
    if (!std::isfinite(rate)) {
        rate = 1.0f;
    }
    targetRate_.store(
            std::clamp(rate, MIN_RATE, MAX_RATE),
            std::memory_order_release
    );
}

float DeckAudioEngine::getRate() const noexcept {
    return targetRate_.load(std::memory_order_acquire);
}

void DeckAudioEngine::resetReaderState() noexcept {
    fifoHead_ = 0;
    fifoCount_ = 0;
    readerPrimed_ = false;
    tailFinished_ = false;
    prevFrameL_ = 0.0f;
    prevFrameR_ = 0.0f;
    prev2FrameL_ = 0.0f;
    prev2FrameR_ = 0.0f;
    phase_ = 0.0;
    currentRate_ = static_cast<double>(targetRate_.load(std::memory_order_acquire));
    if (!std::isfinite(currentRate_)) currentRate_ = 1.0;
    currentRate_ = std::clamp(currentRate_, static_cast<double>(MIN_RATE),
                              static_cast<double>(MAX_RATE));
    exactSourceFrames_ = 0.0;
    sourceFramesPlayed_.store(0, std::memory_order_release);
    resetExactPosition_.store(false, std::memory_order_release);
    fadeRemaining_ = FADE_FRAMES;
}

void DeckAudioEngine::setEqGains(
        float lowDb,
        float lowMidDb,
        float midDb,
        float highMidDb,
        float highDb
) noexcept {
    eq_.setGains(
            lowDb,
            lowMidDb,
            midDb,
            highMidDb,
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

void DeckAudioEngine::fillInterpFifoFromRing() noexcept {
    if (fifoCount_ >= INTERP_FIFO_FRAMES) return;

    const size_t availableFrames = ringBuffer_.availableToRead() / 2;
    if (availableFrames == 0) return;

    const size_t freeFrames = INTERP_FIFO_FRAMES - fifoCount_;
    const size_t toRead = std::min(freeFrames, availableFrames);
    const size_t writeIndex = (fifoHead_ + fifoCount_) % INTERP_FIFO_FRAMES;
    const size_t firstChunk = std::min(toRead, INTERP_FIFO_FRAMES - writeIndex);

    const size_t readFirst = ringBuffer_.readStereoFrames(
            &interpFifo_[writeIndex * 2],
            firstChunk
    );
    size_t totalRead = readFirst;

    if (readFirst == firstChunk && toRead > firstChunk) {
        const size_t readSecond = ringBuffer_.readStereoFrames(
                &interpFifo_[0],
                toRead - firstChunk
        );
        totalRead += readSecond;
    }

    fifoCount_ += totalRead;
}

bool DeckAudioEngine::popInterpFrame(float& left, float& right) noexcept {
    if (fifoCount_ == 0) return false;
    left = interpFifo_[fifoHead_ * 2];
    right = interpFifo_[fifoHead_ * 2 + 1];
    fifoHead_ = (fifoHead_ + 1) % INTERP_FIFO_FRAMES;
    fifoCount_ -= 1;
    return true;
}

void DeckAudioEngine::peekInterpFrame(
        size_t offset,
        float& left,
        float& right
) const noexcept {
    const size_t idx = (fifoHead_ + offset) % INTERP_FIFO_FRAMES;
    left = interpFifo_[idx * 2];
    right = interpFifo_[idx * 2 + 1];
}

float DeckAudioEngine::cubicHermite(
        float y0,
        float y1,
        float y2,
        float y3,
        float t
) noexcept {
    const float t2 = t * t;
    const float t3 = t2 * t;
    const float value = 0.5f * (
            (2.0f * y1) +
            (-y0 + y2) * t +
            (2.0f * y0 - 5.0f * y1 + 4.0f * y2 - y3) * t2 +
            (-y0 + 3.0f * y1 - 3.0f * y2 + y3) * t3
    );
    if (!std::isfinite(value)) return 0.0f;
    return value;
}

size_t DeckAudioEngine::renderResampledStereo(
        float* dest,
        size_t outFrames
) noexcept {
    if (dest == nullptr || outFrames == 0) return 0;

    if (resetExactPosition_.exchange(false, std::memory_order_acq_rel)) {
        exactSourceFrames_ = 0.0;
    }

    size_t produced = 0;
    bool waitingForData = false;

    while (produced < outFrames) {
        // Advance integer source frame whenever accumulated phase crosses 1.
        while (phase_ >= 1.0) {
            float nextL = 0.0f;
            float nextR = 0.0f;
            if (!popInterpFrame(nextL, nextR)) {
                fillInterpFifoFromRing();
                if (!popInterpFrame(nextL, nextR)) {
                    const bool eos =
                            endOfStream_.load(std::memory_order_acquire);
                    if (eos && ringBuffer_.availableToRead() / 2 == 0) {
                        tailFinished_ = true;
                    } else {
                        waitingForData = true;
                    }
                    break;
                }
            }
            prev2FrameL_ = prevFrameL_;
            prev2FrameR_ = prevFrameR_;
            prevFrameL_ = nextL;
            prevFrameR_ = nextR;
            phase_ -= 1.0;
        }
        if (tailFinished_) break;
        if (waitingForData) break;

        if (!readerPrimed_) {
            if (fifoCount_ == 0) fillInterpFifoFromRing();
            float firstL = 0.0f;
            float firstR = 0.0f;
            if (!popInterpFrame(firstL, firstR)) {
                const bool eos = endOfStream_.load(std::memory_order_acquire);
                if (eos && ringBuffer_.availableToRead() / 2 == 0) {
                    tailFinished_ = true;
                }
                break;
            }
            prevFrameL_ = firstL;
            prevFrameR_ = firstR;
            prev2FrameL_ = firstL;
            prev2FrameR_ = firstR;
            phase_ = 0.0;
            readerPrimed_ = true;
        }

        if (fifoCount_ == 0) fillInterpFifoFromRing();
        const bool eos = endOfStream_.load(std::memory_order_acquire);
        if (fifoCount_ == 0 && !eos) {
            // Decoder producer has not supplied the next interpolation tap yet.
            break;
        }

        float p2L = prevFrameL_;
        float p2R = prevFrameR_;
        float p3L = prevFrameL_;
        float p3R = prevFrameR_;
        if (fifoCount_ >= 1) {
            peekInterpFrame(0, p2L, p2R);
            if (fifoCount_ >= 2) {
                peekInterpFrame(1, p3L, p3R);
            } else {
                p3L = p2L;
                p3R = p2R;
            }
        }

        double target = static_cast<double>(
                targetRate_.load(std::memory_order_acquire));
        if (!std::isfinite(target)) target = 1.0;
        target = std::clamp(target, static_cast<double>(MIN_RATE),
                            static_cast<double>(MAX_RATE));
        currentRate_ += (target - currentRate_) * RATE_SMOOTH_COEFF;
        if (!std::isfinite(currentRate_)) currentRate_ = target;
        currentRate_ = std::clamp(currentRate_, static_cast<double>(MIN_RATE),
                                  static_cast<double>(MAX_RATE));

        const float t = static_cast<float>(phase_);
        float left = cubicHermite(prev2FrameL_, prevFrameL_, p2L, p3L, t);
        float right = cubicHermite(prev2FrameR_, prevFrameR_, p2R, p3R, t);

        if (fadeRemaining_ > 0) {
            const float gain = 1.0f -
                    static_cast<float>(fadeRemaining_ - 1) /
                    static_cast<float>(FADE_FRAMES);
            left *= gain;
            right *= gain;
            fadeRemaining_ -= 1;
        }

        dest[produced * 2] = left;
        dest[produced * 2 + 1] = right;
        produced += 1;

        exactSourceFrames_ += currentRate_;
        phase_ += currentRate_;
    }

    // Detect completion once the EOS flag is set, the ring is drained, the
    // prefetched FIFO is empty and any remaining interpolation phase has been
    // consumed. This consumes the final interpolation tail before completing.
    if (endOfStream_.load(std::memory_order_acquire) &&
        ringBuffer_.availableToRead() / 2 == 0 &&
        fifoCount_ == 0) {
        if ((!readerPrimed_) || phase_ >= 1.0) {
            tailFinished_ = true;
        }
    }

    const uint64_t publishedFrames =
            exactSourceFrames_ > 0.0
                    ? static_cast<uint64_t>(exactSourceFrames_)
                    : 0ULL;
    sourceFramesPlayed_.store(publishedFrames, std::memory_order_release);

    if (tailFinished_) {
        tailFinished_ = false;
        playbackCompleted_.store(true, std::memory_order_release);
        playing_.store(false, std::memory_order_seq_cst);
    }

    return produced;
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
        const size_t producedFrames = renderResampledStereo(dest, count / 2);
        readCount = producedFrames * 2;
    } else {
        // Output stream is configured stereo; retain a safe fallback for any
        // unexpected channel layout without invoking the fractional reader.
        readCount = ringBuffer_.read(dest, count);
        if (readCount > 0) {
            const uint64_t frames = static_cast<uint64_t>(readCount) /
                    static_cast<uint64_t>(channels);
            sourceFramesPlayed_.fetch_add(frames, std::memory_order_relaxed);
            if (endOfStream_.load(std::memory_order_acquire) &&
                ringBuffer_.availableToRead() == 0) {
                playbackCompleted_.store(true, std::memory_order_release);
                playing_.store(false, std::memory_order_seq_cst);
            }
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
    resetReaderState();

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
            sourceFramesPlayed_.load(std::memory_order_acquire);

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

    sourceFramesPlayed_.store(0, std::memory_order_release);
    resetExactPosition_.store(true, std::memory_order_release);
}

void DeckAudioEngine::resetPosition() noexcept {
    basePositionMs_.store(0, std::memory_order_release);
    sourceFramesPlayed_.store(0, std::memory_order_release);
    resetExactPosition_.store(true, std::memory_order_release);
}
