package com.wavesync.app.audio

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * UI-side magnitude response calculation for the five-band parametric EQ.
 *
 * Uses the same RBJ biquad definitions as the native FiveBandEQ so the drawn
 * curve matches the audio path. Runs only on the UI/composition thread when
 * EQ gains change (72 log-spaced points x 5 bands); never touches the audio
 * callback or native DSP state.
 */
object EqResponseCurve {
    const val SAMPLE_RATE = 44100.0
    const val MIN_FREQ_HZ = 20.0
    const val MAX_FREQ_HZ = 20000.0
    const val POINT_COUNT = 72

    /** Log-spaced frequency grid from 20 Hz to 20 kHz. */
    val FREQUENCIES_HZ: List<Float> = List(POINT_COUNT) { index ->
        val t = index.toDouble() / (POINT_COUNT - 1).toDouble()
        (MIN_FREQ_HZ * (MAX_FREQ_HZ / MIN_FREQ_HZ).pow(t)).toFloat()
    }

    fun combinedResponseDb(gainsDb: List<Float>): List<Float> {
        val safeGains = EqSettings.normalizeGains(gainsDb)
        return FREQUENCIES_HZ.map { freq ->
            combinedMagnitudeDb(safeGains, freq.toDouble())
        }
    }

    fun combinedMagnitudeDb(gainsDb: List<Float>, frequencyHz: Double): Float {
        if (!frequencyHz.isFinite() || frequencyHz <= 0.0 ||
            frequencyHz >= 0.49 * SAMPLE_RATE
        ) {
            return 0f
        }
        val safeGains = EqSettings.normalizeGains(gainsDb)
        val w = 2.0 * PI * frequencyHz / SAMPLE_RATE
        val cosW = cos(w)
        val sinW = sin(w)
        val cos2W = cos(2.0 * w)
        val sin2W = sin(2.0 * w)

        var totalDb = 0.0
        for (spec in EqBands.SPECS) {
            val c = coefficients(spec, safeGains[spec.index])
            val numeratorRe = c.b0 + c.b1 * cosW + c.b2 * cos2W
            val numeratorIm = c.b1 * sinW + c.b2 * sin2W
            val denominatorRe = 1.0 + c.a1 * cosW + c.a2 * cos2W
            val denominatorIm = c.a1 * sinW + c.a2 * sin2W

            val numeratorMag = sqrt(
                numeratorRe * numeratorRe + numeratorIm * numeratorIm
            )
            val denominatorMag = sqrt(
                denominatorRe * denominatorRe + denominatorIm * denominatorIm
            )
            if (numeratorMag.isFinite() && denominatorMag.isFinite() &&
                numeratorMag > 0.0 && denominatorMag > 1e-12
            ) {
                totalDb += 20.0 * log10(numeratorMag / denominatorMag)
            }
        }
        return if (totalDb.isFinite()) {
            totalDb.coerceIn(-36.0, 36.0).toFloat()
        } else {
            0f
        }
    }

    private data class Coefficients(
        val b0: Double,
        val b1: Double,
        val b2: Double,
        val a1: Double,
        val a2: Double
    )

    private fun coefficients(spec: EqBandSpec, gainDb: Float): Coefficients {
        val a = 10.0.pow(EqSettings.sanitizeGainDb(gainDb).toDouble() / 40.0)
        val w0 = 2.0 * PI * spec.frequencyHz.toDouble() / SAMPLE_RATE
        val cosW0 = cos(w0)
        val sinW0 = sin(w0)
        val alpha = sinW0 / (2.0 * spec.q.toDouble())
        val twoSqrtAAlpha = 2.0 * sqrt(a) * alpha

        return when (spec.filterType) {
            EqFilterType.LOW_SHELF -> {
                val a0 = (a + 1.0) + (a - 1.0) * cosW0 + twoSqrtAAlpha
                safeCoefficients(
                    b0 = a * ((a + 1.0) - (a - 1.0) * cosW0 + twoSqrtAAlpha) / a0,
                    b1 = 2.0 * a * ((a - 1.0) - (a + 1.0) * cosW0) / a0,
                    b2 = a * ((a + 1.0) - (a - 1.0) * cosW0 - twoSqrtAAlpha) / a0,
                    a1 = -2.0 * ((a - 1.0) + (a + 1.0) * cosW0) / a0,
                    a2 = ((a + 1.0) + (a - 1.0) * cosW0 - twoSqrtAAlpha) / a0
                )
            }

            EqFilterType.PEAKING -> {
                val a0 = 1.0 + alpha / a
                safeCoefficients(
                    b0 = (1.0 + alpha * a) / a0,
                    b1 = (-2.0 * cosW0) / a0,
                    b2 = (1.0 - alpha * a) / a0,
                    a1 = (-2.0 * cosW0) / a0,
                    a2 = (1.0 - alpha / a) / a0
                )
            }

            EqFilterType.HIGH_SHELF -> {
                val a0 = (a + 1.0) - (a - 1.0) * cosW0 + twoSqrtAAlpha
                safeCoefficients(
                    b0 = a * ((a + 1.0) + (a - 1.0) * cosW0 + twoSqrtAAlpha) / a0,
                    b1 = -2.0 * a * ((a - 1.0) + (a + 1.0) * cosW0) / a0,
                    b2 = a * ((a + 1.0) + (a - 1.0) * cosW0 - twoSqrtAAlpha) / a0,
                    a1 = 2.0 * ((a - 1.0) - (a + 1.0) * cosW0) / a0,
                    a2 = ((a + 1.0) - (a - 1.0) * cosW0 - twoSqrtAAlpha) / a0
                )
            }
        }
    }

    private fun safeCoefficients(
        b0: Double,
        b1: Double,
        b2: Double,
        a1: Double,
        a2: Double
    ): Coefficients {
        val finite = listOf(b0, b1, b2, a1, a2).all { it.isFinite() }
        return if (finite) {
            Coefficients(b0, b1, b2, a1, a2)
        } else {
            Coefficients(1.0, 0.0, 0.0, 0.0, 0.0)
        }
    }
}
