package com.together.music.playback

import android.media.audiofx.BassBoost
import android.media.audiofx.Equalizer
import android.util.Log
import kotlin.math.abs
import kotlin.math.roundToInt

enum class PlaybackSpeedMode(
    val id: String,
    val speed: Float,
    val pitch: Float,
    val label: String,
    val shortLabel: String,
    val detail: String
) {
    SLOWED("slowed", 0.85f, 1.0f, "0.85x Slowed", "0.85x Slowed", "Dreamy slowed reverb pace"),
    CHILL("chill", 0.92f, 1.0f, "0.92x Chill", "0.92x Chill", "Relaxed late-night tempo"),
    NORMAL("normal", 1.0f, 1.0f, "1.0x Normal", "1.0x Normal", "Original studio tempo"),
    SPED_UP("sped_up", 1.15f, 1.0f, "1.15x Sped Up", "1.15x Sped", "Upbeat high-energy tempo");

    companion object {
        fun fromId(raw: String?): PlaybackSpeedMode =
            entries.firstOrNull { it.id == raw } ?: NORMAL
    }
}

enum class EqPreset(
    val id: String,
    val label: String,
    val normalizedBands: List<Float>,
    val defaultBass: Float
) {
    FLAT("flat", "Flat", listOf(0f, 0f, 0f, 0f, 0f), 0f),
    BASS_BOOST("bass_boost", "Bass Boost", listOf(0.82f, 0.50f, -0.05f, 0.12f, 0.22f), 0.65f),
    LATE_NIGHT("late_night", "Late Night Warm", listOf(0.45f, 0.30f, 0.05f, -0.18f, -0.32f), 0.32f),
    VOCAL_CLEAR("vocal_clear", "Vocal Clear", listOf(-0.22f, 0.08f, 0.44f, 0.52f, 0.24f), 0.12f),
    LOFI_SOFT("lofi_soft", "Lo-Fi Soft", listOf(0.38f, 0.30f, 0.14f, -0.36f, -0.58f), 0.28f),
    CUSTOM("custom", "Custom", listOf(0f, 0f, 0f, 0f, 0f), 0f);

    companion object {
        val selectablePresets: List<EqPreset> = listOf(FLAT, BASS_BOOST, LATE_NIGHT, VOCAL_CLEAR, LOFI_SOFT)

        fun fromId(raw: String?): EqPreset =
            entries.firstOrNull { it.id == raw } ?: FLAT
    }
}

data class AudioFxHardwareStatus(
    val attachedSessionId: Int = 0,
    val supported: Boolean = true,
    val bandLabels: List<String> = EqMath.DEFAULT_BAND_LABELS,
    val minBandMb: Short = -1500,
    val maxBandMb: Short = 1500
)

object EqMath {
    val DEFAULT_BAND_LABELS = listOf("60 Hz", "230 Hz", "910 Hz", "3.6 kHz", "14 kHz")

    fun normalizeBandList(levels: List<Float>, targetCount: Int = 5): List<Float> =
        List(targetCount) { idx -> levels.getOrElse(idx) { 0f }.coerceIn(-1f, 1f) }

    fun resampleBandCurve(fiveBandNormalized: List<Float>, targetBands: Int): List<Float> {
        if (targetBands <= 0) return emptyList()
        val src = normalizeBandList(fiveBandNormalized, 5)
        if (targetBands == src.size) return src
        if (targetBands == 1) return listOf(src[2])
        return List(targetBands) { i ->
            val pos = i.toFloat() * (src.size - 1) / (targetBands - 1)
            val lo = pos.toInt().coerceIn(0, src.lastIndex)
            val hi = (lo + 1).coerceIn(0, src.lastIndex)
            val frac = pos - lo
            (src[lo] * (1f - frac) + src[hi] * frac).coerceIn(-1f, 1f)
        }
    }

    fun normalizedToMillibels(norm: Float, minMb: Short, maxMb: Short): Short {
        val clamped = norm.coerceIn(-1f, 1f)
        val raw = if (clamped >= 0f) clamped * maxMb.toFloat() else (-clamped) * minMb.toFloat()
        return raw.roundToInt().coerceIn(minMb.toInt(), maxMb.toInt()).toShort()
    }

    fun bassNormalizedToStrength(bassNormalized: Float): Short =
        (bassNormalized.coerceIn(0f, 1f) * 1000f).roundToInt().coerceIn(0, 1000).toShort()

    fun normalizedToDbLabel(norm: Float, minMb: Short = -1500, maxMb: Short = 1500): String {
        val mb = normalizedToMillibels(norm, minMb, maxMb)
        val db = (mb / 100f).roundToInt()
        return when {
            db > 0 -> "+${db}dB"
            db < 0 -> "${db}dB"
            else -> "0dB"
        }
    }

    fun formatCenterFrequency(milliHz: Int): String {
        val hz = (milliHz / 1000f).roundToInt().coerceAtLeast(1)
        return if (hz >= 1000) {
            val khz = hz / 1000f
            if (abs(khz - khz.roundToInt()) < 0.08f) "${khz.roundToInt()} kHz"
            else String.format(java.util.Locale.US, "%.1f kHz", khz)
        } else {
            "$hz Hz"
        }
    }

