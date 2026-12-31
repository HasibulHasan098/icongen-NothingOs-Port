package space.linuxct.nothing.icongen

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.graphics.drawable.AdaptiveIconDrawable
import android.os.Build
import java.io.File
import java.io.IOException
import kotlin.math.max
import kotlin.math.min

/** Makes a selected picture into a single-color foreground mask. */
internal object CustomIconGlyphs {
    private const val SOURCE_SIZE = 512
    private const val GLYPH_SCALE = .3888889f
    private const val HUE_BINS = 24

    fun render(file: File): LauncherGlyphs {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) throw IOException("The selected picture could not be decoded")
        val sample = sampleSize(bounds.outWidth, bounds.outHeight)
        val bitmap = BitmapFactory.decodeFile(
            file.absolutePath,
            BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
            },
        ) ?: throw IOException("The selected picture could not be decoded")
        return try {
            render(bitmap, preferDominantColor = false)
                ?: throw IOException("No foreground shape was found in the selected picture")
        } finally {
            bitmap.recycle()
        }
    }

    fun render(drawable: Drawable, preferDominantColor: Boolean = false): LauncherGlyphs? =
        DrawableBounds.preserve(drawable) {
            val bitmap = Bitmap.createBitmap(SOURCE_SIZE, SOURCE_SIZE, Bitmap.Config.ARGB_8888)
            try {
                val source = if (Build.VERSION.SDK_INT >= 26 && drawable is AdaptiveIconDrawable) {
                    drawable.foreground ?: drawable
                } else drawable
                source.setBounds(0, 0, SOURCE_SIZE, SOURCE_SIZE)
                source.draw(Canvas(bitmap))
                render(bitmap, preferDominantColor)
            } finally {
                bitmap.recycle()
            }
        }

    fun needsFallback(glyph: Bitmap): Boolean {
        val pixels = IntArray(glyph.width * glyph.height)
        glyph.getPixels(pixels, 0, glyph.width, 0, 0, glyph.width, glyph.height)
        var left = glyph.width
        var top = glyph.height
        var right = -1
        var bottom = -1
        var filled = 0
        for (index in pixels.indices) {
            if (Color.alpha(pixels[index]) < 32) continue
            val x = index % glyph.width
            val y = index / glyph.width
            left = min(left, x)
            top = min(top, y)
            right = max(right, x)
            bottom = max(bottom, y)
            filled++
        }
        if (right < left || bottom < top) return true
        val area = (right - left + 1) * (bottom - top + 1)
        return area > 0 && filled.toFloat() / area >= .86f
    }

    private fun render(source: Bitmap, preferDominantColor: Boolean): LauncherGlyphs? {
        val pixels = IntArray(source.width * source.height)
        source.getPixels(pixels, 0, source.width, 0, 0, source.width, source.height)
        val hues = IntArray(HUE_BINS)
        val hsv = FloatArray(3)
        var transparent = 0
        for (color in pixels) {
            val alpha = Color.alpha(color)
            if (alpha < 250) transparent++
            if (alpha < 32) continue
            Color.colorToHSV(color, hsv)
            if (hsv[1] >= .18f) {
                val bin = ((hsv[0] / 360f * HUE_BINS).toInt()).coerceIn(0, HUE_BINS - 1)
                hues[bin]++
            }
        }
        val dominantBin = hues.indices.maxByOrNull { hues[it] }
        val hasDominantColor = dominantBin != null && hues[dominantBin] > 0
        val useColorMask = hasDominantColor && (preferDominantColor || transparent < pixels.size * .02f)
        val useAlphaMask = !useColorMask && transparent >= pixels.size * .02f
        var left = source.width
        var top = source.height
        var right = -1
        var bottom = -1
        var content = 0
        for (index in pixels.indices) {
            val color = pixels[index]
            val sourceAlpha = Color.alpha(color)
            val alpha = when {
                sourceAlpha < 8 -> 0
                useAlphaMask -> sourceAlpha
                useColorMask -> {
                    Color.colorToHSV(color, hsv)
                    val saturation = hsv[1]
                    val bin = ((hsv[0] / 360f * HUE_BINS).toInt()).coerceIn(0, HUE_BINS - 1)
                    val distance = min(
                        (bin - requireNotNull(dominantBin) + HUE_BINS) % HUE_BINS,
                        (requireNotNull(dominantBin) - bin + HUE_BINS) % HUE_BINS,
                    )
                    if (distance > 2 || saturation < .12f) 0
                    else (sourceAlpha * ((saturation - .08f) / .62f).coerceIn(0f, 1f)).toInt()
                }
                else -> {
                    val luma = (Color.red(color) * .2126f + Color.green(color) * .7152f +
                        Color.blue(color) * .0722f)
                    (sourceAlpha * ((220f - luma) / 160f).coerceIn(0f, 1f)).toInt()
                }
            }
            pixels[index] = if (alpha > 8) Color.argb(alpha, 255, 255, 255) else Color.TRANSPARENT
            if (alpha > 8) {
                val x = index % source.width
                val y = index / source.width
                left = min(left, x)
                top = min(top, y)
                right = max(right, x)
                bottom = max(bottom, y)
                content++
            }
        }
        if (right < left || bottom < top || content == 0) return null
        val mask = Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888)
        val glyph = Bitmap.createBitmap(IconArtwork.ICON_SIZE, IconArtwork.ICON_SIZE, Bitmap.Config.ARGB_8888)
        try {
            mask.setPixels(pixels, 0, source.width, 0, 0, source.width, source.height)
            val extent = max(right - left + 1, bottom - top + 1)
            val scale = IconArtwork.ICON_SIZE * GLYPH_SCALE / extent
            val width = (right - left + 1) * scale
            val height = (bottom - top + 1) * scale
            val cx = IconArtwork.ICON_SIZE / 2f
            val cy = IconArtwork.ICON_SIZE / 2f
            val destination = RectF(cx - width / 2, cy - height / 2, cx + width / 2, cy + height / 2)
            Canvas(glyph).drawBitmap(
                mask,
                Rect(left, top, right + 1, bottom + 1),
                destination,
                Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG),
            )
            return LauncherGlyphs(glyph)
        } catch (failure: Throwable) {
            glyph.recycle()
            throw failure
        } finally {
            mask.recycle()
        }
    }

    private fun sampleSize(width: Int, height: Int): Int {
        var sample = 1
        while (max(width / sample, height / sample) > SOURCE_SIZE * 2) sample *= 2
        return sample
    }
}
