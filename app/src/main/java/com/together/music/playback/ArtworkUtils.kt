package com.together.music.playback

import android.graphics.Bitmap
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import com.together.music.data.MusicTrack
import kotlin.math.max
import kotlin.math.min

data class PlayerPalette(
    val top: Color = Color(0xFF34234E),
    val middle: Color = Color(0xFF1A1428),
    val bottom: Color = Color(0xFF0B0B12),
    val accent: Color = Color(0xFFA78BFA)
)

fun upgradeYtmArtworkUrl(url: String, sizePx: Int = 544): String {
    if (!url.contains("googleusercontent.com")) return url
    val clean = url.trim()
    val sized = Regex("=w\\d+-h\\d+[^\\s]*").replace(clean, "=w$sizePx-h$sizePx-l90-rj")
    return if (sized != clean) sized else Regex("=s\\d+[^\\s]*").replace(clean, "=s$sizePx")
}

fun MusicTrack.artworkUrls(preferHighRes: Boolean = true): List<String> = buildList {
    val cleanId = videoId.trim()
    val isYtmThumb = thumbnail.contains("googleusercontent.com")
    if (isYtmThumb) {
        add(if (preferHighRes) upgradeYtmArtworkUrl(thumbnail, 544) else thumbnail)
    }
    if (preferHighRes && cleanId.isNotEmpty()) {
        val maxres = "https://i.ytimg.com/vi/$cleanId/maxresdefault.jpg"
        if (maxres !in this) add(maxres)
    }
    if (thumbnail.isNotBlank() && !isYtmThumb) {
        add(thumbnail)
    }
    if (!preferHighRes && cleanId.isNotEmpty()) {
        val mq = "https://i.ytimg.com/vi/$cleanId/mqdefault.jpg"
        if (mq !in this) add(mq)
    }
    if (cleanId.isNotEmpty()) {
        val hq = "https://i.ytimg.com/vi/$cleanId/hqdefault.jpg"
        if (hq !in this) add(hq)
    }
}

fun MusicTrack.primaryArtworkUrl(): String =
    thumbnail.ifBlank { "https://i.ytimg.com/vi/${videoId.trim()}/hqdefault.jpg" }

fun isLetterboxedYouTubeThumb(url: String?): Boolean =
    url != null && url.contains("i.ytimg.com/vi/") && (url.contains("/hqdefault.") || url.contains("/default.") || url.contains("/sddefault."))

fun extractPlayerPalette(bitmap: Bitmap): PlayerPalette {
    val scaled = Bitmap.createScaledBitmap(bitmap, 24, 24, true)
    try {
        var rSum = 0L
        var gSum = 0L
        var bSum = 0L
        var count = 0
        var bestAccent = Color(0xFFA78BFA)
        var bestScore = -1f
        val hsv = FloatArray(3)
        // Skip the outer 2px border so any baked-in thumbnail letterboxing doesn't skew the palette.
        for (y in 3 until 21) {
            for (x in 3 until 21) {
                val pixel = scaled.getPixel(x, y)
                val r = android.graphics.Color.red(pixel)
                val g = android.graphics.Color.green(pixel)
                val b = android.graphics.Color.blue(pixel)
                android.graphics.Color.RGBToHSV(r, g, b, hsv)
                val sat = hsv[1]
                val valB = hsv[2]
                if (valB > 0.12f) {
                    rSum += r
                    gSum += g
                    bSum += b
                    count++
                }
                val score = sat * 1.4f + valB * 0.6f
                if (sat > 0.25f && valB in 0.28f..0.95f && score > bestScore) {
                    bestScore = score
                    bestAccent = Color(r, g, b)
                }
            }
        }
        if (count == 0) return PlayerPalette()
        val avgColor = Color((rSum / count).toInt(), (gSum / count).toInt(), (bSum / count).toInt())
        val top = darkenAndSaturate(bestAccent.takeIf { bestScore > 0f } ?: avgColor, targetValue = 0.34f, minSat = 0.32f)
        val middle = darkenAndSaturate(avgColor, targetValue = 0.16f, minSat = 0.24f)
        val bottom = Color(0xFF0A0A10)
        val accent = lightenForAccent(bestAccent)
        return PlayerPalette(top = top, middle = middle, bottom = bottom, accent = accent)
    } finally {
        if (scaled !== bitmap) scaled.recycle()
    }
}

private fun darkenAndSaturate(color: Color, targetValue: Float, minSat: Float): Color {
    val hsv = FloatArray(3)
    android.graphics.Color.colorToHSV(color.toArgb(), hsv)
    hsv[1] = max(hsv[1], minSat).coerceAtMost(0.75f)
    hsv[2] = min(max(hsv[2] * 0.55f, targetValue * 0.65f), targetValue)
    return Color(android.graphics.Color.HSVToColor(hsv))
}

private fun lightenForAccent(color: Color): Color {
    val hsv = FloatArray(3)
    android.graphics.Color.colorToHSV(color.toArgb(), hsv)
    hsv[1] = hsv[1].coerceIn(0.28f, 0.72f)
    hsv[2] = max(hsv[2], 0.82f)
    return Color(android.graphics.Color.HSVToColor(hsv))
}
