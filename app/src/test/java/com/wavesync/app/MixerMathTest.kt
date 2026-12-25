package com.wavesync.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

class MixerMathTest {

    private fun crossfaderGains(pos: Float): Pair<Float, Float> {
        val x = pos.coerceIn(0f, 1f)
        val angle = x * (PI / 2.0)
        return Pair(cos(angle).toFloat(), sin(angle).toFloat())
    }

    private fun clampVolume(v: Float): Float = v.coerceIn(0f, 1f)
    private fun clampEqDb(db: Float): Float = db.coerceIn(-12f, 12f)

    @Test
    fun crossfaderEqualPowerEndpointsAndCenter() {
        val left = crossfaderGains(0f)
        assertEquals(1f, left.first, 0.001f)
        assertEquals(0f, left.second, 0.001f)

        val center = crossfaderGains(0.5f)
        val expected = (1.0 / sqrt(2.0)).toFloat()
        assertEquals(expected, center.first, 0.001f)
        assertEquals(expected, center.second, 0.001f)

        val right = crossfaderGains(1f)
        assertEquals(0f, right.first, 0.001f)
        assertEquals(1f, right.second, 0.001f)
    }

    @Test
    fun crossfaderClampsInvalidValues() {
        val low = crossfaderGains(-2f)
        assertEquals(1f, low.first, 0.001f)
        assertEquals(0f, low.second, 0.001f)

        val high = crossfaderGains(5f)
        assertEquals(0f, high.first, 0.001f)
        assertEquals(1f, high.second, 0.001f)
    }

    @Test
    fun volumeAndEqBoundariesClampProperly() {
        assertEquals(0f, clampVolume(-0.5f), 0.0001f)
        assertEquals(1f, clampVolume(1.5f), 0.0001f)
        assertEquals(-12f, clampEqDb(-24f), 0.0001f)
        assertEquals(12f, clampEqDb(24f), 0.0001f)
    }

    @Test
    fun gainSmoothingConvergesToTarget() {
        var current = 0f
        val target = 1f
        val coeff = 0.002f
        repeat(5000) {
            current += (target - current) * coeff
        }
        assertTrue(current > 0.99f && current <= 1.0f)
    }
}
