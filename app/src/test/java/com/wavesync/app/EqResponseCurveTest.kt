package com.wavesync.app

import com.wavesync.app.audio.EqPresets
import com.wavesync.app.audio.EqResponseCurve
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EqResponseCurveTest {

    @Test
    fun flatResponseIsUnityAcrossSpectrum() {
        val gains = EqPresets.FLAT_GAINS
        for (freq in listOf(20.0, 60.0, 230.0, 910.0, 3600.0, 14000.0, 20000.0)) {
            assertEquals(
                "freq=$freq",
                0f,
                EqResponseCurve.combinedMagnitudeDb(gains, freq),
                0.01f
            )
        }
    }

    @Test
    fun presetsShapeTheCombinedCurveInExpectedBands() {
        val bass = EqPresets.builtIn(EqPresets.BASS_BOOST_ID)!!.gainsDb
        // RBJ shelf reaches full gain well below/above its corner frequency;
        // at the 60 Hz corner the +6 dB shelf is about +3 dB.
        assertTrue(EqResponseCurve.combinedMagnitudeDb(bass, 20.0) > 5.5f)
        assertTrue(EqResponseCurve.combinedMagnitudeDb(bass, 60.0) > 2.5f)
        assertEquals(
            0f,
            EqResponseCurve.combinedMagnitudeDb(bass, 14000.0),
            0.05f
        )

        val treble = EqPresets.builtIn(EqPresets.TREBLE_BOOST_ID)!!.gainsDb
        assertTrue(EqResponseCurve.combinedMagnitudeDb(treble, 20000.0) > 5.5f)
        assertTrue(EqResponseCurve.combinedMagnitudeDb(treble, 14000.0) > 2.5f)
        assertEquals(
            0f,
            EqResponseCurve.combinedMagnitudeDb(treble, 60.0),
            0.05f
        )

        val vocal = EqPresets.builtIn(EqPresets.VOCAL_ID)!!.gainsDb
        assertTrue(EqResponseCurve.combinedMagnitudeDb(vocal, 910.0) > 3.5f)
    }

    @Test
    fun responseGridIsLogSpacedFiniteAndBounded() {
        val freqs = EqResponseCurve.FREQUENCIES_HZ
        assertEquals(EqResponseCurve.POINT_COUNT, freqs.size)
        assertEquals(20f, freqs.first(), 0.001f)
        assertEquals(20000f, freqs.last(), 0.01f)
        for (i in 1 until freqs.size) {
            assertTrue(freqs[i] > freqs[i - 1])
        }

        val response = EqResponseCurve.combinedResponseDb(
            listOf(12f, -12f, 6f, -6f, 12f)
        )
        assertEquals(freqs.size, response.size)
        assertTrue(response.all { it.isFinite() && it in -36f..36f })
    }

    @Test
    fun invalidInputsAreSanitizedSafely() {
        assertEquals(0f, EqResponseCurve.combinedMagnitudeDb(EqPresets.FLAT_GAINS, Double.NaN), 0.0001f)
        assertEquals(0f, EqResponseCurve.combinedMagnitudeDb(EqPresets.FLAT_GAINS, 0.0), 0.0001f)
        assertEquals(
            0f,
            EqResponseCurve.combinedMagnitudeDb(EqPresets.FLAT_GAINS, 0.5 * EqResponseCurve.SAMPLE_RATE),
            0.0001f
        )
        assertEquals(
            EqResponseCurve.combinedResponseDb(EqPresets.FLAT_GAINS),
            EqResponseCurve.combinedResponseDb(
                listOf(Float.NaN, Float.POSITIVE_INFINITY, 0f, 0f, 0f)
            )
        )
    }
}
