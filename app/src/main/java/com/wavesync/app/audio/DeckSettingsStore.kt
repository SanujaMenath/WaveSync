package com.wavesync.app.audio

import android.content.Context
import androidx.core.content.edit

/**
 * Versioned per-deck settings persistence, kept separate from Room
 * (`wavesync.db`) and from the BPM cache (`wavesync_bpm_cache`).
 *
 * The wire format is dependency-free plain text:
 * `v1|<activePresetId>|<g0,g1,g2,g3,g4>|<count>|<id>|<escapedName>|<gains>|...`
 */
object DeckSettingsStore {
    const val PREFS_NAME = "wavesync_deck_settings"
    const val PREFS_VERSION = "v1"
    const val KEY_DECK_A = "deck_a"
    const val KEY_DECK_B = "deck_b"

    private const val MAX_ENCODED_NAME_LENGTH = 400
    private const val HEX_DIGITS = "0123456789ABCDEF"

    fun keyForDeck(deckIndex: Int): String =
        if (deckIndex == 1) KEY_DECK_B else KEY_DECK_A

    fun encode(state: DeckEqState): String {
        val canonical = state.canonicalized()
        val out = StringBuilder()
        out.append(PREFS_VERSION).append('|')
        out.append(canonical.activePresetId).append('|')
        appendGains(out, canonical.gainsDb)
        out.append('|').append(canonical.customPresets.size)
        for (preset in canonical.customPresets) {
            out.append('|').append(preset.id)
            out.append('|').append(encodeName(preset.name))
            out.append('|')
            appendGains(out, preset.gainsDb)
        }
        return out.toString()
    }

    fun decode(raw: String?): DeckEqState? {
        if (raw.isNullOrEmpty()) return null
        return try {
            val parts = raw.split('|')
            if (parts.size < 4 || parts[0] != PREFS_VERSION) return null

            val activePresetId = parts[1]
            val headerGains = decodeGains(parts[2]) ?: return null
            val count = parts[3].toIntOrNull() ?: return null
            if (count < 0 || count > EqSettings.MAX_CUSTOM_PRESETS) return null

            val customPresets = ArrayList<EqPreset>(count)
            var partIndex = 4
            for (i in 0 until count) {
                if (partIndex + 2 >= parts.size) break
                val id = parts[partIndex]
                val encodedName = parts[partIndex + 1]
                val gainsRaw = parts[partIndex + 2]
                partIndex += 3

                val name = decodeName(encodedName) ?: continue
                val gains = decodeGains(gainsRaw) ?: continue
                customPresets.add(
                    EqPreset(
                        id = id,
                        name = name,
                        gainsDb = gains,
                        builtIn = false
                    )
                )
            }

            DeckEqState(
                activePresetId = activePresetId,
                gainsDb = headerGains,
                customPresets = customPresets
            ).canonicalized()
        } catch (_: Exception) {
            null
        }
    }

    fun loadEqState(context: Context, deckKey: String): DeckEqState {
        val prefs = context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val raw: String? = try {
            prefs.getString(deckKey, null)
        } catch (_: Exception) {
            prefs.edit { remove(deckKey) }
            return DeckEqState()
        } ?: return DeckEqState()

        val decoded = decode(raw)
        if (decoded == null) {
            // Corrupt entry: remove it so the next launch starts from defaults.
            prefs.edit { remove(deckKey) }
            return DeckEqState()
        }

        val canonicalRaw = encode(decoded)
        if (canonicalRaw != raw) {
            // Repair partially invalid data (out-of-range gains, duplicate names,
            // malformed custom entries) with the sanitized snapshot.
            prefs.edit { putString(deckKey, canonicalRaw) }
        }
        return decoded
    }

    fun saveEqState(context: Context, deckKey: String, state: DeckEqState) {
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit { putString(deckKey, encode(state)) }
    }

    private fun appendGains(out: StringBuilder, gainsDb: List<Float>) {
        for (index in 0 until EqSettings.BAND_COUNT) {
            if (index > 0) out.append(',')
            out.append(EqSettings.snapGainDb(gainsDb.getOrElse(index) { 0f }).toString())
        }
    }

    private fun decodeGains(raw: String): List<Float>? {
        val parts = raw.split(',')
        if (parts.size != EqSettings.BAND_COUNT) return null
        val gains = ArrayList<Float>(EqSettings.BAND_COUNT)
        for (part in parts) {
            val value = part.toFloatOrNull() ?: return null
            gains.add(EqSettings.sanitizeGainDb(value))
        }
        return EqSettings.normalizeGains(gains)
    }

    private fun encodeName(name: String): String {
        val out = StringBuilder(name.length)
        for (byte in name.toByteArray(Charsets.UTF_8)) {
            val value = byte.toInt() and 0xFF
            val isAllowed = value in 'A'.code..'Z'.code ||
                value in 'a'.code..'z'.code ||
                value in '0'.code..'9'.code ||
                value == ' '.code ||
                value == '_'.code ||
                value == '-'.code
            if (isAllowed) {
                out.append(value.toChar())
            } else {
                out.append('%')
                out.append(HEX_DIGITS[value ushr 4])
                out.append(HEX_DIGITS[value and 0x0F])
            }
        }
        return out.toString()
    }

    private fun decodeName(encoded: String): String? {
        if (encoded.length > MAX_ENCODED_NAME_LENGTH) return null
        val bytes = ByteArray(encoded.length)
        var count = 0
        var i = 0
        while (i < encoded.length) {
            val ch = encoded[i]
            if (ch == '%') {
                if (i + 2 >= encoded.length) return null
                val hi = hexValue(encoded[i + 1])
                val lo = hexValue(encoded[i + 2])
                if (hi < 0 || lo < 0) return null
                bytes[count++] = ((hi shl 4) or lo).toByte()
                i += 3
            } else {
                if (ch.code > 0x7F) return null
                bytes[count++] = ch.code.toByte()
                i++
            }
        }
        return String(bytes, 0, count, Charsets.UTF_8)
    }

    private fun hexValue(ch: Char): Int = when (ch) {
        in '0'..'9' -> ch - '0'
        in 'A'..'F' -> ch - 'A' + 10
        in 'a'..'f' -> ch - 'a' + 10
        else -> -1
    }
}
