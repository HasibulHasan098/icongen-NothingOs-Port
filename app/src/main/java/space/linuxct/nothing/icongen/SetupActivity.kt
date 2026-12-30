package space.linuxct.nothing.icongen

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.LinearLayout
import androidx.appcompat.app.AppCompatActivity

/** Pairing is for user-initiated IconGen installs, never a prerequisite for icon refresh. */
internal class SetupAccess(context: Context) {
    enum class Access(val title: String, val icon: Glyph, val instruction: String) {
        INSTALL("Icon pack installation", Glyph.INSTALL, "Allow installs from IconGen"),
        SETTINGS("Settings access", Glyph.KEY, "Grant access to apply updated icons"),
        BACKGROUND("Background icon refresh", Glyph.BACKGROUND, "Allow “Display over other apps”"),
        NOTIFICATIONS("Notifications", Glyph.BELL, "Allow progress and result alerts"),
    }

    private val automatic = ThemeRefreshController.isEnabled(context) ||
        context.getSharedPreferences(PackageChangeReceiver.PREFS, Context.MODE_PRIVATE)
            .getBoolean(PackageChangeReceiver.KEY_ENABLED, true)
    val needed = mutableListOf<Access>()
    val allowed = mutableListOf<Access>()
    val optional = mutableListOf<Access>()

    init {
        fun add(access: Access, granted: Boolean, used: Boolean = true) {
            when {
                granted -> allowed
                used -> needed
                else -> optional
            }.add(access)
        }
        add(Access.INSTALL, InstallAccess.canInstall(context))
        add(Access.SETTINGS, WirelessGrantStatus.read(context).complete, automatic)
        add(Access.BACKGROUND, LauncherRefreshAccess.isGranted(context), automatic)
        add(Access.NOTIFICATIONS, NotificationAccessUi.available(context), NotificationPreferences.isEnabled(context))
    }

    val summary: String get() = when (needed.size) {
        0 -> "All required access is ready"
        1 -> needed.single().instruction
        else -> "${needed.size} access settings to review"
    }
}

class SetupActivity : AppCompatActivity() {
    private lateinit var ui: LucentUi
    private lateinit var permissions: LinearLayout
    private lateinit var wireless: LucentRow
    private var previous: SetupAccess? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ui = LucentUi(this)
        val root = ui.screen(this)
        ui.header(root, "Setup", back = ::finish)
        permissions = ui.column()
        ui.add(root, permissions)
        ui.group(root, "IconGen updates") { updates ->
            wireless = ui.row(updates, "Wireless debugging", Glyph.WIFI, "") {
                startActivity(Intent(this, WirelessDebuggingActivity::class.java)
                    .putExtra(WirelessDebuggingActivity.EXTRA_FOR_APP_UPDATE, true))
            }
        }
        ui.group(root) { actions ->
            ui.row(actions, "Run setup again", Glyph.RESTART) {
                startActivity(Intent(this, OnboardingActivity::class.java).putExtra(OnboardingActivity.EXTRA_RESTART, true))
            }
        }
    }

    override fun onResume() {
        super.onResume()
        wireless.setDetail(when {
            WirelessSetupService.isRunning(this) -> "Setup in progress"
            WirelessAdbAccess.hasIdentity(this) -> "Saved key · Pairing not verified"
            else -> "Pair this phone for in-app updates"
        })
        val access = SetupAccess(this)
        val old = previous
        if (old?.needed == access.needed && old.allowed == access.allowed) return
        previous = access
        if (old != null) IconPackSelectionJobService.scheduleAfterAccessChange(this)
        val focus = permissions.findFocus()?.tag
        permissions.removeAllViews()
        fun group(title: String, entries: List<SetupAccess.Access>, needsAction: Boolean = false) {
            if (entries.isEmpty()) return
            ui.group(permissions, title) { section ->
                for (entry in entries) {
                    ui.row(section, entry.title, entry.icon, entry.instruction.takeIf { needsAction }) {
                        when (entry) {
                            SetupAccess.Access.INSTALL -> openSettings(InstallAccess.settingsIntent(this))
                            SetupAccess.Access.SETTINGS -> startActivity(Intent(this, SettingsAccessActivity::class.java))
                            SetupAccess.Access.BACKGROUND -> backgroundAccess()
                            SetupAccess.Access.NOTIFICATIONS -> openSettings(NotificationAccessUi.settingsIntent(this))
                        }
                    }.tag = entry
                }
            }
        }
        group("Needs attention", access.needed, needsAction = true)
        group("Allowed", access.allowed)
        group("Optional access", access.optional)
        if (focus != null) permissions.findViewWithTag<View>(focus)?.requestFocus()
    }

    private fun backgroundAccess() {
        ui.dialog(this, "Background icon refresh") { content, dialog ->
            ui.add(content, ui.text(SettingsAccessUi.BACKGROUND_EXPLANATION))
            if (!LauncherRefreshAccess.isGranted(this)) {
                ui.add(content, ui.text("Select IconGen and allow Display over other apps.", 14f, muted = true), 12)
            }
            ui.add(content, ui.button("Open access settings", primary = true) {
                dialog.dismiss()
                openSettings(LauncherRefreshAccess.settingsIntent(this))
            }, 20)
            ui.add(content, ui.button("Done") { dialog.dismiss() }, 8)
        }
    }

    private fun openSettings(intent: Intent) {
        try {
            startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            ui.dialog(this, "Couldn’t open settings") { content, dialog ->
                ui.add(content, ui.text("Open Android Settings → Apps → IconGen to manage access, then return here."))
                ui.add(content, ui.button("Done") { dialog.dismiss() }, 20)
            }
        }
    }
}
