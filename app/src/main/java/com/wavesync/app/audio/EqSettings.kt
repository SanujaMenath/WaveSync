package com.wavesync.app.audio

import java.util.Locale
import java.util.UUID
import kotlin.math.roundToInt

enum class EqFilterType {
    LOW_SHELF,
    PEAKING,
    HIGH_SHELF
}

data class EqBandSpec(
    val index: Int,
    val id: String,
    val label: String,
    val frequencyHz: Float,
    val frequencyLabel: String,
    val filterType: EqFilterType,
    val q: Float
)

object EqBands {
    const val COUNT = 5

    val SPECS: List<EqBandSpec> = listOf(
        EqBandSpec(
            index = 0,
            id = "low",
            label = "LOW",
            frequencyHz = 60f,
            frequencyLabel = "60 Hz",
            filterType = EqFilterType.LOW_SHELF,
            q = 0.7071f
        ),
        EqBandSpec(
            index = 1,
            id = "low_mid",
            label = "LOW MID",
            frequencyHz = 230f,
            frequencyLabel = "230 Hz",
            filterType = EqFilterType.PEAKING,
            q = 1.0f
        ),
        EqBandSpec(
            index = 2,
            id = "mid",
            label = "MID",
            frequencyHz = 910f,
            frequencyLabel = "910 Hz",
            filterType = EqFilterType.PEAKING,
            q = 1.0f
        ),
        EqBandSpec(
            index = 3,
            id = "high_mid",
            label = "HIGH MID",
            frequencyHz = 3600f,
            frequencyLabel = "3.6 kHz",
            filterType = EqFilterType.PEAKING,
            q = 1.0f
        ),
        EqBandSpec(
            index = 4,
            id = "high",
            label = "HIGH",
            frequencyHz = 14000f,
            frequencyLabel = "14 kHz",
            filterType = EqFilterType.HIGH_SHELF,
            q = 0.7071f
        )
    )
}

object EqSettings {
    const val BAND_COUNT = EqBands.COUNT
    const val MIN_GAIN_DB = -12f
    const val MAX_GAIN_DB = 12f
    const val GAIN_SNAP_DB = 0.1f
    const val MAX_PRESET_NAME_LENGTH = 32
    const val MAX_CUSTOM_PRESETS = 32
    const val CUSTOM_PRESET_ID = "custom"
    const val CUSTOM_PRESET_NAME = "Custom"

    fun sanitizeGainDb(gainDb: Float): Float =
        if (gainDb.isFinite()) gainDb.coerceIn(MIN_GAIN_DB, MAX_GAIN_DB) else 0f

    fun snapGainDb(gainDb: Float): Float {
        val safe = sanitizeGainDb(gainDb)
        return sanitizeGainDb((safe * 10f).roundToInt() / 10f)
    }

    fun normalizeGains(gains: List<Float>): List<Float> =
        List(BAND_COUNT) { index ->
            snapGainDb(gains.getOrElse(index) { 0f })
        }

    fun sanitizePresetName(raw: String): String? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty() || trimmed.length > MAX_PRESET_NAME_LENGTH) return null
        if (trimmed.any { it.isISOControl() }) return null
        return trimmed
    }
}

data class EqPreset(
    val id: String,
    val name: String,
    val gainsDb: List<Float>,
    val builtIn: Boolean = false
)

object EqPresets {
    const val FLAT_ID = "flat"
    const val BASS_BOOST_ID = "bass_boost"
    const val VOCAL_ID = "vocal"
    const val TREBLE_BOOST_ID = "treble_boost"
    const val CLUB_ID = "club"

    const val FLAT_NAME = "Flat"
    const val BASS_BOOST_NAME = "Bass Boost"
    const val VOCAL_NAME = "Vocal"
    const val TREBLE_BOOST_NAME = "Treble Boost"
    const val CLUB_NAME = "Club"

    val FLAT_GAINS: List<Float> = listOf(0f, 0f, 0f, 0f, 0f)

    val BUILT_IN_PRESETS: List<EqPreset> = listOf(
        EqPreset(FLAT_ID, FLAT_NAME, FLAT_GAINS, builtIn = true),
        EqPreset(BASS_BOOST_ID, BASS_BOOST_NAME, listOf(6f, 3f, 0f, 0f, 0f), builtIn = true),
        EqPreset(VOCAL_ID, VOCAL_NAME, listOf(-2f, 1f, 4f, 2f, 0f), builtIn = true),
        EqPreset(TREBLE_BOOST_ID, TREBLE_BOOST_NAME, listOf(0f, 0f, 0f, 3f, 6f), builtIn = true),
        EqPreset(CLUB_ID, CLUB_NAME, listOf(5f, 2f, -1f, 2f, 4f), builtIn = true)
    )

