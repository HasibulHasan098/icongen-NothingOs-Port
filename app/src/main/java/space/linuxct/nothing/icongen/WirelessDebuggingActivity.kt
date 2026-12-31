package space.linuxct.nothing.icongen

import android.Manifest
import android.app.NotificationManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity

/** Setup continues in its temporary service while Android's pairing dialog stays in front. */
class WirelessDebuggingActivity : AppCompatActivity() {
    private lateinit var ui: LucentUi
    private lateinit var primary: Button
    private lateinit var developerRow: View
    private lateinit var pairAgainRow: View
    private lateinit var guidance: LinearLayout
    private lateinit var progress: ProgressBar
    private lateinit var taskTitle: TextView
    private lateinit var returnButton: Button
    private lateinit var status: TextView
    private lateinit var permissions: SettingsAccessUi.GrantRows
    private lateinit var result: TextView
    private var attempted = false
    private lateinit var setupPrefs: SharedPreferences
    private var resumed = false
    private val forAppUpdate: Boolean
        get() = intent.getBooleanExtra(EXTRA_FOR_APP_UPDATE, false)
    private val forInventory: Boolean
        get() = intent.getBooleanExtra(EXTRA_FOR_INVENTORY, false)
    private val setupListener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
        runOnUiThread { if (resumed) refreshStatus() }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN)
        ui = LucentUi(this)
        setupPrefs = getSharedPreferences(WirelessSetupService.PREFS, Context.MODE_PRIVATE)
        val root = ui.screen(this)
        attempted = savedInstanceState?.getBoolean("attempted") == true
        ui.header(root, if (forInventory) "Full app scan" else "Wireless setup", back = ::finish, help = ::showHelp)
        val card = ui.card()
        taskTitle = ui.label("")
        ui.add(card, taskTitle)
        status = ui.text("", 14f, muted = true).apply {
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        ui.add(card, status, 8)
        progress = ui.progressBar().apply { isIndeterminate = true }
        ui.add(card, progress, 12)
        primary = ui.button("Start pairing", primary = true) {
            when {
                WirelessSetupService.isRunning(this) -> WirelessSetupService.stop(this)
                !forAppUpdate && !forInventory && WirelessGrantStatus.read(this).complete -> finish()
                forAppUpdate && attempted && WirelessSetupService.updatePairingCompleted(this) -> finish()
                forInventory && attempted && WirelessSetupService.inventoryPairingCompleted(this) -> finish()
                (forAppUpdate || forInventory) && WirelessAdbAccess.hasIdentity(this) && !attempted -> openDeveloperSettings()
                !notificationsAvailable() -> recoverNotifications()
                else -> startPairing()
            }
        }
        ui.add(card, primary, 16)
        ui.add(root, card, 20)
        if (!forAppUpdate && !forInventory) permissions = SettingsAccessUi.GrantRows(ui, root)
        result = ui.text("", 14f).apply { accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE }
        ui.add(root, result, 16)
        pairAgainRow = ui.group(root, top = 8) { actions ->
            ui.row(
                actions, when {
                    forInventory -> "Pair again for app scan"
                    forAppUpdate -> "Pair again"
                    else -> "Pair for IconGen updates"
                },
                Glyph.RESTART, if (forAppUpdate) "If Android forgot IconGen" else null,
            ) {
                if (forAppUpdate || forInventory) {
                    if (notificationsAvailable()) startPairing() else recoverNotifications()
                } else {
                    startActivity(Intent(this, WirelessDebuggingActivity::class.java).putExtra(EXTRA_FOR_APP_UPDATE, true))
                }
            }
        }
        guidance = ui.column()
        ui.group(guidance, "How to pair") { steps ->
            ui.add(steps, step("1", "Open Wireless debugging", "Start pairing, then enable Wireless debugging in Developer options on trusted Wi-Fi."))
            ui.add(steps, step("2", "Show the pairing code", "Tap “Pair device with pairing code”. Leave the dialog open."))
            ui.add(steps, step("3", "Reply from the notification", "Pull down the shade and enter the six digits in IconGen’s notification. Don’t switch apps."))
        }
        ui.add(root, guidance)
        developerRow = ui.group(root, top = 8) { actions ->
            ui.row(actions, "Open Developer options", Glyph.SETUP) { openDeveloperSettings() }
        }
        returnButton = ui.button("Return to IconGen") { finish() }
        ui.add(root, returnButton, 12)
    }

    private fun startPairing() {
        attempted = true
        if (WirelessSetupService.start(
                this, pairOnly = forAppUpdate || forInventory, inventoryOnly = forInventory,
            )
        ) openDeveloperSettings() else refreshStatus()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean("attempted", attempted)
        super.onSaveInstanceState(outState)
    }

    private fun step(number: String, title: String, description: String): View {
        val row = ui.column(16)
        val heading = LinearLayout(this).apply {
            gravity = android.view.Gravity.TOP
            isBaselineAligned = false
        }
        val numberView = ui.text(number, 22f, heading = true).apply {
            gravity = android.view.Gravity.TOP or android.view.Gravity.CENTER_HORIZONTAL
        }
        val titleView = ui.text(title, 15f)
        // Different typefaces have different space above their visible glyphs, even without font padding.
        val bounds = android.graphics.Rect()
        val metrics = android.graphics.Paint.FontMetricsInt()
        numberView.paint.getFontMetricsInt(metrics)
        numberView.paint.getTextBounds(number, 0, number.length, bounds)
        val numberTop = bounds.top - metrics.ascent
        titleView.paint.getFontMetricsInt(metrics)
        titleView.paint.getTextBounds(title, 0, title.length, bounds)
        val titleTop = bounds.top - metrics.ascent
        val top = maxOf(numberTop, titleTop)
        numberView.setPadding(0, top - numberTop, 0, 0)
        titleView.setPadding(0, top - titleTop, 0, 0)
        heading.addView(numberView, LinearLayout.LayoutParams(ui.dp(28), -2))
        heading.addView(titleView, LinearLayout.LayoutParams(0, -2, 1f).apply {
            marginStart = ui.dp(12)
        })
        ui.add(row, heading)
        ui.add(row, ui.text(description, 13f, muted = true).apply {
            setPaddingRelative(ui.dp(40), 0, 0, 0)
        }, 5)
        return row
    }

    private fun showHelp() {
        ui.dialog(this, "Before pairing") { content, dialog ->
            ui.add(content, ui.text(if (forInventory) {
                "Pair on trusted Wi-Fi to let IconGen read the launcher app list. This scan does not grant Settings access or change app permissions."
            } else if (forAppUpdate) {
                "Pair only if you trust IconGen. Pairing for updates doesn’t change your Settings permissions."
            } else {
                "Pair only if you trust IconGen. This grants access to secure and system Settings and saves a key for updates."
            }))
            ui.add(content, ui.label("Can’t find Developer options?"), 20)
            ui.add(content, ui.text("Open Settings → About phone and tap Build number seven times.", muted = true), 6)
            ui.add(content, ui.label("Pairing notifications"), 20)
            ui.add(content, ui.text("Reply while the pairing dialog is open. The temporary notification is required even if alerts are off. It disappears when setup ends or after three minutes.", muted = true), 6)
            ui.add(content, ui.label("After pairing"), 20)
            ui.add(content, ui.text(if (forInventory) {
                "Turn Wireless debugging off when you’re done. If Android forgets IconGen’s pairing, pair again before the next scan."
            } else {
                "Turn Wireless debugging off between updates. A saved key doesn’t prove Android still trusts it. IconGen checks the connection when you choose Update now."
            }, muted = true), 6)
            ui.add(content, ui.button("Done") { dialog.dismiss() }, 20)
        }
    }

    override fun onResume() {
        super.onResume()
        resumed = true
        setupPrefs.registerOnSharedPreferenceChangeListener(setupListener)
        refreshStatus()
    }

    override fun onPause() {
        resumed = false
        setupPrefs.unregisterOnSharedPreferenceChangeListener(setupListener)
        super.onPause()
    }

    private fun refreshStatus() {
        val running = WirelessSetupService.isRunning(this)
        val grants = WirelessGrantStatus.read(this)
        if (running) attempted = true
        val ready = grants.complete && !forAppUpdate && !forInventory && !running
        val saved = WirelessAdbAccess.hasIdentity(this)
        val reconnect = (forAppUpdate || forInventory) && saved && !attempted && !running
        val paired = when {
            forInventory -> attempted && !running && WirelessSetupService.inventoryPairingCompleted(this)
            forAppUpdate -> attempted && !running && WirelessSetupService.updatePairingCompleted(this)
            else -> false
        }
        val available = notificationsAvailable()
        taskTitle.text = when {
            running -> "Pairing in progress"
            paired -> "Pairing complete"
            ready -> "Settings access is ready"
            reconnect && forInventory -> "Reconnect for app scan"
            reconnect -> "Reconnect for updates"
            forAppUpdate -> "Pair for IconGen updates"
            forInventory -> "Pair for a full app scan"
            else -> "Grant Settings access"
        }
        status.text = when {
            running -> WirelessSetupService.status(this)
            paired && forInventory -> "Return to IconGen and tap Scan with Wireless ADB. Settings permissions were not changed."
            paired -> "Keep Wireless debugging on and retry the update. Your Settings permissions haven’t changed."
            ready -> "You can turn Wireless debugging off. Turn it back on for in-app updates."
            reconnect && forInventory -> "A pairing key is saved. Turn on Wireless debugging on trusted Wi-Fi, then return to IconGen and scan."
            reconnect -> "A key is saved. Turn on Wireless debugging on trusted Wi-Fi, then retry the update. IconGen will check the connection."
            !available -> "Allow the temporary notification so you can reply with the pairing code."
            forAppUpdate -> "Pair on trusted Wi-Fi. Your Settings permissions won’t change."
            forInventory -> "Pair on trusted Wi-Fi for a read-only app-list scan. No Settings grants are requested."
            else -> "Pair on trusted Wi-Fi to apply icons automatically and enable in-app updates."
        }
        primary.text = when {
            running -> "Stop setup"
            paired -> "Return to IconGen"
            ready -> "Done"
            reconnect -> "Open Developer options"
            !available -> "Enable pairing notifications"
            saved -> "Pair again"
            else -> "Start pairing"
        }
        if (!forAppUpdate && !forInventory) {
            permissions.group.visibility = if (running) View.GONE else View.VISIBLE
            if (!running) permissions.update(grants)
        }
        progress.visibility = if (running) View.VISIBLE else View.GONE
        developerRow.visibility = if (!ready && !reconnect && !paired) View.VISIBLE else View.GONE
        pairAgainRow.visibility = if (ready || reconnect) View.VISIBLE else View.GONE
        guidance.visibility = if (ready || running || paired) View.GONE else View.VISIBLE
        returnButton.visibility = if ((forAppUpdate || forInventory) && !paired) View.VISIBLE else View.GONE
        result.visibility = if (attempted && !running && !ready && !paired) View.VISIBLE else View.GONE
        if (result.visibility == View.VISIBLE) result.text = WirelessSetupService.status(this)
    }

    private fun notificationsAvailable(): Boolean {
        val manager = getSystemService(NotificationManager::class.java)
        return manager.areNotificationsEnabled() &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED &&
            manager.getNotificationChannel(SETUP_CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE
    }

    private fun recoverNotifications() {
        val manager = getSystemService(NotificationManager::class.java)
        val intent = if (manager.areNotificationsEnabled() &&
            manager.getNotificationChannel(SETUP_CHANNEL)?.importance == NotificationManager.IMPORTANCE_NONE
        ) {
            Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
                .putExtra(Settings.EXTRA_CHANNEL_ID, SETUP_CHANNEL)
        } else {
            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
        }
        try {
            startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
        }
    }

    private fun openDeveloperSettings() {
        try {
            startActivity(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: ActivityNotFoundException) {
            status.text = "Open Settings → Developer options → Wireless debugging. The pairing notification remains active."
        }
    }

    companion object {
        const val EXTRA_FOR_APP_UPDATE = "wireless_for_app_update"
        const val EXTRA_FOR_INVENTORY = "wireless_for_inventory"
        private const val SETUP_CHANNEL = "wireless_setup_v1"
    }
}
