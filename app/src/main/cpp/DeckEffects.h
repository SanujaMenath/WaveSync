
#pragma once

#include <algorithm>
#include <array>
#include <atomic>
#include <cmath>
#include <cstddef>

/**
 * Lock-free, allocation-free per-deck real-time DJ effects processor.
 *
 * Signal chain:
 * Filter -> Echo -> Reverb -> Flanger
 *
 * Thread safety:
 * - All DSP state/buffers are owned exclusively by the audio callback thread.
 * - UI/JNI threads only publish atomic parameters and reset requests.
 * - resetAll() and requestStateReset() never touch DSP buffers; the audio
 *   thread performs the actual state clear inside processStereo().
 * - Parameter values and effect enable states are smoothed on the audio thread
 *   to avoid clicks.
 */
class DeckEffects {
public:
    static constexpr float SAMPLE_RATE = 44100.0f;
    static constexpr size_t MAX_ECHO_SAMPLES = 44100;
    static constexpr size_t COMB_SIZE_1 = 1557;
    static constexpr size_t COMB_SIZE_2 = 1617;
    static constexpr size_t COMB_SIZE_3 = 1491;
    static constexpr size_t FLANGER_MAX_SAMPLES = 1024;

    DeckEffects() = default;

    void setFilter(bool enabled, int mode, float cutoffNorm) noexcept {
        filterMode_.store(mode == 1 ? 1 : 0, std::memory_order_relaxed);
        filterCutoff_.store(
                std::clamp(cutoffNorm, 0.0f, 1.0f),
                std::memory_order_relaxed
        );
        filterEnabled_.store(enabled, std::memory_order_release);
    }

    void setEcho(bool enabled, float delayMs, float feedback, float mix) noexcept {
        echoDelayMs_.store(
                std::clamp(delayMs, 50.0f, 900.0f),
                std::memory_order_relaxed
        );
        echoFeedback_.store(
                std::clamp(feedback, 0.0f, 0.85f),
                std::memory_order_relaxed
        );
        echoMix_.store(
                std::clamp(mix, 0.0f, 1.0f),
                std::memory_order_relaxed
        );
        echoEnabled_.store(enabled, std::memory_order_release);
    }

    void setReverb(bool enabled, float roomSize, float decay, float mix) noexcept {
        reverbRoomSize_.store(
                std::clamp(roomSize, 0.1f, 1.0f),
                std::memory_order_relaxed
        );
        reverbDecay_.store(
                std::clamp(decay, 0.0f, 0.85f),
                std::memory_order_relaxed
        );
        reverbMix_.store(
                std::clamp(mix, 0.0f, 1.0f),
                std::memory_order_relaxed
        );
        reverbEnabled_.store(enabled, std::memory_order_release);
    }

    void setFlanger(bool enabled, float rateHz, float depth, float mix) noexcept {
        flangerRateHz_.store(
                std::clamp(rateHz, 0.1f, 5.0f),
                std::memory_order_relaxed
        );
        flangerDepth_.store(
                std::clamp(depth, 0.0f, 1.0f),
                std::memory_order_relaxed
        );
        flangerMix_.store(
                std::clamp(mix, 0.0f, 1.0f),
                std::memory_order_relaxed
        );
        flangerEnabled_.store(enabled, std::memory_order_release);
    }

    /**
     * Thread-safe: resets effect parameters to defaults and requests an
     * audio-thread DSP buffer clear. Must never clear DSP memory directly.
     */
    void resetAll() noexcept {
        setFilter(false, 0, 1.0f);
        setEcho(false, 300.0f, 0.35f, 0.3f);
        setReverb(false, 0.5f, 0.5f, 0.25f);
        setFlanger(false, 0.5f, 0.5f, 0.3f);

        requestStateReset();
    }

    /**
     * Thread-safe request to clear DSP delay lines/filter state while keeping
     * the currently configured parameters. Executed on the audio thread.
     */
    void requestStateReset() noexcept {
        resetRequested_.store(true, std::memory_order_release);
    }