    private val BUILT_INS_BY_ID: Map<String, EqPreset> =
        BUILT_IN_PRESETS.associateBy { it.id }

    private val BUILT_IN_NAME_KEYS: Set<String> =
        BUILT_IN_PRESETS.mapTo(HashSet()) { nameKey(it.name) }

    fun builtIn(id: String): EqPreset? = BUILT_INS_BY_ID[id]

    fun isBuiltInId(id: String): Boolean = BUILT_INS_BY_ID.containsKey(id)

    fun newCustomId(existing: List<EqPreset>): String {
        val used = HashSet<String>()
        used.addAll(BUILT_INS_BY_ID.keys)
        used.add(EqSettings.CUSTOM_PRESET_ID)
        for (preset in existing) {
            used.add(preset.id)
        }
        var candidate: String
        do {
            candidate = "custom_" + UUID.randomUUID().toString()
        } while (candidate in used)
        return candidate
    }

    internal fun nameKey(name: String): String = name.trim().lowercase(Locale.ROOT)

    internal fun isNameReserved(name: String): Boolean = nameKey(name) in BUILT_IN_NAME_KEYS
}

enum class EqPresetError {
    INVALID_NAME,
    DUPLICATE_NAME,
    NOT_FOUND,
    BUILT_IN_PROTECTED,
    LIMIT_REACHED
}

sealed class EqPresetResult {
    data class Success(val state: DeckEqState, val preset: EqPreset? = null) : EqPresetResult()
    data class Error(val reason: EqPresetError) : EqPresetResult()
}

