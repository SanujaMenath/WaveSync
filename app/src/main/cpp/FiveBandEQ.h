#pragma once

#include <algorithm>
#include <array>
#include <atomic>
#include <cmath>
#include <cstdint>
#include <mutex>

/**
 * Real-time safe stereo 5-band equalizer using RBJ biquad filters:
 * - Band 0: Low Shelf  (60 Hz, Q = 0.7071)
 * - Band 1: Peaking    (230 Hz, Q = 1.0)
 * - Band 2: Peaking    (910 Hz, Q = 1.0)
 * - Band 3: Peaking    (3600 Hz, Q = 1.0)
 * - Band 4: High Shelf (14000 Hz, Q = 0.7071)
 * Range: -12 dB .. +12 dB per band.
 *
 * Thread safety:
 * - setGains() computes the complete biquad coefficient set on the calling
 *   (non-audio) thread and publishes it through a three-slot, wait-free
 *   triple buffer. The writer-side mutex only serializes concurrent non-audio
 *   callers; the audio callback never locks, waits, allocates or logs.
 * - The audio thread owns its filter states and active coefficients. A new
 *   snapshot updates the smoothing target without clearing filter state.
 * - requestReset() defers clearing filter state to the audio callback.
 * - NaN/non-finite gains, sample rates and coefficients are sanitized safely.
 */
class FiveBandEQ {
public:
    static constexpr int BAND_COUNT = 5;
    static constexpr float MIN_GAIN_DB = -12.0f;
    static constexpr float MAX_GAIN_DB = 12.0f;

    static constexpr float LOW_SHELF_FREQ_HZ = 60.0f;
    static constexpr float LOW_MID_FREQ_HZ = 230.0f;
    static constexpr float MID_FREQ_HZ = 910.0f;
    static constexpr float HIGH_MID_FREQ_HZ = 3600.0f;
    static constexpr float HIGH_SHELF_FREQ_HZ = 14000.0f;

    static constexpr float LOW_SHELF_Q = 0.7071f;
    static constexpr float PEAKING_Q = 1.0f;
    static constexpr float HIGH_SHELF_Q = 0.7071f;

    static constexpr float DEFAULT_SAMPLE_RATE = 44100.0f;

    FiveBandEQ() noexcept {
        setGains(0.0f, 0.0f, 0.0f, 0.0f, 0.0f, DEFAULT_SAMPLE_RATE);
    }

    /**
     * Thread-safe gain publication. Computes coefficients on the calling
     * thread and makes them available to the audio callback lock-free.
     */
    void setGains(
            float lowDb,
            float lowMidDb,
            float midDb,
            float highMidDb,
            float highDb,
            float sampleRate
    ) noexcept {
        const float gains[BAND_COUNT] = {
                lowDb, lowMidDb, midDb, highMidDb, highDb
        };
        const float safeSampleRate =
                (std::isfinite(sampleRate) && sampleRate > 8000.0f)
                ? sampleRate
                : DEFAULT_SAMPLE_RATE;

        const CoeffSet next = makeCoeffSet(gains, safeSampleRate);

        std::lock_guard<std::mutex> lock(writerMutex_);
        const uint32_t writeSlot = writerSlot_;
        slots_[writeSlot] = next;
        const uint32_t previous = shared_.exchange(
                packSlot(writeSlot, true),
                std::memory_order_acq_rel
        );
        writerSlot_ = previous & SLOT_MASK;
    }

    /**
     * Thread-safe request to clear filter state. The actual clear happens on
     * the audio callback thread.
     */
    void requestReset() noexcept {
        resetRequested_.store(true, std::memory_order_release);
    }

    /**
     * Processes one stereo frame in-place inside the real-time audio callback.
     */
    void processStereo(float& left, float& right) noexcept {
        if (resetRequested_.exchange(false, std::memory_order_acq_rel)) {
            resetState();
        }

        const uint32_t published = shared_.load(std::memory_order_acquire);
        if (published & FRESH_BIT) {
            const uint32_t previous = shared_.exchange(
                    packSlot(readerSlot_, false),
                    std::memory_order_acq_rel
            );
            if (previous & FRESH_BIT) {
                readerSlot_ = previous & SLOT_MASK;
                target_ = slots_[readerSlot_];

                if (!hasCoefficients_) {
                    active_ = target_;
                    hasCoefficients_ = true;
                    smoothing_ = false;
                } else {
                    smoothing_ = true;
                }
            }
        }

        if (smoothing_) {
            smoothCoefficients();
        }

        float l = left;
        float r = right;
        for (int band = 0; band < BAND_COUNT; ++band) {
            l = processBiquad(l, active_.bands[band], stateL_[band]);
            r = processBiquad(r, active_.bands[band], stateR_[band]);
        }
        left = l;
        right = r;
    }

private:
    struct BiquadCoeffs {
        float b0 = 1.0f;
        float b1 = 0.0f;
        float b2 = 0.0f;
        float a1 = 0.0f;
        float a2 = 0.0f;
    };

