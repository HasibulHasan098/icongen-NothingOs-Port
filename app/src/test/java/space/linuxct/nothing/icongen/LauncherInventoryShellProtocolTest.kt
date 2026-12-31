package space.linuxct.nothing.icongen

import android.app.Application
import android.content.ComponentName
import java.io.File
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
class LauncherInventoryShellProtocolTest {
    @Test fun parsesOnlyUniqueLauncherComponents() {
        assertEquals(
            listOf(
                ComponentName("example.app", "example.app.MainActivity"),
                ComponentName("example.game", "example.game.Launcher"),
            ),
            LauncherInventoryShellProtocol.parseComponents(
                "example.app/example.app.MainActivity\nexample.app/example.app.MainActivity\nexample.game/example.game.Launcher\n",
            ),
        )
    }

    @Test fun parsesBaseAndSplitApkPathsByPackage() {
        assertEquals(
            mapOf(
                "example.app" to listOf(File("/data/app/example/base.apk"), File("/data/app/example/split_config.apk")),
                "example.game" to listOf(File("/data/app/game/base.apk")),
            ),
            LauncherInventoryShellProtocol.parsePackagePaths(
                "PACKAGE=example.app\npackage:/data/app/example/base.apk\npackage:/data/app/example/split_config.apk\n" +
                    "PACKAGE=example.game\npackage:/data/app/game/base.apk\n",
            ),
        )
    }

    @Test fun batchesValidatedPackageNamesAndRejectsMalformedShellOutput() {
        val packages = (1..9).map { "example.app$it" }
        val commands = LauncherInventoryShellProtocol.packagePathCommands(0, packages)
        assertEquals(2, commands.size)
        assertTrue(commands[0].contains("pm path --user 0 'example.app8'"))
        val wirelessCommand = WirelessAdbClient.shellCommand(commands[0])
        assertTrue(wirelessCommand.contains("pm path --user 0 'example.app8'; result="))
        assertTrue(!wirelessCommand.contains(";;"))
        assertThrows(IllegalArgumentException::class.java) {
            LauncherInventoryShellProtocol.packagePathCommands(0, listOf("example.app;id"))
        }
        assertThrows(IllegalArgumentException::class.java) {
            LauncherInventoryShellProtocol.componentCommand(-1)
        }
        assertThrows(IOException::class.java) {
            LauncherInventoryShellProtocol.parsePackagePaths("unexpected output")
        }
    }
}
