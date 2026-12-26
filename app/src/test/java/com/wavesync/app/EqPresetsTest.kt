package com.wavesync.app

import com.wavesync.app.audio.DeckEqState
import com.wavesync.app.audio.DeckSettingsStore
import com.wavesync.app.audio.EqBandSpec
import com.wavesync.app.audio.EqBands
import com.wavesync.app.audio.EqFilterType
import com.wavesync.app.audio.EqPreset
import com.wavesync.app.audio.EqPresetError
import com.wavesync.app.audio.EqPresetResult
import com.wavesync.app.audio.EqPresets
import com.wavesync.app.audio.EqSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EqPresetsTest {

    @Test
    fun bandMetadataMatchesApprovedFiveBandDesign() {
        assertEquals(5, EqBands.SPECS.size)
        val expected = listOf(
            Triple("60 Hz", 60f, EqFilterType.LOW_SHELF),
            Triple("230 Hz", 230f, EqFilterType.PEAKING),
            Triple("910 Hz", 910f, EqFilterType.PEAKING),
            Triple("3.6 kHz", 3600f, EqFilterType.PEAKING),
            Triple("14 kHz", 14000f, EqFilterType.HIGH_SHELF)
        )
        EqBands.SPECS.forEachIndexed { index, spec ->
            val (label, freq, type) = expected[index]
            assertEquals(index, spec.index)
            assertEquals(label, spec.frequencyLabel)
            assertEquals(freq, spec.frequencyHz, 0.0001f)
            assertEquals(type, spec.filterType)
            val expectedQ = if (type == EqFilterType.PEAKING) 1.0f else 0.7071f
            assertEquals(expectedQ, spec.q, 0.0001f)
        }
    }

    @Test
    fun builtInPresetTableMatchesApprovedValues() {
        val expected = linkedMapOf(
            "Flat" to listOf(0f, 0f, 0f, 0f, 0f),
            "Bass Boost" to listOf(6f, 3f, 0f, 0f, 0f),
            "Vocal" to listOf(-2f, 1f, 4f, 2f, 0f),
            "Treble Boost" to listOf(0f, 0f, 0f, 3f, 6f),
            "Club" to listOf(5f, 2f, -1f, 2f, 4f)
        )
        assertEquals(expected.keys.toList(), EqPresets.BUILT_IN_PRESETS.map { it.name })
        EqPresets.BUILT_IN_PRESETS.forEach { preset ->
            assertTrue(preset.builtIn)
            assertEquals(expected.getValue(preset.name), preset.gainsDb)
        }
    }

    @Test
    fun presetSelectionLoadsExactGains() {
        var state = DeckEqState()
        assertEquals("Flat", state.activePresetName())
        for (preset in EqPresets.BUILT_IN_PRESETS) {
            val result = state.selectPreset(preset.id)
            assertTrue(result is EqPresetResult.Success)
            state = (result as EqPresetResult.Success).state
            assertEquals(preset.id, state.activePresetId)
            assertEquals(preset.name, state.activePresetName())
            assertEquals(preset.gainsDb, state.gainsDb)
        }
        val unknown = state.selectPreset("missing")
        assertEquals(EqPresetError.NOT_FOUND, (unknown as EqPresetResult.Error).reason)
        val sentinel = state.selectPreset(EqSettings.CUSTOM_PRESET_ID)
        assertEquals(EqPresetError.NOT_FOUND, (sentinel as EqPresetResult.Error).reason)
    }

    @Test
    fun manualAdjustmentSnapsClampsAndSwitchesToCustom() {
        var state = DeckEqState().selectPreset(EqPresets.CLUB_ID)
            .let { (it as EqPresetResult.Success).state }

        state = state.adjustBand(0, 6.04f)
        assertEquals(6.0f, state.gainsDb[0], 0.0001f)
        assertEquals(EqSettings.CUSTOM_PRESET_ID, state.activePresetId)
        assertEquals("Custom", state.activePresetName())

        state = state.adjustBand(0, 99f)
        assertEquals(12f, state.gainsDb[0], 0.0001f)

        state = state.adjustBand(1, -99f)
        assertEquals(-12f, state.gainsDb[1], 0.0001f)

        state = state.adjustBand(2, Float.NaN)
        assertEquals(0f, state.gainsDb[2], 0.0001f)

        state = state.adjustBand(3, Float.POSITIVE_INFINITY)
        assertEquals(0f, state.gainsDb[3], 0.0001f)

        val noChange = state.adjustBand(0, state.gainsDb[0])
        assertTrue(noChange === state)

        val zeroSnap = DeckEqState().adjustBand(4, -0.04f)
        assertEquals(EqPresets.FLAT_ID, zeroSnap.activePresetId)
        assertEquals(0f, zeroSnap.gainsDb[4], 0.0001f)
    }

    @Test
    fun manualGainsSnapToPointOneAndOutOfRangeIndexIsIgnored() {
        val state = DeckEqState().withManualGains(listOf(2.34f, -1.26f, 0.04f, 0.06f, -0.04f))
        assertEquals(EqSettings.CUSTOM_PRESET_ID, state.activePresetId)
        assertEquals(listOf(2.3f, -1.3f, 0.0f, 0.1f, 0.0f), state.gainsDb)
        assertTrue(state.adjustBand(-1, 5f) === state)
        assertTrue(state.adjustBand(5, 5f) === state)
    }

    @Test
    fun doubleTapResetResetsOnlyTargetBandToZero() {
        val club = DeckEqState().selectPreset(EqPresets.CLUB_ID)
            .let { (it as EqPresetResult.Success).state }
        val resetMid = club.resetBand(2)
        assertEquals(EqSettings.CUSTOM_PRESET_ID, resetMid.activePresetId)
        assertEquals(listOf(5f, 2f, 0f, 2f, 4f), resetMid.gainsDb)

        val alreadyZero = DeckEqState().resetBand(0)
        assertEquals(EqPresets.FLAT_ID, alreadyZero.activePresetId)
        assertEquals(EqPresets.FLAT_GAINS, alreadyZero.gainsDb)
    }

    @Test
    fun resetToFlatAlwaysRestoresFlatRegardlessOfActivePreset() {
        val custom = savePreset(
            DeckEqState().withManualGains(listOf(4f, 2f, 0f, 1f, 3f)),
            "My Curve"
        )
        assertNotEquals(EqPresets.FLAT_ID, custom.activePresetId)
        val reset = custom.resetToFlat()
        assertEquals(EqPresets.FLAT_ID, reset.activePresetId)
        assertEquals(EqPresets.FLAT_GAINS, reset.gainsDb)
        assertEquals("Flat", reset.activePresetName())
        assertEquals(custom.customPresets, reset.customPresets)
    }

    @Test
    fun customPresetCrudWorksAndProtectsBuiltIns() {
        val base = DeckEqState().withManualGains(listOf(3.5f, -1.2f, 2.0f, 0.5f, 4.0f))
        val saved = savePreset(base, "  My Bass  ")
        assertEquals("My Bass", saved.customPresets.single().name)
        assertEquals(saved.customPresets.single().id, saved.activePresetId)
        assertEquals("My Bass", saved.activePresetName())
        assertEquals(base.gainsDb, saved.gainsDb)
        assertFalse(saved.customPresets.single().builtIn)

        // Case-insensitive duplicate detection, including built-in names.
        assertError(EqPresetError.DUPLICATE_NAME, saved.saveCustomPreset("my bass"))
        assertError(EqPresetError.DUPLICATE_NAME, saved.saveCustomPreset("Flat"))
        assertError(EqPresetError.INVALID_NAME, saved.saveCustomPreset("   "))
        assertError(
            EqPresetError.INVALID_NAME,
            saved.saveCustomPreset("x".repeat(EqSettings.MAX_PRESET_NAME_LENGTH + 1))
        )
        assertError(EqPresetError.INVALID_NAME, saved.saveCustomPreset("bad\nname"))

        // Selecting and manually adjusting a saved preset leaves the saved copy intact.
        val selected = selectedState(saved, saved.customPresets.single().id)
        val adjusted = selected.adjustBand(0, 6f)
        assertEquals(EqSettings.CUSTOM_PRESET_ID, adjusted.activePresetId)
        assertEquals(base.gainsDb, adjusted.customPresets.single().gainsDb)
        assertEquals(6f, adjusted.gainsDb[0], 0.0001f)

        // Rename custom preset.
        val id = saved.customPresets.single().id
        val renamed = renamedState(saved, id, "Night Bass")
        assertEquals("Night Bass", renamed.customPresets.single().name)
        assertEquals(id, renamed.customPresets.single().id)
        assertError(EqPresetError.DUPLICATE_NAME, saved.renameCustomPreset(id, "flat"))
        assertError(EqPresetError.NOT_FOUND, saved.renameCustomPreset("missing", "New"))
        assertError(EqPresetError.NOT_FOUND, saved.deleteCustomPreset("missing"))

        // Built-ins are protected from rename/delete.
        for (builtIn in EqPresets.BUILT_IN_PRESETS) {
            assertError(
                EqPresetError.BUILT_IN_PROTECTED,
                saved.renameCustomPreset(builtIn.id, "Hacked")
            )
            assertError(
                EqPresetError.BUILT_IN_PROTECTED,
                saved.deleteCustomPreset(builtIn.id)
            )
        }

        // Deleting a non-active custom preset preserves current EQ.
        val second = savePreset(saved, "Second")
        val secondId = second.customPresets.first { it.name == "Second" }.id
        val deletingNonActive = selectedState(second, id) // active is "My Bass"
        val afterOtherDelete = deletingState(deletingNonActive, secondId)
        assertEquals(id, afterOtherDelete.activePresetId)
        assertEquals(deletingNonActive.gainsDb, afterOtherDelete.gainsDb)
        assertEquals(listOf(id), afterOtherDelete.customPresets.map { it.id })

        // Deleting the active custom preset returns to Flat.
        val deletion = second.deleteCustomPreset(second.activePresetId)
        val afterActiveDelete = (deletion as EqPresetResult.Success).state
        assertEquals(EqPresets.FLAT_ID, afterActiveDelete.activePresetId)
        assertEquals(EqPresets.FLAT_GAINS, afterActiveDelete.gainsDb)
        assertEquals(1, afterActiveDelete.customPresets.size)
    }

    @Test
    fun customPresetLimitIsEnforcedSafely() {
        var state = DeckEqState()
        for (i in 0 until EqSettings.MAX_CUSTOM_PRESETS) {
            state = savePreset(state, "Preset %02d".format(i))
        }
        assertEquals(EqSettings.MAX_CUSTOM_PRESETS, state.customPresets.size)
        assertError(EqPresetError.LIMIT_REACHED, state.saveCustomPreset("One Too Many"))
    }

    @Test
    fun persistenceRoundTripsBuiltInCustomAndManualStates() {
        // Built-in selection persists exactly.
        val club = selectedState(DeckEqState(), EqPresets.CLUB_ID)
        assertEquals(club, DeckSettingsStore.decode(DeckSettingsStore.encode(club)))

        // Active custom preset with special characters in its name.
        val manual = DeckEqState().withManualGains(listOf(1.2f, -3.4f, 5.6f, -7.8f, 9.1f))
        val saved = savePreset(manual, "Vocal | 100% Live: Ünicode")
        val restored = DeckSettingsStore.decode(DeckSettingsStore.encode(saved))
        assertEquals(saved, restored)
        assertEquals("Vocal | 100% Live: Ünicode", restored!!.customPresets.single().name)
        assertEquals(saved.customPresets.single().id, restored.activePresetId)
        assertEquals(manual.gainsDb, restored.gainsDb)

        // Unsaved manual/Custom state keeps its five gains.
        val rounded = manual.adjustBand(2, 4.2f)
        val restoredCustom = DeckSettingsStore.decode(DeckSettingsStore.encode(rounded))
        assertEquals(EqSettings.CUSTOM_PRESET_ID, restoredCustom!!.activePresetId)
        assertEquals("Custom", restoredCustom.activePresetName())
        assertEquals(rounded.gainsDb, restoredCustom.gainsDb)
    }

    @Test
    fun encodeCanonicalizesInvalidActiveSelectionAndBuiltInGains() {
        val wrongFlat = DeckEqState(
            activePresetId = EqPresets.FLAT_ID,
            gainsDb = listOf(9f, 9f, 9f, 9f, 9f)
        )
        val decodedFlat = DeckSettingsStore.decode(DeckSettingsStore.encode(wrongFlat))!!
        assertEquals(EqPresets.FLAT_ID, decodedFlat.activePresetId)
        assertEquals(EqPresets.FLAT_GAINS, decodedFlat.gainsDb)

        val unknown = DeckEqState(
            activePresetId = "no_such_preset",
            gainsDb = listOf(1f, 2f, 3f, 4f, 5f)
        )
        val decodedUnknown = DeckSettingsStore.decode(DeckSettingsStore.encode(unknown))!!
        assertEquals(EqPresets.FLAT_ID, decodedUnknown.activePresetId)
        assertEquals(EqPresets.FLAT_GAINS, decodedUnknown.gainsDb)

        val missingCustom = DeckEqState(
            activePresetId = "custom_missing",
            gainsDb = listOf(1f, 2f, 3f, 4f, 5f)
        )
        val decodedMissing = DeckSettingsStore.decode(DeckSettingsStore.encode(missingCustom))!!
        assertEquals(EqPresets.FLAT_ID, decodedMissing.activePresetId)
        assertEquals(EqPresets.FLAT_GAINS, decodedMissing.gainsDb)
    }

    @Test
    fun corruptPreferencesDecodeSafelyOrFallBackToDefaults() {
        assertNull(DeckSettingsStore.decode(null))
        assertNull(DeckSettingsStore.decode(""))
        assertNull(DeckSettingsStore.decode("garbage"))
        assertNull(DeckSettingsStore.decode("v2|flat|0,0,0,0,0|0"))
        assertNull(DeckSettingsStore.decode("v1|flat|0,0,0,0,0"))
        assertNull(DeckSettingsStore.decode("v1|flat|not,gains,here|0"))
        assertNull(DeckSettingsStore.decode("v1|flat|0,0,0,0,0|-1"))
        assertNull(DeckSettingsStore.decode("v1|flat|0,0,0,0,0|many"))
        assertNull(
            DeckSettingsStore.decode(
                "v1|flat|0,0,0,0,0|${EqSettings.MAX_CUSTOM_PRESETS + 1}"
            )
        )

        // Non-finite / out-of-range gains are sanitized, not trusted.
        val sanitized = DeckSettingsStore.decode(
            "v1|custom|NaN,Infinity,99,-99,1.26|0"
        )!!
        assertEquals(EqSettings.CUSTOM_PRESET_ID, sanitized.activePresetId)
        assertEquals(listOf(0f, 0f, 12f, -12f, 1.3f), sanitized.gainsDb)

        // Malformed custom entries are dropped while valid ones survive.
        val mixed = DeckSettingsStore.decode(
            "v1|flat|0,0,0,0,0|5" +
                "|custom_ok|Good Name|1.0,2.0,3.0,4.0,5.0" +
                "|custom_badid|Bad Gains|x,y,z,w,v" +
                "|custom_ok|Duplicate Id|0,0,0,0,0" +
                "|custom_dupname|good name|1,1,1,1,1" +
                "|custom_flat|Flat|1,1,1,1,1" +
                "|custom_badpct|Bad%ZZName|0,0,0,0,0" +
                "|custom_extra|Too Many|0,0,0,0,0"
        )!!
        assertEquals(1, mixed.customPresets.size)
        assertEquals("custom_ok", mixed.customPresets.single().id)
        assertEquals("Good Name", mixed.customPresets.single().name)
        assertEquals(listOf(1f, 2f, 3f, 4f, 5f), mixed.customPresets.single().gainsDb)

        // A missing active custom preset falls back to Flat.
        val missingActive = DeckSettingsStore.decode(
            "v1|custom_gone|1,2,3,4,5|0"
        )!!
        assertEquals(EqPresets.FLAT_ID, missingActive.activePresetId)
        assertEquals(EqPresets.FLAT_GAINS, missingActive.gainsDb)
    }

    @Test
    fun deckKeysAndPrefsFileAreSeparateFromRoomAndBpmCache() {
        assertNotEquals(
            DeckSettingsStore.keyForDeck(0),
            DeckSettingsStore.keyForDeck(1)
        )
        assertEquals("wavesync_deck_settings", DeckSettingsStore.PREFS_NAME)
        assertNotEquals("wavesync_bpm_cache", DeckSettingsStore.PREFS_NAME)
        assertNotEquals("wavesync.db", DeckSettingsStore.PREFS_NAME)
    }

    private fun savePreset(state: DeckEqState, name: String): DeckEqState {
        val result = state.saveCustomPreset(name)
        assertTrue("Expected save to succeed: $result", result is EqPresetResult.Success)
        return (result as EqPresetResult.Success).state
    }

    private fun selectedState(state: DeckEqState, id: String): DeckEqState {
        val result = state.selectPreset(id)
        assertTrue("Expected select to succeed: $result", result is EqPresetResult.Success)
        return (result as EqPresetResult.Success).state
    }

    private fun renamedState(state: DeckEqState, id: String, name: String): DeckEqState {
        val result = state.renameCustomPreset(id, name)
        assertTrue("Expected rename to succeed: $result", result is EqPresetResult.Success)
        return (result as EqPresetResult.Success).state
    }

    private fun deletingState(state: DeckEqState, id: String): DeckEqState {
        val result = state.deleteCustomPreset(id)
        assertTrue("Expected delete to succeed: $result", result is EqPresetResult.Success)
        return (result as EqPresetResult.Success).state
    }

    private fun assertError(expected: EqPresetError, result: EqPresetResult) {
        assertTrue("Expected error $expected but was $result", result is EqPresetResult.Error)
        assertEquals(expected, (result as EqPresetResult.Error).reason)
    }
}