    void processStereo(float& left, float& right) noexcept {
        // Process pending reset on the audio thread only.
        if (resetRequested_.exchange(false, std::memory_order_acq_rel)) {
            resetState();
        }

        if (!std::isfinite(left)) left = 0.0f;
        if (!std::isfinite(right)) right = 0.0f;

        // 1. Filter (smoothed enable + cutoff + LP/HP blend)
        {
            const bool enabled =
                    filterEnabled_.load(std::memory_order_acquire);
            const float targetBlend = enabled ? 1.0f : 0.0f;

            filterBlend_ += (targetBlend - filterBlend_) * ENABLE_SMOOTH;

            if (enabled || filterBlend_ > 0.0001f) {
                const float targetCutoff =
                        filterCutoff_.load(std::memory_order_relaxed);
                const float targetHighpass =
                        (filterMode_.load(std::memory_order_relaxed) == 1)
                        ? 1.0f : 0.0f;

                smoothedCutoff_ +=
                        (targetCutoff - smoothedCutoff_) * PARAM_SMOOTH;
                smoothedFilterHighpass_ +=
                        (targetHighpass - smoothedFilterHighpass_) *
                        PARAM_SMOOTH;

                const float freq =
                        80.0f * std::pow(200.0f, smoothedCutoff_);

                const float x =
                        std::exp(-2.0f * PI_F * freq / SAMPLE_RATE);

                const float a = std::clamp(1.0f - x, 0.001f, 0.999f);

                filterStateL_ += a * (left - filterStateL_);
                filterStateR_ += a * (right - filterStateR_);

                const float lowPassL = filterStateL_;
                const float lowPassR = filterStateR_;
                const float highPassL = left - filterStateL_;
                const float highPassR = right - filterStateR_;

                const float filteredL =
                        lowPassL + (highPassL - lowPassL) *
                        smoothedFilterHighpass_;
                const float filteredR =
                        lowPassR + (highPassR - lowPassR) *
                        smoothedFilterHighpass_;

                left += (filteredL - left) * filterBlend_;
                right += (filteredR - right) * filterBlend_;
            } else {
                filterBlend_ = 0.0f;
            }
        }

        // 2. Echo
        {
            const bool enabled =
                    echoEnabled_.load(std::memory_order_acquire);
            const float targetMix =
                    enabled ? echoMix_.load(std::memory_order_relaxed) : 0.0f;

            smoothedEchoMix_ +=
                    (targetMix - smoothedEchoMix_) * MIX_SMOOTH;

            if (enabled || smoothedEchoMix_ > 0.0001f) {
                const float targetDelay =
                        echoDelayMs_.load(std::memory_order_relaxed);
                const float targetFeedback =
                        echoFeedback_.load(std::memory_order_relaxed);

                smoothedEchoDelayMs_ +=
                        (targetDelay - smoothedEchoDelayMs_) * PARAM_SMOOTH;
                smoothedEchoFeedback_ +=
                        (targetFeedback - smoothedEchoFeedback_) *
                        PARAM_SMOOTH;

                const size_t delaySamples = std::clamp<size_t>(
                        static_cast<size_t>(
                                smoothedEchoDelayMs_ * SAMPLE_RATE * 0.001f
                        ),
                        1,
                        MAX_ECHO_SAMPLES - 1
                );

                const size_t readIdx =
                        (echoWriteIdx_ + MAX_ECHO_SAMPLES - delaySamples)
                        % MAX_ECHO_SAMPLES;

                const float delayedL = echoBufL_[readIdx];
                const float delayedR = echoBufR_[readIdx];

                echoBufL_[echoWriteIdx_] = std::clamp(
                        left + delayedL * smoothedEchoFeedback_,
                        -1.5f,
                        1.5f
                );

                echoBufR_[echoWriteIdx_] = std::clamp(
                        right + delayedR * smoothedEchoFeedback_,
                        -1.5f,
                        1.5f
                );

                echoWriteIdx_ = (echoWriteIdx_ + 1) % MAX_ECHO_SAMPLES;

                left = left * (1.0f - smoothedEchoMix_)
                       + delayedL * smoothedEchoMix_;

                right = right * (1.0f - smoothedEchoMix_)
                        + delayedR * smoothedEchoMix_;
            } else {
                smoothedEchoMix_ = 0.0f;
            }
        }

        // 3. Reverb
        {
            const bool enabled =
                    reverbEnabled_.load(std::memory_order_acquire);
            const float targetMix =
                    enabled ? reverbMix_.load(std::memory_order_relaxed) : 0.0f;

            smoothedReverbMix_ +=
                    (targetMix - smoothedReverbMix_) * MIX_SMOOTH;

            if (enabled || smoothedReverbMix_ > 0.0001f) {
                const float targetRoom =
                        reverbRoomSize_.load(std::memory_order_relaxed);
                const float targetDecay =
                        reverbDecay_.load(std::memory_order_relaxed);

                smoothedReverbRoom_ +=
                        (targetRoom - smoothedReverbRoom_) * PARAM_SMOOTH;
                smoothedReverbDecay_ +=
                        (targetDecay - smoothedReverbDecay_) * PARAM_SMOOTH;

                const float feedback = std::clamp(
                        smoothedReverbDecay_ *
                        (0.5f + 0.5f * smoothedReverbRoom_),
                        0.0f,
                        0.85f
                );

                const float c1l = comb1L_[combIdx1_];
                const float c1r = comb1R_[combIdx1_];
                const float c2l = comb2L_[combIdx2_];
                const float c2r = comb2R_[combIdx2_];
                const float c3l = comb3L_[combIdx3_];
                const float c3r = comb3R_[combIdx3_];

                comb1L_[combIdx1_] =
                        std::clamp(left + c1l * feedback, -1.5f, 1.5f);
                comb1R_[combIdx1_] =
                        std::clamp(right + c1r * feedback, -1.5f, 1.5f);

                comb2L_[combIdx2_] =
                        std::clamp(left + c2l * feedback, -1.5f, 1.5f);
                comb2R_[combIdx2_] =
                        std::clamp(right + c2r * feedback, -1.5f, 1.5f);

                comb3L_[combIdx3_] =
                        std::clamp(left + c3l * feedback, -1.5f, 1.5f);
                comb3R_[combIdx3_] =
                        std::clamp(right + c3r * feedback, -1.5f, 1.5f);

                combIdx1_ = (combIdx1_ + 1) % COMB_SIZE_1;
                combIdx2_ = (combIdx2_ + 1) % COMB_SIZE_2;
                combIdx3_ = (combIdx3_ + 1) % COMB_SIZE_3;

                const float wetL = (c1l + c2l + c3l) * 0.3333f;
                const float wetR = (c1r + c2r + c3r) * 0.3333f;

                left = left * (1.0f - smoothedReverbMix_)
                       + wetL * smoothedReverbMix_;

                right = right * (1.0f - smoothedReverbMix_)
                        + wetR * smoothedReverbMix_;
            } else {
                smoothedReverbMix_ = 0.0f;
            }
        }

        // 4. Flanger
        {
            const bool enabled =
                    flangerEnabled_.load(std::memory_order_acquire);
            const float targetMix =
                    enabled ? flangerMix_.load(std::memory_order_relaxed) : 0.0f;

            smoothedFlangerMix_ +=
                    (targetMix - smoothedFlangerMix_) * MIX_SMOOTH;

            if (enabled || smoothedFlangerMix_ > 0.0001f) {
                const float targetRate =
                        flangerRateHz_.load(std::memory_order_relaxed);
                const float targetDepth =
                        flangerDepth_.load(std::memory_order_relaxed);

                smoothedFlangerRate_ +=
                        (targetRate - smoothedFlangerRate_) * PARAM_SMOOTH;
                smoothedFlangerDepth_ +=
                        (targetDepth - smoothedFlangerDepth_) * PARAM_SMOOTH;

                flangerPhase_ += smoothedFlangerRate_ / SAMPLE_RATE;
                if (flangerPhase_ >= 1.0f) {
                    flangerPhase_ -= 1.0f;
                }

                const float lfo =
                        0.5f * (1.0f + std::sin(
                                2.0f * PI_F * flangerPhase_
                        ));

                const size_t delaySamples = std::clamp<size_t>(
                        static_cast<size_t>(
                                44.0f + lfo * smoothedFlangerDepth_ * 350.0f
                        ),
                        1,
                        FLANGER_MAX_SAMPLES - 1
                );

                const size_t readIdx =
                        (flangerWriteIdx_ + FLANGER_MAX_SAMPLES - delaySamples)
                        % FLANGER_MAX_SAMPLES;

                const float delayedL = flangerBufL_[readIdx];
                const float delayedR = flangerBufR_[readIdx];

                flangerBufL_[flangerWriteIdx_] = left;
                flangerBufR_[flangerWriteIdx_] = right;

                flangerWriteIdx_ =
                        (flangerWriteIdx_ + 1) % FLANGER_MAX_SAMPLES;

                left = left * (1.0f - smoothedFlangerMix_)
                       + (left + delayedL) * 0.5f * smoothedFlangerMix_;

                right = right * (1.0f - smoothedFlangerMix_)
                        + (right + delayedR) * 0.5f * smoothedFlangerMix_;
            } else {
                smoothedFlangerMix_ = 0.0f;
            }
        }

        if (!std::isfinite(left)) left = 0.0f;
        if (!std::isfinite(right)) right = 0.0f;

        left = std::clamp(left, -1.5f, 1.5f);
        right = std::clamp(right, -1.5f, 1.5f);
    }

private:
    static constexpr float PI_F = 3.14159265358979323846f;
    static constexpr float ENABLE_SMOOTH = 0.002f;
    static constexpr float MIX_SMOOTH = 0.005f;
    static constexpr float PARAM_SMOOTH = 0.005f;

