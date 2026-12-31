package space.linuxct.nothing.icongen

import android.app.Application
import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
class LunarisPackManifestTest {
    @Test fun generatedPackAdvertisesStandardIconPackActions() {
        val context = RuntimeEnvironment.getApplication()
        val output = File(context.cacheDir, "lunaris-pack-manifest")
        try {
            IconPackAssembler.prepareResources(
                context,
                output,
                emptyList(),
                ThemeColors.resolve(context, dark = false),
            )
            val manifest = File(output, "AndroidManifest.xml").readText()
            assertTrue(manifest.contains("package=\"com.lunaris.icongen.pack\""))
            assertTrue(manifest.contains("org.adw.launcher.THEMES"))
            assertTrue(manifest.contains("com.novalauncher.THEME"))
            assertTrue(manifest.contains("com.actionlauncher.ACTION_ICONPACK"))
            assertFalse(manifest.contains("com.nothing.feature.OS.V2_0"))
        } finally {
            output.deleteRecursively()
        }
    }
}