    fun encodeBandsCsv(bands: List<Float>): String =
        normalizeBandList(bands, 5).joinToString(",") { String.format(java.util.Locale.US, "%.3f", it) }

    fun decodeBandsCsv(raw: String?): List<Float> {
        if (raw.isNullOrBlank()) return EqPreset.FLAT.normalizedBands
        val parsed = raw.split(',').mapNotNull { it.trim().toFloatOrNull() }
        return if (parsed.isEmpty()) EqPreset.FLAT.normalizedBands else normalizeBandList(parsed, 5)
    }
}

object AudioFxController {
    private var attachedSessionId: Int = 0
    private var equalizer: Equalizer? = null
    private var bassBoost: BassBoost? = null

    private var currentPreset: EqPreset = EqPreset.FLAT
    private var currentBands: List<Float> = EqPreset.FLAT.normalizedBands
    private var currentBass: Float = 0f
    @Volatile
    private var splitMonoBypass: Boolean = false

    var hardwareStatus: AudioFxHardwareStatus = AudioFxHardwareStatus()
        private set

    @Synchronized
    fun attachToSession(sessionId: Int): AudioFxHardwareStatus {
        if (sessionId <= 0) {
            return hardwareStatus
        }
        if (attachedSessionId == sessionId && equalizer != null) {
            applyCurrentFx()
            return hardwareStatus
        }
        releaseEffects()
        attachedSessionId = sessionId
        val eq = runCatching { Equalizer(0, sessionId) }.onFailure {
            Log.w("TogetherAudioFx", "Equalizer unavailable on session $sessionId: ${it.message}")
        }.getOrNull()
        val bass = runCatching { BassBoost(0, sessionId) }.onFailure {
            Log.w("TogetherAudioFx", "BassBoost unavailable on session $sessionId: ${it.message}")
        }.getOrNull()
        equalizer = eq
        bassBoost = bass
        val labels = if (eq != null) {
            val count = eq.numberOfBands.toInt().coerceAtLeast(0)
            if (count == 5) {
                List(5) { band -> EqMath.formatCenterFrequency(eq.getCenterFreq(band.toShort())) }
            } else if (count > 5) {
                List(5) { idx ->
                    val mapped = (idx.toFloat() * (count - 1) / 4f).roundToInt().coerceIn(0, count - 1)
                    EqMath.formatCenterFrequency(eq.getCenterFreq(mapped.toShort()))
                }
            } else EqMath.DEFAULT_BAND_LABELS
        } else EqMath.DEFAULT_BAND_LABELS
        val range = runCatching { eq?.bandLevelRange }.getOrNull()
        val minMb = range?.getOrNull(0) ?: (-1500).toShort()
        val maxMb = range?.getOrNull(1) ?: 1500.toShort()
        hardwareStatus = AudioFxHardwareStatus(
            attachedSessionId = sessionId,
            supported = eq != null || bass != null,
            bandLabels = labels,
            minBandMb = minMb,
            maxBandMb = maxMb
        )
        applyCurrentFx()
        return hardwareStatus
    }

    @Synchronized
    fun updateSettings(preset: EqPreset, bands: List<Float>, bassNormalized: Float): AudioFxHardwareStatus {
        currentPreset = preset
        currentBands = EqMath.normalizeBandList(bands, 5)
        currentBass = bassNormalized.coerceIn(0f, 1f)
        applyCurrentFx()
        return hardwareStatus
    }

    @Synchronized
    fun setSplitMonoBypass(bypass: Boolean) {
        if (splitMonoBypass == bypass) return
        splitMonoBypass = bypass
        applyCurrentFx()
    }

    @Synchronized
    private fun applyCurrentFx() {
        val anyBandActive = currentBands.any { abs(it) > 0.02f }
        val eqActive = currentPreset != EqPreset.FLAT || anyBandActive
        equalizer?.let { eq ->
            runCatching {
                eq.enabled = eqActive
                val bandCount = eq.numberOfBands.toInt().coerceAtLeast(0)
                val range = eq.bandLevelRange
                val minMb = range.getOrNull(0) ?: (-1500).toShort()
                val maxMb = range.getOrNull(1) ?: 1500.toShort()
                val curve = if (eqActive) EqMath.resampleBandCurve(currentBands, bandCount) else List(bandCount) { 0f }
                for (band in 0 until bandCount) {
                    val levelMb = EqMath.normalizedToMillibels(curve[band], minMb, maxMb)
                    eq.setBandLevel(band.toShort(), levelMb)
                }
            }.onFailure {
                Log.w("TogetherAudioFx", "Equalizer apply failed: ${it.message}")
            }
        }
        bassBoost?.let { bass ->
            runCatching {
                val strength = EqMath.bassNormalizedToStrength(currentBass)
                val active = !splitMonoBypass && strength > 10
                bass.enabled = active
                if (bass.strengthSupported && active) {
                    bass.setStrength(strength)
                } else if (bass.strengthSupported && !active) {
                    bass.setStrength(0)
                }
            }.onFailure {
                Log.w("TogetherAudioFx", "BassBoost apply failed: ${it.message}")
            }
        }
    }

    @Synchronized
    fun release() {
        releaseEffects()
        attachedSessionId = 0
    }

    private fun releaseEffects() {
        runCatching { equalizer?.release() }
        runCatching { bassBoost?.release() }
        equalizer = null
        bassBoost = null
    }
}