    struct BiquadState {
        float z1 = 0.0f;
        float z2 = 0.0f;
    };

    struct CoeffSet {
        std::array<BiquadCoeffs, BAND_COUNT> bands{};
    };

    static constexpr uint32_t SLOT_MASK = 0x3u;
    static constexpr uint32_t FRESH_BIT = 0x4u;
    static constexpr float COEFF_SMOOTH = 0.005f;
    static constexpr float COEFF_EPSILON = 0.00001f;
    static constexpr float PI = 3.14159265358979323846f;

    static constexpr uint32_t packSlot(uint32_t slot, bool fresh) noexcept {
        return (slot & SLOT_MASK) | (fresh ? FRESH_BIT : 0u);
    }

    // ---- Audio-thread-owned state ----

    void resetState() noexcept {
        for (int band = 0; band < BAND_COUNT; ++band) {
            stateL_[band] = {};
            stateR_[band] = {};
        }
    }

    void smoothCoefficients() noexcept {
        bool allClose = true;
        for (int band = 0; band < BAND_COUNT; ++band) {
            smoothBiquad(active_.bands[band], target_.bands[band]);
            if (!closeEnough(active_.bands[band], target_.bands[band])) {
                allClose = false;
            }
        }
        if (allClose) {
            active_ = target_;
            smoothing_ = false;
        }
    }

    static void smoothBiquad(BiquadCoeffs& a, const BiquadCoeffs& b) noexcept {
        a.b0 += (b.b0 - a.b0) * COEFF_SMOOTH;
        a.b1 += (b.b1 - a.b1) * COEFF_SMOOTH;
        a.b2 += (b.b2 - a.b2) * COEFF_SMOOTH;
        a.a1 += (b.a1 - a.a1) * COEFF_SMOOTH;
        a.a2 += (b.a2 - a.a2) * COEFF_SMOOTH;
    }

    static bool closeEnough(
            const BiquadCoeffs& a,
            const BiquadCoeffs& b
    ) noexcept {
        return std::fabs(a.b0 - b.b0) < COEFF_EPSILON &&
               std::fabs(a.b1 - b.b1) < COEFF_EPSILON &&
               std::fabs(a.b2 - b.b2) < COEFF_EPSILON &&
               std::fabs(a.a1 - b.a1) < COEFF_EPSILON &&
               std::fabs(a.a2 - b.a2) < COEFF_EPSILON;
    }

    static float processBiquad(
            float in,
            const BiquadCoeffs& c,
            BiquadState& s
    ) noexcept {
        // Direct Form II Transposed for good numerical stability.
        const float out = c.b0 * in + s.z1;
        s.z1 = c.b1 * in - c.a1 * out + s.z2;
        s.z2 = c.b2 * in - c.a2 * out;
        return out;
    }

    // ---- Coefficient computation (non-audio threads only) ----

    static float sanitizeGain(float gainDb) noexcept {
        if (!std::isfinite(gainDb)) {
            return 0.0f;
        }
        return std::clamp(gainDb, MIN_GAIN_DB, MAX_GAIN_DB);
    }

    static bool validParams(
            float freq,
            float q,
            float gainDb,
            float sr
    ) noexcept {
        return std::isfinite(sr) && sr > 0.0f &&
               std::isfinite(freq) && freq > 0.0f && freq < 0.49f * sr &&
               std::isfinite(q) && q > 0.0f &&
               std::isfinite(gainDb);
    }

    static bool validCoeffs(const BiquadCoeffs& c) noexcept {
        return std::isfinite(c.b0) &&
               std::isfinite(c.b1) &&
               std::isfinite(c.b2) &&
               std::isfinite(c.a1) &&
               std::isfinite(c.a2);
    }

    static CoeffSet makeCoeffSet(
            const float gains[BAND_COUNT],
            float sr
    ) noexcept {
        CoeffSet set;
        set.bands[0] = makeLowShelf(
                LOW_SHELF_FREQ_HZ,
                LOW_SHELF_Q,
                sanitizeGain(gains[0]),
                sr
        );
        set.bands[1] = makePeaking(
                LOW_MID_FREQ_HZ,
                PEAKING_Q,
                sanitizeGain(gains[1]),
                sr
        );
        set.bands[2] = makePeaking(
                MID_FREQ_HZ,
                PEAKING_Q,
                sanitizeGain(gains[2]),
                sr
        );
        set.bands[3] = makePeaking(
                HIGH_MID_FREQ_HZ,
                PEAKING_Q,
                sanitizeGain(gains[3]),
                sr
        );
        set.bands[4] = makeHighShelf(
                HIGH_SHELF_FREQ_HZ,
                HIGH_SHELF_Q,
                sanitizeGain(gains[4]),
                sr
        );
        return set;
    }

