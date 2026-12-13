package com.together.music.playback

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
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

@UnstableApi
class ChannelBalanceProcessor : BaseAudioProcessor() {
    @Volatile
    var mode: AudioChannelMode = AudioChannelMode.BOTH

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        val supportedEncoding = inputAudioFormat.encoding == C.ENCODING_PCM_16BIT ||
            inputAudioFormat.encoding == C.ENCODING_PCM_FLOAT
        return if (inputAudioFormat.channelCount == 2 && supportedEncoding) {
            inputAudioFormat
        } else {
            AudioProcessor.AudioFormat.NOT_SET
        }
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val startPos = inputBuffer.position()
        val limit = inputBuffer.limit()
        val bytesPerFrame = inputAudioFormat.bytesPerFrame
        if (bytesPerFrame <= 0) return
        val alignedBytes = ((limit - startPos) / bytesPerFrame) * bytesPerFrame
        if (alignedBytes <= 0) return

        val currentMode = mode
        val output = replaceOutputBuffer(alignedBytes)
        if (currentMode == AudioChannelMode.BOTH) {
            val slice = inputBuffer.slice()
            slice.limit(alignedBytes)
            output.put(slice)
            inputBuffer.position(startPos + alignedBytes)
        } else if (inputAudioFormat.encoding == C.ENCODING_PCM_FLOAT) {
            val frames = alignedBytes / 8
            for (i in 0 until frames) {
                val (l, r) = routeStereoFloat(inputBuffer.getFloat(), inputBuffer.getFloat(), currentMode)
                output.putFloat(l)
                output.putFloat(r)
            }
        } else {
            val frames = alignedBytes / 4
            for (i in 0 until frames) {
                val (l, r) = routeStereoShort(inputBuffer.getShort(), inputBuffer.getShort(), currentMode)
                output.putShort(l)
                output.putShort(r)
            }
        }
        output.flip()
    }
}
