
#pragma once

#include <algorithm>
#include <atomic>
#include <cstddef>
#include <limits>
#include <vector>

/**
 * Lock-free Single Producer Single Consumer ring buffer.
 *
 * Thread safety:
 * - Exactly one producer may call write methods.
 * - Exactly one consumer may call read methods.
 * - clear() is ONLY safe when both producer and consumer are inactive.
 * - No allocations or locks occur during read/write operations.
 *
 * Stereo methods operate on complete interleaved L/R frames.
 */
class SpscRingBuffer {
public:
    explicit SpscRingBuffer(size_t capacityPowerOfTwo)
            : capacity_(nextPowerOfTwo(capacityPowerOfTwo)),
              mask_(capacity_ - 1),
              buffer_(capacity_, 0.0f) {}

    size_t capacity() const noexcept {
        return capacity_;
    }

    size_t availableToRead() const noexcept {
        const size_t write =
                writeIndex_.load(std::memory_order_acquire);

        const size_t read =
                readIndex_.load(std::memory_order_relaxed);

        return write - read;
    }

    size_t availableToWrite() const noexcept {
        const size_t write =
                writeIndex_.load(std::memory_order_relaxed);

        const size_t read =
                readIndex_.load(std::memory_order_acquire);

        return capacity_ - (write - read);
    }

    // Generic sample write. Returns number of samples written.
    size_t write(const float* data, size_t count) noexcept {
        if (data == nullptr || count == 0) {
            return 0;
        }

        const size_t write =
                writeIndex_.load(std::memory_order_relaxed);

        const size_t read =
                readIndex_.load(std::memory_order_acquire);

        const size_t available = capacity_ - (write - read);
        const size_t toWrite = std::min(count, available);

        for (size_t i = 0; i < toWrite; ++i) {
            buffer_[(write + i) & mask_] = data[i];
        }

        writeIndex_.store(
                write + toWrite,
                std::memory_order_release
        );

        return toWrite;
    }

    // Generic sample read. Returns number of samples read.
    size_t read(float* dest, size_t count) noexcept {
        if (dest == nullptr || count == 0) {
            return 0;
        }

        const size_t read =
                readIndex_.load(std::memory_order_relaxed);

        const size_t write =
                writeIndex_.load(std::memory_order_acquire);

        const size_t available = write - read;
        const size_t toRead = std::min(count, available);

        for (size_t i = 0; i < toRead; ++i) {
            dest[i] = buffer_[(read + i) & mask_];
        }

        readIndex_.store(
                read + toRead,
                std::memory_order_release
        );

        return toRead;
    }

    /**
     * Writes interleaved stereo audio.
     *
     * frameCount represents stereo frames, not individual samples.
     * Each frame contains [Left, Right].
     *
     * Returns complete frames written.
     */
    size_t writeStereoFrames(
            const float* interleavedData,
            size_t frameCount
    ) noexcept {
        if (interleavedData == nullptr || frameCount == 0) {
            return 0;
        }

        const size_t write =
                writeIndex_.load(std::memory_order_relaxed);

        const size_t read =
                readIndex_.load(std::memory_order_acquire);

        const size_t available = capacity_ - (write - read);

        // Never split a stereo frame.
        const size_t availableFrames = available / 2;
        const size_t framesToWrite =
                std::min(frameCount, availableFrames);

        const size_t samplesToWrite = framesToWrite * 2;

        for (size_t i = 0; i < samplesToWrite; ++i) {
            buffer_[(write + i) & mask_] = interleavedData[i];
        }

        writeIndex_.store(
                write + samplesToWrite,
                std::memory_order_release
        );

        return framesToWrite;
    }

    /**
     * Reads interleaved stereo audio.
     *
     * Returns complete stereo frames read.
     */
    size_t readStereoFrames(
            float* interleavedDestination,
            size_t frameCount
    ) noexcept {
        if (interleavedDestination == nullptr || frameCount == 0) {
            return 0;
        }

        const size_t read =
                readIndex_.load(std::memory_order_relaxed);

        const size_t write =
                writeIndex_.load(std::memory_order_acquire);

        const size_t available = write - read;

        const size_t availableFrames = available / 2;
        const size_t framesToRead =
                std::min(frameCount, availableFrames);

        const size_t samplesToRead = framesToRead * 2;

        for (size_t i = 0; i < samplesToRead; ++i) {
            interleavedDestination[i] =
                    buffer_[(read + i) & mask_];
        }

        readIndex_.store(
                read + samplesToRead,
                std::memory_order_release
        );

        return framesToRead;
    }

    /**
     * IMPORTANT:
     * Call only after the producer and consumer have stopped accessing
     * this buffer. This method is NOT safe during concurrent read/write.
     */
    void clear() noexcept {
        readIndex_.store(0, std::memory_order_relaxed);
        writeIndex_.store(0, std::memory_order_relaxed);
    }

private:
    static size_t nextPowerOfTwo(size_t n) noexcept {
        if (n < 2) {
            return 2;
        }

        size_t power = 1;

        while (power < n) {
            if (power > std::numeric_limits<size_t>::max() / 2) {
                return 0;
            }

            power <<= 1;
        }

        return power;
    }

    const size_t capacity_;
    const size_t mask_;
    std::vector<float> buffer_;

    alignas(64) std::atomic<size_t> readIndex_{0};
    alignas(64) std::atomic<size_t> writeIndex_{0};
};
