#pragma once

#include <algorithm>
#include <atomic>
#include <cmath>
#include <cstdint>

/**
 * Real-time safe stereo 3-band equalizer using RBJ biquad filters:
 * - Low Shelf  (200 Hz, Q = 0.7071)
 * - Peaking    (1000 Hz, Q = 1.0)
 * - High Shelf (4000 Hz, Q = 0.7071)
 *
 * Thread safety:
 * - setGains() / requestReset() may be called from any non-audio thread. They
 *   only publish atomic target values / a reset request.
 * - All filter coefficients and filter state are owned exclusively by the
 *   audio callback thread. New coefficients are computed on the audio thread
 *   when the published gain version changes and are smoothly interpolated
 *   into the active coefficients, so no double-buffer hand-off race exists and
 *   parameter changes do not click.
 */
class ThreeBandEQ {
public:
    static constexpr float MIN_GAIN_DB = -12.0f;
    static constexpr float MAX_GAIN_DB = 12.0f;
    static constexpr float LOW_FREQ_HZ = 200.0f;
    static constexpr float MID_FREQ_HZ = 1000.0f;
    static constexpr float HIGH_FREQ_HZ = 4000.0f;

    ThreeBandEQ() noexcept {
        // Default 0 dB on all bands at the streaming sample rate.
        setGains(0.0f, 0.0f, 0.0f, 44100.0f);
    }

    /**
     * Thread-safe parameter publication. Does not touch audio-thread state.
     */
    void setGains(float lowDb, float midDb, float highDb, float sampleRate) noexcept {
        const float safeSr = (sampleRate > 8000.0f) ? sampleRate : 44100.0f;

        targetLowDb_.store(
                std::clamp(lowDb, MIN_GAIN_DB, MAX_GAIN_DB),
                std::memory_order_relaxed
        );
        targetMidDb_.store(
                std::clamp(midDb, MIN_GAIN_DB, MAX_GAIN_DB),
                std::memory_order_relaxed
        );
        targetHighDb_.store(
                std::clamp(highDb, MIN_GAIN_DB, MAX_GAIN_DB),
                std::memory_order_relaxed
        );
        targetSampleRate_.store(safeSr, std::memory_order_relaxed);

        // Publish the new snapshot with release semantics.
        gainsVersion_.fetch_add(1, std::memory_order_release);
    }

