package com.together.music.playback

import android.util.Log
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.roundToInt

enum class AudioChannelMode(val id: String, val shortLabel: String, val label: String) {
    BOTH("both", "Both", "Both ears (Stereo)"),
    LEFT("left", "L", "Left earbud only"),
    RIGHT("right", "R", "Right earbud only"),
    SWAP("swap", "Swap", "Swapped L ↔ R");

    fun swapped(): AudioChannelMode = when (this) {
        LEFT -> RIGHT
        RIGHT -> LEFT
        BOTH -> SWAP
        SWAP -> BOTH
    }

    companion object {
        fun fromId(id: String?): AudioChannelMode = entries.firstOrNull { it.id == id } ?: BOTH
    }
}

internal fun swapSplitEar(current: AudioChannelMode): AudioChannelMode = when (current) {
    AudioChannelMode.LEFT -> AudioChannelMode.RIGHT
    AudioChannelMode.RIGHT -> AudioChannelMode.LEFT
    AudioChannelMode.BOTH, AudioChannelMode.SWAP -> AudioChannelMode.LEFT
}

internal fun partnerComplementChannel(mySide: AudioChannelMode): AudioChannelMode = when (mySide) {
    AudioChannelMode.LEFT -> AudioChannelMode.RIGHT
    AudioChannelMode.RIGHT -> AudioChannelMode.LEFT
    AudioChannelMode.SWAP -> AudioChannelMode.SWAP
    AudioChannelMode.BOTH -> AudioChannelMode.BOTH
}

internal fun routeStereoShort(left: Short, right: Short, mode: AudioChannelMode): Pair<Short, Short> = when (mode) {
    AudioChannelMode.BOTH -> left to right
    AudioChannelMode.SWAP -> right to left
    AudioChannelMode.LEFT -> {
        val mono = ((left.toInt() + right.toInt()) * 0.65f)
            .roundToInt()
            .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
            .toShort()
        mono to 0
    }
    AudioChannelMode.RIGHT -> {
        val mono = ((left.toInt() + right.toInt()) * 0.65f)
            .roundToInt()
            .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
            .toShort()
        0.toShort() to mono
    }
}

internal fun routeStereoFloat(left: Float, right: Float, mode: AudioChannelMode): Pair<Float, Float> = when (mode) {
    AudioChannelMode.BOTH -> left to right
    AudioChannelMode.SWAP -> right to left
    AudioChannelMode.LEFT -> {
        val mono = ((left + right) * 0.65f).coerceIn(-1f, 1f)
        mono to 0f
    }
    AudioChannelMode.RIGHT -> {
        val mono = ((left + right) * 0.65f).coerceIn(-1f, 1f)
        0f to mono
    }
}

internal fun downmixFrameToStereoFloat(samples: FloatArray, channelCount: Int): Pair<Float, Float> = when {
    channelCount <= 0 -> 0f to 0f
    channelCount == 1 -> samples[0] to samples[0]
    channelCount == 2 -> samples[0] to samples[1]
    channelCount == 4 -> {
        // Quad (FL, FR, BL, BR)
        val left = ((samples[0] + samples[2] * 0.7f) * 0.78f).coerceIn(-1f, 1f)
        val right = ((samples[1] + samples[3] * 0.7f) * 0.78f).coerceIn(-1f, 1f)
        left to right
    }
    else -> {
        // 3ch / 5.1 / 7.1 (FL, FR, FC, LFE, SL/BL, SR/BR, ...)
        val fc = if (channelCount >= 3) samples[2] * 0.707f else 0f
        val lfe = if (channelCount >= 4) samples[3] * 0.25f else 0f
        val sl = if (channelCount >= 5) samples[4] * 0.7f else 0f
        val sr = if (channelCount >= 6) samples[5] * 0.7f else 0f
        val rl = if (channelCount >= 7) samples[6] * 0.6f else 0f
        val rr = if (channelCount >= 8) samples[7] * 0.6f else 0f
        val left = ((samples[0] + fc + lfe + sl + rl) * 0.72f).coerceIn(-1f, 1f)
        val right = ((samples[1] + fc + lfe + sr + rr) * 0.72f).coerceIn(-1f, 1f)
        left to right
    }
}

internal fun hardwareStereoGains(mode: AudioChannelMode, masterVolume: Float): Pair<Float, Float> {
    val v = masterVolume.coerceIn(0f, 1f)
    return when (mode) {
        AudioChannelMode.BOTH, AudioChannelMode.SWAP -> v to v
        AudioChannelMode.LEFT -> v to 0f
        AudioChannelMode.RIGHT -> 0f to v
    }
}

@UnstableApi
class ChannelBalanceProcessor : BaseAudioProcessor() {
    @Volatile
    var mode: AudioChannelMode = AudioChannelMode.BOTH

