package com.wavesync.app.audio

import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

data class BpmEstimate(
    val bpm: Float,
    val confidence: Float,
    val beatAnchorMs: Float,
    val analyzedDurationMs: Long
)

/**
 * Offline BPM / beat-phase estimator (pure Kotlin, no Android dependencies).
 *
 * Pipeline:
 *  1. Short-time energy envelope, half-wave rectified positive flux = onsets.
 *  2. Normalised autocorrelation for integer lags (60..200 BPM range).
 *  3. Phase-folded comb score for fractional BPM candidates; combines peak
 *     concentration in the beat-phase histogram with autocorrelation at the
 *     candidate period so double-tempo candidates that skip every other beat
 *     are rejected.
 *  4. Circular centroid around the winning phase bin gives a beat-phase anchor.
 *
 * Intended to run on a background dispatcher on a mono 44.1 kHz (or already
 * pooled lower-rate) buffer, never on the audio callback or main thread.
 */
object BpmDetector {
    const val MIN_BPM = 60.0
    const val MAX_BPM = 200.0
    private const val PHASE_BINS = 32
    private const val COARSE_STEP = 0.5
    private const val FINE_STEP = 0.05
    private const val ULTRA_STEP = 0.01

    private class AnalysisContext(
        val onset: DoubleArray,
        val hopSec: Double,
        val autocorr: DoubleArray,
        val safeMaxLag: Int
    ) {
        val phaseBins = DoubleArray(PHASE_BINS)

        data class Score(
            val score: Double,
            val peakBin: Int
        )

        fun evaluate(bpm: Double): Score {
            val periodSec = 60.0 / bpm
            phaseBins.fill(0.0)
            var total = 0.0
            for (i in 1 until onset.size) {
                val o = onset[i]
                if (o <= 0.0) continue
                val timeSec = (i + 0.5) * hopSec
                val phase = ((timeSec / periodSec) % 1.0 + 1.0) % 1.0
                val binFloat = phase * PHASE_BINS
                val bin0 = floor(binFloat).toInt()
                val frac = binFloat - bin0
                val idx0 = ((bin0 % PHASE_BINS) + PHASE_BINS) % PHASE_BINS
                val idx1 = (idx0 + 1) % PHASE_BINS
                phaseBins[idx0] += o * (1.0 - frac)
                phaseBins[idx1] += o * frac
                total += o
            }
            if (total <= 1e-9) return Score(0.0, 0)

            var maxBin = 0.0
            var maxIdx = 0
            var sumSq = 0.0
            for (b in 0 until PHASE_BINS) {
                val v = phaseBins[b]
                if (v > maxBin) {
                    maxBin = v
                    maxIdx = b
                }
                sumSq += v * v
            }
            val peakRatio = maxBin / total
            val concentration = sumSq / (total * total)
            val foldScore = 0.7 * peakRatio + 0.3 * concentration

            val lagFrames = periodSec / hopSec
            val lagFloor = floor(lagFrames).toInt()
            val lagFrac = lagFrames - lagFloor
            val r = when {
                lagFloor < 1 -> 0.0
                lagFloor >= safeMaxLag -> autocorr[safeMaxLag]
                else -> autocorr[lagFloor] * (1.0 - lagFrac) + autocorr[lagFloor + 1] * lagFrac
            }
            val score = foldScore * (0.4 + 0.6 * max(0.0, r))
            return Score(score, maxIdx)
        }
    }