    /**
     * Thread-safe request to clear filter state. The actual clear is performed
     * by the audio callback on its next processStereo() call.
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

        const uint32_t version =
                gainsVersion_.load(std::memory_order_acquire);

        if (!hasCoefficients_ || version != appliedVersion_) {
            updateTargetCoefficients(version);
        }

        if (smoothing_) {
            smoothCoefficients();
        }

        left = processBiquad(left, active_.low, stateLowL_);
        left = processBiquad(left, active_.mid, stateMidL_);
        left = processBiquad(left, active_.high, stateHighL_);

        right = processBiquad(right, active_.low, stateLowR_);
        right = processBiquad(right, active_.mid, stateMidR_);
        right = processBiquad(right, active_.high, stateHighR_);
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
        BiquadCoeffs low;
        BiquadCoeffs mid;
        BiquadCoeffs high;
    };

    static constexpr float COEFF_SMOOTH = 0.005f;
    static constexpr float COEFF_EPSILON = 0.00001f;

    // Audio-thread only.
    void resetState() noexcept {
        stateLowL_ = {};
        stateLowR_ = {};
        stateMidL_ = {};
        stateMidR_ = {};
        stateHighL_ = {};
        stateHighR_ = {};
    }

    void updateTargetCoefficients(uint32_t version) noexcept {
        // Load values after observing the released version. If a newer update
        // arrives while we compute, appliedVersion_ stays at this version and
        // the next sample will pick up the newer snapshot.
        const float lowDb = targetLowDb_.load(std::memory_order_relaxed);
        const float midDb = targetMidDb_.load(std::memory_order_relaxed);
        const float highDb = targetHighDb_.load(std::memory_order_relaxed);
        const float sr = targetSampleRate_.load(std::memory_order_relaxed);

        CoeffSet next;
        next.low = makeLowShelf(LOW_FREQ_HZ, 0.7071f, lowDb, sr);
        next.mid = makePeaking(MID_FREQ_HZ, 1.0f, midDb, sr);
        next.high = makeHighShelf(HIGH_FREQ_HZ, 0.7071f, highDb, sr);

        target_ = next;
        appliedVersion_ = version;

        if (!hasCoefficients_) {
            active_ = target_;
            hasCoefficients_ = true;
            smoothing_ = false;
        } else {
            smoothing_ = true;
        }
    }

    void smoothCoefficients() noexcept {
        smoothBiquad(active_.low, target_.low);
        smoothBiquad(active_.mid, target_.mid);
        smoothBiquad(active_.high, target_.high);

        if (closeEnough(active_.low, target_.low) &&
            closeEnough(active_.mid, target_.mid) &&
            closeEnough(active_.high, target_.high)) {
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

    static bool closeEnough(const BiquadCoeffs& a, const BiquadCoeffs& b) noexcept {
        return std::fabs(a.b0 - b.b0) < COEFF_EPSILON &&
               std::fabs(a.b1 - b.b1) < COEFF_EPSILON &&
               std::fabs(a.b2 - b.b2) < COEFF_EPSILON &&
               std::fabs(a.a1 - b.a1) < COEFF_EPSILON &&
               std::fabs(a.a2 - b.a2) < COEFF_EPSILON;
    }

    static float processBiquad(float in, const BiquadCoeffs& c, BiquadState& s) noexcept {
        // Direct Form II Transposed for good numerical stability.
        const float out = c.b0 * in + s.z1;
        s.z1 = c.b1 * in - c.a1 * out + s.z2;
        s.z2 = c.b2 * in - c.a2 * out;
        return out;
    }

    static BiquadCoeffs makeLowShelf(float freq, float q, float gainDb, float sr) noexcept {
        constexpr float PI = 3.14159265358979323846f;
        const float A = std::pow(10.0f, gainDb / 40.0f);
        const float w0 = 2.0f * PI * freq / sr;
        const float cosW0 = std::cos(w0);
        const float sinW0 = std::sin(w0);
        const float alpha = sinW0 / (2.0f * q);
        const float twoSqrtAAlpha = 2.0f * std::sqrt(A) * alpha;

        const float a0 = (A + 1.0f) + (A - 1.0f) * cosW0 + twoSqrtAAlpha;
        const float invA0 = 1.0f / a0;

        BiquadCoeffs c;
        c.b0 = (A * ((A + 1.0f) - (A - 1.0f) * cosW0 + twoSqrtAAlpha)) * invA0;
        c.b1 = (2.0f * A * ((A - 1.0f) - (A + 1.0f) * cosW0)) * invA0;
        c.b2 = (A * ((A + 1.0f) - (A - 1.0f) * cosW0 - twoSqrtAAlpha)) * invA0;
        c.a1 = (-2.0f * ((A - 1.0f) + (A + 1.0f) * cosW0)) * invA0;
        c.a2 = ((A + 1.0f) + (A - 1.0f) * cosW0 - twoSqrtAAlpha) * invA0;
        return c;
    }

    static BiquadCoeffs makePeaking(float freq, float q, float gainDb, float sr) noexcept {
        constexpr float PI = 3.14159265358979323846f;
        const float A = std::pow(10.0f, gainDb / 40.0f);
        const float w0 = 2.0f * PI * freq / sr;
        const float cosW0 = std::cos(w0);
        const float sinW0 = std::sin(w0);
        const float alpha = sinW0 / (2.0f * q);

        const float a0 = 1.0f + alpha / A;
        const float invA0 = 1.0f / a0;

        BiquadCoeffs c;
        c.b0 = (1.0f + alpha * A) * invA0;
        c.b1 = (-2.0f * cosW0) * invA0;
        c.b2 = (1.0f - alpha * A) * invA0;
        c.a1 = (-2.0f * cosW0) * invA0;
        c.a2 = (1.0f - alpha / A) * invA0;
        return c;
    }

    static BiquadCoeffs makeHighShelf(float freq, float q, float gainDb, float sr) noexcept {
        constexpr float PI = 3.14159265358979323846f;
        const float A = std::pow(10.0f, gainDb / 40.0f);
        const float w0 = 2.0f * PI * freq / sr;
        const float cosW0 = std::cos(w0);
        const float sinW0 = std::sin(w0);
        const float alpha = sinW0 / (2.0f * q);
        const float twoSqrtAAlpha = 2.0f * std::sqrt(A) * alpha;

        const float a0 = (A + 1.0f) - (A - 1.0f) * cosW0 + twoSqrtAAlpha;
        const float invA0 = 1.0f / a0;

        BiquadCoeffs c;
        c.b0 = (A * ((A + 1.0f) + (A - 1.0f) * cosW0 + twoSqrtAAlpha)) * invA0;
        c.b1 = (-2.0f * A * ((A - 1.0f) + (A + 1.0f) * cosW0)) * invA0;
        c.b2 = (A * ((A + 1.0f) - (A - 1.0f) * cosW0 - twoSqrtAAlpha)) * invA0;
        c.a1 = (2.0f * ((A - 1.0f) - (A + 1.0f) * cosW0)) * invA0;
        c.a2 = ((A + 1.0f) - (A - 1.0f) * cosW0 - twoSqrtAAlpha) * invA0;
        return c;
    }

    // Published by non-audio threads.
    std::atomic<float> targetLowDb_{0.0f};
    std::atomic<float> targetMidDb_{0.0f};
    std::atomic<float> targetHighDb_{0.0f};
    std::atomic<float> targetSampleRate_{44100.0f};
    std::atomic<uint32_t> gainsVersion_{0};
    std::atomic<bool> resetRequested_{false};

    // Audio-thread owned.
    CoeffSet active_{};
    CoeffSet target_{};
    uint32_t appliedVersion_{0};
    bool hasCoefficients_{false};
    bool smoothing_{false};

    BiquadState stateLowL_{};
    BiquadState stateLowR_{};
    BiquadState stateMidL_{};
    BiquadState stateMidR_{};
    BiquadState stateHighL_{};
    BiquadState stateHighR_{};
};
