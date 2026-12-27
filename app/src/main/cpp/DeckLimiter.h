#pragma once

#include <algorithm>
#include <array>
#include <cmath>
#include <cstddef>

/**
 * Real-time safe per-deck stereo-linked safety limiter.
 *
 * Specification:
 *  - Threshold: -1.0 dBFS (hard ceiling above the soft-knee region)
 *  - Knee: 2 dB quadratic soft knee centered on the threshold
 *          (knee spans -2.0 dBFS .. 0.0 dBFS)
 *  - Attack: 1 ms
 *  - Release: 100 ms
 *  - Detection: stereo linked (max of |left| and |right|)
 *  - Gain reduction: smoothed, identical on both channels, independent of
 *    deck volume and crossfader
 *
 * Thread safety / real-time constraints:
 *  - All DSP state is owned by the audio callback thread; no locks,
 *    allocations, logging or blocking in processStereo().
 *  - The dB-to-linear gain curve is precomputed once on the caller thread
 *    at construction, so the audio path never calls pow()/exp().
 *  - reset() is called by the mixer only after quiescing audio callbacks.
 */
class DeckLimiter {
public:
    static constexpr float THRESHOLD_DB = -1.0f;
    static constexpr float KNEE_DB = 2.0f;
    static constexpr float ATTACK_MS = 1.0f;
    static constexpr float RELEASE_MS = 100.0f;
    static constexpr float SAMPLE_RATE = 44100.0f;

    static constexpr float KNEE_HALF_DB = KNEE_DB * 0.5f;
    static constexpr float KNEE_START_DB = THRESHOLD_DB - KNEE_HALF_DB;
    static constexpr float KNEE_END_DB = THRESHOLD_DB + KNEE_HALF_DB;
    static const float KNEE_START_LINEAR;

    static constexpr float GR_MAX_DB = 30.0f;
    static constexpr float GR_STEP_DB = 0.05f;
    static constexpr size_t GR_TABLE_SIZE =
            static_cast<size_t>(GR_MAX_DB / GR_STEP_DB) + 2u;

    explicit DeckLimiter(float sampleRate = SAMPLE_RATE) noexcept
            : attackCoeff_(makeCoeff(ATTACK_MS, sampleRate)),
              releaseCoeff_(makeCoeff(RELEASE_MS, sampleRate)) {
        for (size_t i = 0; i < GR_TABLE_SIZE; ++i) {
            const float grDb = static_cast<float>(i) * GR_STEP_DB;
            gainTable_[i] = static_cast<float>(
                    std::pow(10.0, -static_cast<double>(grDb) / 20.0)
            );
        }
    }

    void reset() noexcept {
        currentGrDb_ = 0.0f;
    }

    /**
     * Processes one stereo frame in-place and returns the gain reduction in
     * dB currently applied (0.0f when no limiting is active).
     */
    float processStereo(float& left, float& right) noexcept {
        if (!std::isfinite(left)) left = 0.0f;
        if (!std::isfinite(right)) right = 0.0f;

        // Stereo-linked peak detection.
        const float peak = std::max(std::fabs(left), std::fabs(right));
        const float targetGrDb = targetGainReductionDb(peak);
        const float coeff = (targetGrDb > currentGrDb_)
                ? attackCoeff_
                : releaseCoeff_;
        currentGrDb_ += (targetGrDb - currentGrDb_) * coeff;

        const float gain = gainFromReductionDb(currentGrDb_);
        left *= gain;
        right *= gain;
        return currentGrDb_;
    }

private:
    static float makeCoeff(float timeMs, float sampleRate) noexcept {
        const float safeSr =
                (std::isfinite(sampleRate) && sampleRate > 8000.0f)
                ? sampleRate
                : SAMPLE_RATE;
        const float seconds = timeMs * 0.001f;
        const float exponent = -1.0f / (seconds * safeSr);
        return static_cast<float>(std::exp(exponent));
    }

    // Classic quadratic soft-knee curve for an infinite-ratio limiter.
    // Below the knee: unity. Inside the knee: (x - start)^2 / (2 * W).
    // Above the knee: output held at THRESHOLD_DB.
    static float targetGainReductionDb(float peak) noexcept {
        if (!std::isfinite(peak) || peak <= KNEE_START_LINEAR) {
            return 0.0f;
        }
        const float levelDb = 20.0f * std::log10(peak);
        if (levelDb <= KNEE_START_DB) {
            return 0.0f;
        }
        if (levelDb < KNEE_END_DB) {
            const float distance = levelDb - KNEE_START_DB;
            return (distance * distance) / (2.0f * KNEE_DB);
        }
        return std::max(0.0f, levelDb - THRESHOLD_DB);
    }

    float gainFromReductionDb(float grDb) const noexcept {
        const float clamped = std::clamp(grDb, 0.0f, GR_MAX_DB);
        const float position = clamped / GR_STEP_DB;
        const size_t index = static_cast<size_t>(position);
        if (index >= GR_TABLE_SIZE - 1u) {
            return gainTable_[GR_TABLE_SIZE - 1u];
        }
        const float fraction = position - static_cast<float>(index);
        return gainTable_[index] +
                (gainTable_[index + 1u] - gainTable_[index]) * fraction;
    }

    float attackCoeff_;
    float releaseCoeff_;
    float currentGrDb_{0.0f};
    std::array<float, GR_TABLE_SIZE> gainTable_{};
};

inline const float DeckLimiter::KNEE_START_LINEAR =
        static_cast<float>(std::pow(10.0, DeckLimiter::KNEE_START_DB / 20.0));
