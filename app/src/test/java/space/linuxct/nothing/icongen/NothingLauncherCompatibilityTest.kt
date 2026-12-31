package space.linuxct.nothing.icongen

import android.app.Application
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, sdk = [35])
class NothingLauncherCompatibilityTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()

    @Test fun rendererDoesNotRequireNothingLauncher() {
        NothingIconRenderer(context).use { renderer ->
            val glyphs = renderer.glyph(ColorDrawable(Color.BLACK))
            try {
                assertEquals(255, Color.alpha(glyphs.normal.getPixel(216, 216)))
                assertEquals(0, Color.alpha(glyphs.normal.getPixel(0, 0)))
            } finally { glyphs.recycle() }
        }
    }
}
