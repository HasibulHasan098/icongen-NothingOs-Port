package space.linuxct.nothing.icongen

import android.Manifest
import android.app.AppOpsManager
import android.app.Application
import android.app.NotificationManager
import android.content.ClipboardManager
import android.content.Context
import android.provider.Settings
import android.view.View
import android.widget.Button
import android.widget.TextView
import androidx.core.view.allViews
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSettings

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
class SetupMenuTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private fun View.row(title: String) = allViews.single {
        it.contentDescription?.toString()?.substringBefore(',') == title && it.isShown
    }
    private fun View.labels() = allViews.filterIsInstance<TextView>().filter { it.isShown }.map { it.text.toString() }.toList()

    @Before fun setUp() {
        app.getSharedPreferences(PackageChangeReceiver.PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean(PackageChangeReceiver.KEY_ENABLED, false).commit()
        ThemeRefreshController.saveEnabled(app, false)
        NotificationPreferences.setEnabled(app, false)
        shadowOf(app).denyPermissions(Manifest.permission.WRITE_SECURE_SETTINGS)
        shadowOf(app.getSystemService(NotificationManager::class.java)).setNotificationsEnabled(false)
        ShadowSettings.setCanDrawOverlays(false)
        shadowOf(app.getSystemService(AppOpsManager::class.java)).setMode("android:request_install_packages",
            app.applicationInfo.uid, app.packageName, AppOpsManager.MODE_ALLOWED)
    }

    @Test fun disabledFeaturesDoNotDemandGrantsAndReturningFromAndroidRechecksTheActualGrant() {
        val setup = Robolectric.buildActivity(SetupActivity::class.java).setup()
        try {
            val screen = setup.get().window.decorView
            assertFalse(screen.labels().contains("Needs attention"))
            assertTrue(screen.labels().contains("Optional access"))
            screen.row("Icon pack installation").performClick()
            assertEquals(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, shadowOf(setup.get()).nextStartedActivity.action)
            setup.pause()
            shadowOf(app.getSystemService(AppOpsManager::class.java)).setMode("android:request_install_packages",
                app.applicationInfo.uid, app.packageName, AppOpsManager.MODE_IGNORED)
            setup.resume()
            assertTrue(screen.labels().contains("Needs attention"))
            assertTrue(screen.labels().contains("Allow installs from IconGen"))
            assertEquals(1, screen.labels().count { it == "Icon pack installation" })
            assertFalse(screen.labels().contains("Allowed"))
        } finally { setup.pause().stop().destroy() }
    }

    @Test fun blockedNotificationsLeadToAndroidNotAPairingAttemptOrAnUnrequestedSettingsGrant() {
        val setup = Robolectric.buildActivity(SetupActivity::class.java).setup()
        val intent = try {
            setup.get().window.decorView.row("Wireless debugging").performClick()
            shadowOf(setup.get()).nextStartedActivity
        } finally { setup.pause().stop().destroy() }
        assertTrue(intent.getBooleanExtra(WirelessDebuggingActivity.EXTRA_FOR_APP_UPDATE, false))
        val wireless = Robolectric.buildActivity(WirelessDebuggingActivity::class.java, intent).setup()
        try {
            val screen = wireless.get().window.decorView
            screen.allViews.filterIsInstance<Button>().single { it.text == "Enable pairing notifications" }.performClick()
            assertEquals(Settings.ACTION_APP_NOTIFICATION_SETTINGS, shadowOf(wireless.get()).nextStartedActivity.action)
            assertFalse(WirelessSetupService.isRunning(app))
        } finally { wireless.pause().stop().destroy() }
    }

    @Test fun returningFromRotationKeepsUsbSelectedWithoutGrantingOrStartingWirelessSetup() {
        val access = Robolectric.buildActivity(SettingsAccessActivity::class.java).setup()
        try {
            access.get().window.decorView.row("USB · from a PC").performClick()
            access.recreate()
            val screen = access.get().window.decorView
            assertTrue(screen.row("USB · from a PC").createAccessibilityNodeInfo().isChecked)
            assertFalse(screen.row("Wireless · on this phone").createAccessibilityNodeInfo().isChecked)
            screen.allViews.filterIsInstance<Button>().single { it.text == "Copy commands" }.performClick()
            val copied = app.getSystemService(ClipboardManager::class.java).primaryClip!!.getItemAt(0).text.toString()
            assertTrue(copied.contains("pm grant ${app.packageName} android.permission.WRITE_SECURE_SETTINGS"))
            assertTrue(copied.contains("appops set ${app.packageName} WRITE_SETTINGS allow"))
            assertFalse(WirelessGrantStatus.read(app).complete)
            assertNull(shadowOf(access.get()).nextStartedActivity)
        } finally { access.pause().stop().destroy() }
    }
}