data class DeckEqState(
    val activePresetId: String = EqPresets.FLAT_ID,
    val gainsDb: List<Float> = EqPresets.FLAT_GAINS,
    val customPresets: List<EqPreset> = emptyList()
) {
    fun activePresetName(): String = when (activePresetId) {
        EqSettings.CUSTOM_PRESET_ID -> EqSettings.CUSTOM_PRESET_NAME
        else -> EqPresets.builtIn(activePresetId)?.name
            ?: customPresets.firstOrNull { it.id == activePresetId }?.name
            ?: EqPresets.FLAT_NAME
    }

    fun canonicalized(): DeckEqState {
        val safeCustom = sanitizeCustomPresets(customPresets)
        val builtIn = EqPresets.builtIn(activePresetId)
        if (builtIn != null) {
            return copy(
                activePresetId = builtIn.id,
                gainsDb = EqSettings.normalizeGains(builtIn.gainsDb),
                customPresets = safeCustom
            )
        }
        if (activePresetId == EqSettings.CUSTOM_PRESET_ID) {
            return copy(
                activePresetId = EqSettings.CUSTOM_PRESET_ID,
                gainsDb = EqSettings.normalizeGains(gainsDb),
                customPresets = safeCustom
            )
        }
        val selectedCustom = safeCustom.firstOrNull { it.id == activePresetId }
        if (selectedCustom != null) {
            return copy(
                activePresetId = selectedCustom.id,
                gainsDb = selectedCustom.gainsDb,
                customPresets = safeCustom
            )
        }
        return copy(
            activePresetId = EqPresets.FLAT_ID,
            gainsDb = EqPresets.FLAT_GAINS,
            customPresets = safeCustom
        )
    }

    fun selectPreset(presetId: String): EqPresetResult {
        val builtIn = EqPresets.builtIn(presetId)
        if (builtIn != null) {
            return EqPresetResult.Success(
                copy(
                    activePresetId = builtIn.id,
                    gainsDb = EqSettings.normalizeGains(builtIn.gainsDb)
                ),
                builtIn
            )
        }
        if (presetId == EqSettings.CUSTOM_PRESET_ID) {
            return EqPresetResult.Error(EqPresetError.NOT_FOUND)
        }
        val custom = customPresets.firstOrNull { it.id == presetId }
            ?: return EqPresetResult.Error(EqPresetError.NOT_FOUND)
        return EqPresetResult.Success(
            copy(
                activePresetId = custom.id,
                gainsDb = EqSettings.normalizeGains(custom.gainsDb)
            ),
            custom
        )
    }

    fun withManualGains(newGainsDb: List<Float>): DeckEqState {
        val normalized = EqSettings.normalizeGains(newGainsDb)
        if (normalized == gainsDb) return this
        return copy(
            activePresetId = EqSettings.CUSTOM_PRESET_ID,
            gainsDb = normalized
        )
    }

    fun adjustBand(index: Int, gainDb: Float): DeckEqState {
        if (index !in 0 until EqSettings.BAND_COUNT) return this
        val current = EqSettings.normalizeGains(gainsDb)
        val snapped = EqSettings.snapGainDb(gainDb)
        if (current[index] == snapped) return this
        val next = current.toMutableList()
        next[index] = snapped
        return copy(
            activePresetId = EqSettings.CUSTOM_PRESET_ID,
            gainsDb = next
        )
    }

    fun resetBand(index: Int): DeckEqState = adjustBand(index, 0f)

    fun resetToFlat(): DeckEqState = copy(
        activePresetId = EqPresets.FLAT_ID,
        gainsDb = EqPresets.FLAT_GAINS
    )

    fun saveCustomPreset(rawName: String): EqPresetResult {
        val name = EqSettings.sanitizePresetName(rawName)
            ?: return EqPresetResult.Error(EqPresetError.INVALID_NAME)
        if (customPresets.size >= EqSettings.MAX_CUSTOM_PRESETS) {
            return EqPresetResult.Error(EqPresetError.LIMIT_REACHED)
        }
        if (isNameTaken(name, excludeId = null)) {
            return EqPresetResult.Error(EqPresetError.DUPLICATE_NAME)
        }
        val preset = EqPreset(
            id = EqPresets.newCustomId(customPresets),
            name = name,
            gainsDb = EqSettings.normalizeGains(gainsDb),
            builtIn = false
        )
        return EqPresetResult.Success(
            copy(
                activePresetId = preset.id,
                gainsDb = preset.gainsDb,
                customPresets = customPresets + preset
            ),
            preset
        )
    }

    fun renameCustomPreset(presetId: String, rawName: String): EqPresetResult {
        if (EqPresets.isBuiltInId(presetId)) {
            return EqPresetResult.Error(EqPresetError.BUILT_IN_PROTECTED)
        }
        val existing = customPresets.firstOrNull { it.id == presetId }
            ?: return EqPresetResult.Error(EqPresetError.NOT_FOUND)
        val name = EqSettings.sanitizePresetName(rawName)
            ?: return EqPresetResult.Error(EqPresetError.INVALID_NAME)
        if (isNameTaken(name, excludeId = presetId)) {
            return EqPresetResult.Error(EqPresetError.DUPLICATE_NAME)
        }
        val updated = EqPreset(
            id = existing.id,
            name = name,
            gainsDb = EqSettings.normalizeGains(existing.gainsDb),
            builtIn = false
        )
        val nextCustom = customPresets.map { if (it.id == presetId) updated else it }
        return EqPresetResult.Success(copy(customPresets = nextCustom), updated)
    }

    fun deleteCustomPreset(presetId: String): EqPresetResult {
        if (EqPresets.isBuiltInId(presetId)) {
            return EqPresetResult.Error(EqPresetError.BUILT_IN_PROTECTED)
        }
        val existing = customPresets.firstOrNull { it.id == presetId }
            ?: return EqPresetResult.Error(EqPresetError.NOT_FOUND)
        val remaining = customPresets.filterNot { it.id == presetId }
        val nextState = if (activePresetId == presetId) {
            copy(
                activePresetId = EqPresets.FLAT_ID,
                gainsDb = EqPresets.FLAT_GAINS,
                customPresets = remaining
            )
        } else {
            copy(customPresets = remaining)
        }
        return EqPresetResult.Success(nextState, existing)
    }

    private fun isNameTaken(name: String, excludeId: String?): Boolean {
        if (EqPresets.isNameReserved(name)) return true
        val key = EqPresets.nameKey(name)
        return customPresets.any {
            it.id != excludeId && EqPresets.nameKey(it.name) == key
        }
    }

    companion object {
        private fun sanitizeCustomPresets(raw: List<EqPreset>): List<EqPreset> {
            val usedIds = HashSet<String>()
            usedIds.addAll(EqPresets.BUILT_IN_PRESETS.map { it.id })
            usedIds.add(EqSettings.CUSTOM_PRESET_ID)

            val usedNames = HashSet<String>()
            for (preset in EqPresets.BUILT_IN_PRESETS) {
                usedNames.add(EqPresets.nameKey(preset.name))
            }

            val result = ArrayList<EqPreset>()
            for (preset in raw) {
                if (result.size >= EqSettings.MAX_CUSTOM_PRESETS) break
                val id = preset.id
                if (id.isEmpty() || id.length > 64) continue
                if (id.any { it == '|' || it.isISOControl() || it.isWhitespace() }) continue
                if (!usedIds.add(id)) continue
                val name = EqSettings.sanitizePresetName(preset.name) ?: continue
                val nameKey = EqPresets.nameKey(name)
                if (!usedNames.add(nameKey)) continue
                result.add(
                    EqPreset(
                        id = id,
                        name = name,
                        gainsDb = EqSettings.normalizeGains(preset.gainsDb),
                        builtIn = false
                    )
                )
            }
            return result
        }
    }
}
