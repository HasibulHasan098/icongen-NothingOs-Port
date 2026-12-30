package space.linuxct.nothing.icongen

import android.app.AppOpsManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity

/** One set of instructions and commands for setup and intentional permission recovery. */
internal object SettingsAccessUi {
    const val EXPLANATION = "IconGen needs both permissions to apply icons and switch themes. Only grant this access if you trust IconGen."
    const val BACKGROUND_EXPLANATION = "Android calls this “Display over other apps”. IconGen uses it to refresh the launcher after a pack update. It never draws over other apps."

    class GrantRows(ui: LucentUi, parent: LinearLayout) {
        private val secure = ui.statusRow(Glyph.KEY)
        private val system = ui.statusRow(Glyph.SETUP)
        val group = ui.group(parent) {
            ui.add(it, secure)
            ui.add(it, system)
        }

        fun update(grants: WirelessGrantStatus) {
            fun status(allowed: Boolean) = if (allowed) "Allowed" else "Not allowed"
            secure.text = "Secure Settings: ${status(grants.secureSettings)}"
            system.text = "System Settings: ${status(grants.writeSettings && grants.writeSettingsMode == AppOpsManager.MODE_ALLOWED)}"
        }
    }

    fun addChoices(
        ui: LucentUi,
        parent: LinearLayout,
        pcInitially: Boolean = false,
        onChoice: (Boolean) -> Unit = {},
        openWireless: () -> Unit,
    ) {
        val context = ui.context
        val commands = "adb shell pm grant ${context.packageName} android.permission.WRITE_SECURE_SETTINGS\n" +
            "adb shell appops set ${context.packageName} WRITE_SETTINGS allow"
        val instructions = ui.column(16)
        val proceed = ui.button("Wireless setup", primary = true) {}
        var pc = pcInitially
        lateinit var wirelessRadio: LucentToggle
        lateinit var pcRadio: LucentToggle
        fun renderChoice() {
            wirelessRadio.isChecked = !pc
            pcRadio.isChecked = pc
            instructions.removeAllViews()
            if (pc) {
                ui.add(instructions, ui.text("Enable USB debugging, connect to a trusted PC and authorize it. Run both commands on the PC, then check access here.", 14f, muted = true))
                ui.add(instructions, ui.text(commands, 13f).apply {
                    typeface = android.graphics.Typeface.MONOSPACE
                    setTextIsSelectable(true)
                    setHorizontallyScrolling(false)
                }, 12)
            } else {
                ui.add(instructions, ui.text("Connect to trusted Wi-Fi. You’ll enter a pairing code through a temporary notification, even if other alerts are off.", 14f, muted = true))
            }
            proceed.text = if (pc) "Copy commands" else "Wireless setup"
        }
        ui.group(parent, "Grant access with") { choices ->
            wirelessRadio = ui.radio(choices, "Wireless · on this phone", !pc) { pc = false; onChoice(false); renderChoice() }
            pcRadio = ui.radio(choices, "USB · from a PC", pc) { pc = true; onChoice(true); renderChoice() }
            ui.add(choices, instructions)
        }
        proceed.setOnClickListener {
            if (pc) {
                context.getSystemService(ClipboardManager::class.java).setPrimaryClip(
                    ClipData.newPlainText("IconGen Settings access", commands),
                )
                proceed.text = "Commands copied"
                proceed.announceForAccessibility("Commands copied. Run both commands on your computer; copying does not grant access.")
            } else openWireless()
        }
        renderChoice()
        ui.add(parent, proceed, 20)
    }
}

/** Opened from Setup, manual refresh or an access reminder. A PC grant needs no activity result. */
class SettingsAccessActivity : AppCompatActivity() {
    private lateinit var ui: LucentUi
    private lateinit var grants: SettingsAccessUi.GrantRows
    private lateinit var methods: LinearLayout
    private lateinit var check: TextView
    private var pc = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        pc = savedInstanceState?.getBoolean("pc") == true
        ui = LucentUi(this)
        val root = ui.screen(this)
        ui.header(root, "Settings access", back = ::finish)
        ui.add(root, ui.text(SettingsAccessUi.EXPLANATION, 15f, muted = true), 16)
        grants = SettingsAccessUi.GrantRows(ui, root)
        methods = ui.column()
        ui.add(root, methods)
        SettingsAccessUi.addChoices(ui, methods, pc, { pc = it }) {
            startActivity(Intent(this, WirelessDebuggingActivity::class.java))
        }
        check = ui.button("Check access") {
            if (methods.visibility == View.GONE) finish() else refresh()
        }
        ui.add(root, check, 16)
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun refresh() {
        val status = WirelessGrantStatus.read(this)
        grants.update(status)
        methods.visibility = if (status.complete) View.GONE else View.VISIBLE
        check.text = if (status.complete) "Done" else "Check access"
        if (status.complete) IconPackSelectionJobService.scheduleAfterAccessChange(this)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean("pc", pc)
        super.onSaveInstanceState(outState)
    }
}

/** Both optional notification channels must be available for progress and results. */
internal object NotificationAccessUi {
    fun blockedChannel(context: Context): String? {
        val manager = context.getSystemService(android.app.NotificationManager::class.java)
        return listOf("iconpack_updates_silent", "iconpack_results_silent").firstOrNull {
            manager.getNotificationChannel(it)?.importance == android.app.NotificationManager.IMPORTANCE_NONE
        }
    }

    fun available(context: Context): Boolean =
        context.getSystemService(android.app.NotificationManager::class.java).areNotificationsEnabled() &&
            blockedChannel(context) == null

    fun settingsIntent(context: Context): android.content.Intent {
        val manager = context.getSystemService(android.app.NotificationManager::class.java)
        val blocked = blockedChannel(context)
        return if (manager.areNotificationsEnabled() && blocked != null) {
            android.content.Intent(android.provider.Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, context.packageName)
                .putExtra(android.provider.Settings.EXTRA_CHANNEL_ID, blocked)
        } else {
            android.content.Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, context.packageName)
        }
    }
}