    static BiquadCoeffs makeLowShelf(
            float freq,
            float q,
            float gainDb,
            float sr
    ) noexcept {
        if (!validParams(freq, q, gainDb, sr)) {
            return {};
        }

        const float A = std::pow(10.0f, gainDb / 40.0f);
        const float w0 = 2.0f * PI * freq / sr;
        const float cosW0 = std::cos(w0);
        const float sinW0 = std::sin(w0);
        const float alpha = sinW0 / (2.0f * q);
        const float twoSqrtAAlpha = 2.0f * std::sqrt(A) * alpha;

        const float a0 = (A + 1.0f) + (A - 1.0f) * cosW0 + twoSqrtAAlpha;
        if (!std::isfinite(a0) || std::fabs(a0) < 1e-12f) {
            return {};
        }
        const float invA0 = 1.0f / a0;

        BiquadCoeffs c;
        c.b0 = (A * ((A + 1.0f) - (A - 1.0f) * cosW0 + twoSqrtAAlpha)) * invA0;
        c.b1 = (2.0f * A * ((A - 1.0f) - (A + 1.0f) * cosW0)) * invA0;
        c.b2 = (A * ((A + 1.0f) - (A - 1.0f) * cosW0 - twoSqrtAAlpha)) * invA0;
        c.a1 = (-2.0f * ((A - 1.0f) + (A + 1.0f) * cosW0)) * invA0;
        c.a2 = ((A + 1.0f) + (A - 1.0f) * cosW0 - twoSqrtAAlpha) * invA0;
        return validCoeffs(c) ? c : BiquadCoeffs{};
    }

    static BiquadCoeffs makePeaking(
            float freq,
            float q,
            float gainDb,
            float sr
    ) noexcept {
        if (!validParams(freq, q, gainDb, sr)) {
            return {};
        }

        const float A = std::pow(10.0f, gainDb / 40.0f);
        const float w0 = 2.0f * PI * freq / sr;
        const float cosW0 = std::cos(w0);
        const float sinW0 = std::sin(w0);
        const float alpha = sinW0 / (2.0f * q);

        const float a0 = 1.0f + alpha / A;
        if (!std::isfinite(a0) || std::fabs(a0) < 1e-12f) {
            return {};
        }
        const float invA0 = 1.0f / a0;

        BiquadCoeffs c;
        c.b0 = (1.0f + alpha * A) * invA0;
        c.b1 = (-2.0f * cosW0) * invA0;
        c.b2 = (1.0f - alpha * A) * invA0;
        c.a1 = (-2.0f * cosW0) * invA0;
        c.a2 = (1.0f - alpha / A) * invA0;
        return validCoeffs(c) ? c : BiquadCoeffs{};
    }

    static BiquadCoeffs makeHighShelf(
            float freq,
            float q,
            float gainDb,
            float sr
    ) noexcept {
        if (!validParams(freq, q, gainDb, sr)) {
            return {};
        }

        const float A = std::pow(10.0f, gainDb / 40.0f);
        const float w0 = 2.0f * PI * freq / sr;
        const float cosW0 = std::cos(w0);
        const float sinW0 = std::sin(w0);
        const float alpha = sinW0 / (2.0f * q);
        const float twoSqrtAAlpha = 2.0f * std::sqrt(A) * alpha;

        const float a0 = (A + 1.0f) - (A - 1.0f) * cosW0 + twoSqrtAAlpha;
        if (!std::isfinite(a0) || std::fabs(a0) < 1e-12f) {
            return {};
        }
        const float invA0 = 1.0f / a0;

        BiquadCoeffs c;
        c.b0 = (A * ((A + 1.0f) + (A - 1.0f) * cosW0 + twoSqrtAAlpha)) * invA0;
        c.b1 = (-2.0f * A * ((A - 1.0f) + (A + 1.0f) * cosW0)) * invA0;
        c.b2 = (A * ((A + 1.0f) + (A - 1.0f) * cosW0 - twoSqrtAAlpha)) * invA0;
        c.a1 = (2.0f * ((A - 1.0f) - (A + 1.0f) * cosW0)) * invA0;
        c.a2 = ((A + 1.0f) - (A - 1.0f) * cosW0 - twoSqrtAAlpha) * invA0;
        return validCoeffs(c) ? c : BiquadCoeffs{};
    }

    // ---- Triple-buffered coefficient publication ----

    // Non-audio writer state. writerMutex_ only serializes non-audio callers.
    std::mutex writerMutex_;
    uint32_t writerSlot_{1};

    // Shared hand-off: slot index plus a fresh/unconsumed flag.
    std::atomic<uint32_t> shared_{packSlot(2, false)};

    // Written only by non-audio writers; read by the audio thread only after
    // acquiring ownership of the slot through shared_.
    alignas(64) CoeffSet slots_[3];

    // Audio-thread-owned output/consumption state.
    uint32_t readerSlot_{0};
    CoeffSet active_{};
    CoeffSet target_{};
    bool hasCoefficients_{false};
    bool smoothing_{false};

    std::atomic<bool> resetRequested_{false};

    std::array<BiquadState, BAND_COUNT> stateL_{};
    std::array<BiquadState, BAND_COUNT> stateR_{};
};