    /**
     * Must only be called by the audio callback thread.
     */
    void resetState() noexcept {
        filterStateL_ = 0.0f;
        filterStateR_ = 0.0f;

        echoBufL_.fill(0.0f);
        echoBufR_.fill(0.0f);
        echoWriteIdx_ = 0;

        comb1L_.fill(0.0f);
        comb1R_.fill(0.0f);
        combIdx1_ = 0;

        comb2L_.fill(0.0f);
        comb2R_.fill(0.0f);
        combIdx2_ = 0;

        comb3L_.fill(0.0f);
        comb3R_.fill(0.0f);
        combIdx3_ = 0;

        flangerBufL_.fill(0.0f);
        flangerBufR_.fill(0.0f);
        flangerWriteIdx_ = 0;
        flangerPhase_ = 0.0f;
    }

    std::atomic<bool> resetRequested_{false};

    std::atomic<bool> filterEnabled_{false};
    std::atomic<int> filterMode_{0};
    std::atomic<float> filterCutoff_{1.0f};

    std::atomic<bool> echoEnabled_{false};
    std::atomic<float> echoDelayMs_{300.0f};
    std::atomic<float> echoFeedback_{0.35f};
    std::atomic<float> echoMix_{0.3f};

    std::atomic<bool> reverbEnabled_{false};
    std::atomic<float> reverbRoomSize_{0.5f};
    std::atomic<float> reverbDecay_{0.5f};
    std::atomic<float> reverbMix_{0.25f};

