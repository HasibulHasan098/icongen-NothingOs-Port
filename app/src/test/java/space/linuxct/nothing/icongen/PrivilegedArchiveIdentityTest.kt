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
class PrivilegedArchiveIdentityTest {
    @Test fun archiveIdentityRemainsValidOnlyWhileItsApkFilesAreUnchanged() {
        val file = File.createTempFile("icongen-source-", ".apk", RuntimeEnvironment.getApplication().cacheDir)
        try {
            file.writeBytes(byteArrayOf(1, 2, 3))
            val identity = ArchivedLauncherIcons.sourceIdentity(7, listOf(file))
            assertTrue(ArchivedLauncherIcons.isArchiveIdentity(identity))
            assertTrue(ArchivedLauncherIcons.sourceFilesAreCurrent(identity))
            file.writeBytes(byteArrayOf(4, 5, 6, 7))
            assertFalse(ArchivedLauncherIcons.sourceFilesAreCurrent(identity))
        } finally {
            file.delete()
        }
    }
}
