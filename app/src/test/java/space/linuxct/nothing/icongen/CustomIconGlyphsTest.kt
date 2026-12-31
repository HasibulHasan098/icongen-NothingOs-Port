package space.linuxct.nothing.icongen

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.drawable.BitmapDrawable
import org.robolectric.RuntimeEnvironment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, sdk = [35])
class CustomIconGlyphsTest {
    @Test fun dominantColorMaskDropsTheWhitePlateAndKeepsTheColoredLogo() {
        val source = Bitmap.createBitmap(128, 128, Bitmap.Config.ARGB_8888)
        val glyphs = try {
            val canvas = Canvas(source)
            canvas.drawCircle(64f, 64f, 58f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE })
            canvas.drawRect(34f, 34f, 94f, 94f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.RED
                style = Paint.Style.STROKE
                strokeWidth = 12f
            })
            val drawable = BitmapDrawable(RuntimeEnvironment.getApplication().resources, source)
            requireNotNull(CustomIconGlyphs.render(drawable, preferDominantColor = true))
        } finally {
            source.recycle()
        }
        try {
            assertEquals(IconArtwork.ICON_SIZE, glyphs.normal.width)
            assertEquals(0, Color.alpha(glyphs.normal.getPixel(216, 216)))
            assertTrue(glyphs.normal.getPixelsAlphaCount() > 1000)
        } finally {
            glyphs.recycle()
        }
    }

    @Test fun denseGeneratedGlyphsAreMarkedForAOneColorSourceFallback() {
        val dense = Bitmap.createBitmap(100, 100, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.WHITE) }
        val sparse = Bitmap.createBitmap(100, 100, Bitmap.Config.ARGB_8888)
        try {
            assertTrue(CustomIconGlyphs.needsFallback(dense))
            Canvas(sparse).drawCircle(50f, 50f, 20f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE })
            assertFalse(CustomIconGlyphs.needsFallback(sparse))
        } finally {
            dense.recycle()
            sparse.recycle()
        }
    }

    private fun Bitmap.getPixelsAlphaCount(): Int {
        val pixels = IntArray(width * height)
        getPixels(pixels, 0, width, 0, 0, width, height)
        return pixels.count { Color.alpha(it) > 16 }
    }
}