    private var fastStereoDirect: Boolean = true
    private val frameScratch = FloatArray(8)

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        val ch = inputAudioFormat.channelCount
        val enc = inputAudioFormat.encoding
        if (ch !in 1..8 || !isSupportedEncoding(enc)) {
            Log.w("TogetherPlayback", "ChannelBalance unsupported format ch=$ch enc=$enc")
            return AudioProcessor.AudioFormat.NOT_SET
        }
        val isNativeStereo = ch == 2 && (enc == C.ENCODING_PCM_16BIT || enc == C.ENCODING_PCM_FLOAT)
        fastStereoDirect = isNativeStereo
        val outEnc = if (enc == C.ENCODING_PCM_FLOAT) C.ENCODING_PCM_FLOAT else C.ENCODING_PCM_16BIT
        val outFormat = AudioProcessor.AudioFormat(inputAudioFormat.sampleRate, 2, outEnc)
        Log.i(
            "TogetherPlayback",
            "ChannelBalance configured: in=${ch}ch/$enc/${inputAudioFormat.sampleRate}Hz -> out=2ch/$outEnc mode=${mode.id}"
        )
        return outFormat
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val startPos = inputBuffer.position()
        val limit = inputBuffer.limit()
        val bytesPerFrame = inputAudioFormat.bytesPerFrame
        if (bytesPerFrame <= 0) return
        val frameCount = (limit - startPos) / bytesPerFrame
        if (frameCount <= 0) return
        val alignedBytes = frameCount * bytesPerFrame

        val currentMode = mode
        val inOrder = inputBuffer.order()
        val outEnc = outputAudioFormat.encoding
        val outBytesPerFrame = if (outEnc == C.ENCODING_PCM_FLOAT) 8 else 4
        val output = replaceOutputBuffer(frameCount * outBytesPerFrame)
        output.order(ByteOrder.nativeOrder())

        if (fastStereoDirect) {
            if (currentMode == AudioChannelMode.BOTH && inOrder == ByteOrder.nativeOrder()) {
                val slice = inputBuffer.slice()
                slice.limit(alignedBytes)
                output.put(slice)
                inputBuffer.position(startPos + alignedBytes)
            } else if (inputAudioFormat.encoding == C.ENCODING_PCM_FLOAT) {
                for (i in 0 until frameCount) {
                    val (l, r) = routeStereoFloat(inputBuffer.getFloat(), inputBuffer.getFloat(), currentMode)
                    output.putFloat(l)
                    output.putFloat(r)
                }
            } else {
                for (i in 0 until frameCount) {
                    val (l, r) = routeStereoShort(inputBuffer.getShort(), inputBuffer.getShort(), currentMode)
                    output.putShort(l)
                    output.putShort(r)
                }
            }
        } else {
            val ch = inputAudioFormat.channelCount
            val inEnc = inputAudioFormat.encoding
            for (f in 0 until frameCount) {
                for (c in 0 until ch) {
                    frameScratch[c] = readNormalizedSample(inputBuffer, inEnc)
                }
                val (rawL, rawR) = downmixFrameToStereoFloat(frameScratch, ch)
                val (l, r) = routeStereoFloat(rawL, rawR, currentMode)
                if (outEnc == C.ENCODING_PCM_FLOAT) {
                    output.putFloat(l)
                    output.putFloat(r)
                } else {
                    output.putShort((l * 32767f).roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort())
                    output.putShort((r * 32767f).roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort())
                }
            }
        }
        output.flip()
    }

    private fun isSupportedEncoding(enc: Int): Boolean = when (enc) {
        C.ENCODING_PCM_8BIT,
        C.ENCODING_PCM_16BIT,
        C.ENCODING_PCM_16BIT_BIG_ENDIAN,
        C.ENCODING_PCM_24BIT,
        C.ENCODING_PCM_24BIT_BIG_ENDIAN,
        C.ENCODING_PCM_32BIT,
        C.ENCODING_PCM_32BIT_BIG_ENDIAN,
        C.ENCODING_PCM_FLOAT -> true
        else -> false
    }

    private fun readNormalizedSample(buf: ByteBuffer, encoding: Int): Float = when (encoding) {
        C.ENCODING_PCM_FLOAT -> buf.getFloat().coerceIn(-1f, 1f)
        C.ENCODING_PCM_16BIT -> buf.getShort() / 32768f
        C.ENCODING_PCM_16BIT_BIG_ENDIAN -> {
            val hi = buf.get().toInt()
            val lo = buf.get().toInt() and 0xFF
            ((hi shl 8) or lo).toShort() / 32768f
        }
        C.ENCODING_PCM_8BIT -> (((buf.get().toInt() and 0xFF) - 128) / 128f)
        C.ENCODING_PCM_24BIT -> {
            val b0 = buf.get().toInt() and 0xFF
            val b1 = buf.get().toInt() and 0xFF
            val b2 = buf.get().toInt() // signed MSByte
            ((b2 shl 16) or (b1 shl 8) or b0) / 8388608f
        }
        C.ENCODING_PCM_24BIT_BIG_ENDIAN -> {
            val b2 = buf.get().toInt() // signed MSByte
            val b1 = buf.get().toInt() and 0xFF
            val b0 = buf.get().toInt() and 0xFF
            ((b2 shl 16) or (b1 shl 8) or b0) / 8388608f
        }
        C.ENCODING_PCM_32BIT -> (buf.getInt() / 2147483648.0).toFloat()
        C.ENCODING_PCM_32BIT_BIG_ENDIAN -> {
            val b3 = buf.get().toInt()
            val b2 = buf.get().toInt() and 0xFF
            val b1 = buf.get().toInt() and 0xFF
            val b0 = buf.get().toInt() and 0xFF
            (((b3 shl 24) or (b2 shl 16) or (b1 shl 8) or b0) / 2147483648.0).toFloat()
        }
        else -> 0f
    }
}