    std::atomic<bool> flangerEnabled_{false};
    std::atomic<float> flangerRateHz_{0.5f};
    std::atomic<float> flangerDepth_{0.5f};
    std::atomic<float> flangerMix_{0.3f};

    // Audio callback thread owned state
    float smoothedCutoff_{1.0f};
    float smoothedFilterHighpass_{0.0f};
    float filterBlend_{0.0f};
    float smoothedEchoMix_{0.0f};
    float smoothedEchoDelayMs_{300.0f};
    float smoothedEchoFeedback_{0.35f};
    float smoothedReverbMix_{0.0f};
    float smoothedReverbRoom_{0.5f};
    float smoothedReverbDecay_{0.5f};
    float smoothedFlangerMix_{0.0f};
    float smoothedFlangerRate_{0.5f};
    float smoothedFlangerDepth_{0.5f};

    float filterStateL_{0.0f};
    float filterStateR_{0.0f};

    std::array<float, MAX_ECHO_SAMPLES> echoBufL_{};
    std::array<float, MAX_ECHO_SAMPLES> echoBufR_{};
    size_t echoWriteIdx_{0};

    std::array<float, COMB_SIZE_1> comb1L_{};
    std::array<float, COMB_SIZE_1> comb1R_{};
    size_t combIdx1_{0};

    std::array<float, COMB_SIZE_2> comb2L_{};
    std::array<float, COMB_SIZE_2> comb2R_{};
    size_t combIdx2_{0};

    std::array<float, COMB_SIZE_3> comb3L_{};
    std::array<float, COMB_SIZE_3> comb3R_{};
    size_t combIdx3_{0};

    std::array<float, FLANGER_MAX_SAMPLES> flangerBufL_{};
    std::array<float, FLANGER_MAX_SAMPLES> flangerBufR_{};
    size_t flangerWriteIdx_{0};
    float flangerPhase_{0.0f};
};