    fun detect(mono: FloatArray, sampleRate: Int): BpmEstimate? {
        if (sampleRate <= 0 || mono.size < max(1024, sampleRate / 2)) return null

        val hop = max(1, sampleRate / 200) // ~5 ms analysis hop
        val hopSec = hop.toDouble() / sampleRate.toDouble()
        val frameCount = mono.size / hop
        if (frameCount < 20) return null

        val energy = DoubleArray(frameCount)
        for (frame in 0 until frameCount) {
            val start = frame * hop
            var sum = 0.0
            for (i in 0 until hop) {
                val s = mono[start + i].toDouble()
                sum += s * s
            }
            energy[frame] = sqrt(sum / hop)
        }

        var maxEnergy = 0.0
        for (e in energy) if (e > maxEnergy) maxEnergy = e
        if (maxEnergy <= 1e-5) return null

        val onset = DoubleArray(frameCount)
        var onsetTotal = 0.0
        for (i in 1 until frameCount) {
            val diff = energy[i] - energy[i - 1]
            if (diff > 0.0) {
                val v = diff / maxEnergy
                onset[i] = v
                onsetTotal += v
            }
        }
        if (onsetTotal <= 1e-6) return null

        // Normalised autocorrelation of the mean-removed onset envelope.
        val mean = onsetTotal / frameCount
        val centered = DoubleArray(frameCount)
        for (i in 0 until frameCount) centered[i] = onset[i] - mean

        val prefix = DoubleArray(frameCount + 1)
        for (i in 0 until frameCount) {
            prefix[i + 1] = prefix[i] + centered[i] * centered[i]
        }

        val maxLag = (60.0 / MIN_BPM / hopSec).toInt() + 2
        val safeMaxLag = maxLag.coerceAtMost(frameCount - 2)
        val autocorr = DoubleArray(safeMaxLag + 1)
        for (lag in 1..safeMaxLag) {
            val n = frameCount - lag
            if (n <= 0) break
            var num = 0.0
            for (i in 0 until n) num += centered[i] * centered[i + lag]
            val eA = prefix[n]
            val eB = prefix[frameCount] - prefix[lag]
            val denom = sqrt(eA * eB)
            autocorr[lag] = if (denom > 1e-12) (num / denom).coerceIn(-1.0, 1.0) else 0.0
        }

        val context = AnalysisContext(onset, hopSec, autocorr, safeMaxLag)

        // Coarse sweep, then progressively finer local sweeps.
        var bestBpm = MIN_BPM
        var bestScore = -1.0
        var candidate = MIN_BPM
        while (candidate <= MAX_BPM + 1e-9) {
            val s = context.evaluate(candidate).score
            if (s > bestScore) {
                bestScore = s
                bestBpm = candidate
            }
            candidate += COARSE_STEP
        }

        bestBpm = refine(context, bestBpm, COARSE_STEP, FINE_STEP)
        bestBpm = refine(context, bestBpm, FINE_STEP, ULTRA_STEP)

        val finalResult = context.evaluate(bestBpm)
        bestScore = finalResult.score
        val confidence = ((bestScore - 0.18) / 0.62).toFloat().coerceIn(0f, 1f)

        val anchorPhase = weightedPhaseAround(finalResult.peakBin, context.phaseBins)
        val periodSec = 60.0 / bestBpm
        val anchorMs = (anchorPhase * periodSec * 1000.0).toFloat()
        val durationMs = (mono.size.toDouble() * 1000.0 / sampleRate).toLong()

        return BpmEstimate(
            bpm = bestBpm.toFloat(),
            confidence = confidence,
            beatAnchorMs = anchorMs,
            analyzedDurationMs = durationMs
        )
    }

    private fun refine(
        context: AnalysisContext,
        center: Double,
        searchRadius: Double,
        step: Double
    ): Double {
        var best = center
        var bestScore = -1.0
        var bpm = max(MIN_BPM, center - searchRadius)
        val end = minOf(MAX_BPM, center + searchRadius)
        while (bpm <= end + 1e-9) {
            val score = context.evaluate(bpm).score
            if (score > bestScore) {
                bestScore = score
                best = bpm
            }
            bpm += step
        }
        return best
    }

    private fun weightedPhaseAround(peak: Int, bins: DoubleArray): Double {
        val safePeak = peak.coerceIn(0, PHASE_BINS - 1)
        var sumCos = 0.0
        var sumSin = 0.0
        var total = 0.0
        for (offset in -3..3) {
            val idx = ((safePeak + offset) % PHASE_BINS + PHASE_BINS) % PHASE_BINS
            val w = bins[idx]
            if (w <= 0.0) continue
            val angle = 2.0 * PI * (safePeak + offset).toDouble() / PHASE_BINS
            sumCos += w * cos(angle)
            sumSin += w * sin(angle)
            total += w
        }
        if (total <= 0.0) return 0.0
        var phase = atan2(sumSin, sumCos) / (2.0 * PI)
        if (phase < 0.0) phase += 1.0
        return phase.coerceIn(0.0, 0.999999)
    }
}
