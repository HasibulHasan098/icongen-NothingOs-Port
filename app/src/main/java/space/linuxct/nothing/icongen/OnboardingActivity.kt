package space.linuxct.nothing.icongen

import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.widget.LinearLayout
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity

/** User-driven setup: opening Settings is never treated as granting access. */
class OnboardingActivity : AppCompatActivity() {
    private lateinit var ui: LucentUi
    private val prefs by lazy { OnboardingState.preferences(this) }
    private var error: String? = null
    private var renderedStep: OnboardingState.Step? = null
    private val accessLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        IconPackSelectionJobService.scheduleAfterAccessChange(this)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null && intent.getBooleanExtra(EXTRA_RESTART, false)) {
            OnboardingState.restart(this)
            intent.removeExtra(EXTRA_RESTART)
        }
        ui = LucentUi(this)
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() = back()
        })
    }

    override fun onResume() {
        super.onResume()
        // Also covers PC grants, external revocation and a restored Settings task without a result.
        render()
    }

    private fun go(step: OnboardingState.Step) {
        error = null
        OnboardingState.moveTo(this, step)
        render()
    }

    private fun next() {
        val steps = OnboardingState.steps(OnboardingState.draft(this))
        val index = steps.indexOf(OnboardingState.step(this))
        go(steps[(index + 1).coerceAtMost(steps.lastIndex)])
    }

    private fun back() {
        val steps = OnboardingState.steps(OnboardingState.draft(this))
        val index = steps.indexOf(OnboardingState.step(this))
        if (index > 0) go(steps[index - 1]) else finish()
    }

    private fun render() {
        if (!::ui.isInitialized || isFinishing || isDestroyed) return
        val draft = OnboardingState.draft(this)
        val step = OnboardingState.step(this)
        val steps = OnboardingState.steps(draft)
        val offset = if (renderedStep == step) findViewById<View>(android.R.id.list)?.scrollY ?: 0 else 0
        renderedStep = step
        val root = ui.screen(this)
        ui.header(root, "Setup", back = ::back)
        val current = steps.indexOf(step) + 1
        ui.add(root, ui.progressBar().apply {
            max = steps.size
            progress = current
            contentDescription = "Step $current of ${steps.size}"
        }, 12)
        error?.let { ui.add(root, ui.text(it, 14f), 16) }
        when (step) {
            OnboardingState.Step.WELCOME -> welcome(root)
            OnboardingState.Step.FEATURES -> features(root, draft)
            OnboardingState.Step.INSTALL -> installation(root)
            OnboardingState.Step.NOTIFICATIONS -> notifications(root)
            OnboardingState.Step.BACKGROUND -> backgroundRefresh(root)
            OnboardingState.Step.SETTINGS -> settings(root)
            OnboardingState.Step.READY -> ready(root, draft)
        }
        if (offset > 0) root.post { (root.parent as? View)?.scrollTo(0, offset) }
    }

    private fun section(root: LinearLayout, title: String, description: String): LinearLayout {
        val card = ui.card()
        ui.add(card, ui.text(title, 26f, heading = true))
        ui.add(card, ui.text(description, 14f, muted = true), 12)
        ui.add(root, card, 22)
        return card
    }

    private fun welcome(root: LinearLayout) {
        val card = section(root, "Nothing IconGen", "Create translucent icons for Nothing Launcher.")
        ui.add(card, ui.text("Choose what runs automatically, then grant the access those features need. You’ll create your pack after setup."), 16)
        ui.add(root, ui.button("Start setup", primary = true, action = ::next), 20)
        ui.add(root, ui.text("You can leave at any time. Setup resumes where you stopped.", 12f, muted = true), 12)
    }

    private fun features(root: LinearLayout, draft: OnboardingState.Draft) {
        section(root, "Choose your features", "Changes take effect when you finish setup.")
        fun save(change: (OnboardingState.Draft) -> OnboardingState.Draft) {
            val previous = OnboardingState.draft(this)
            val updated = change(previous)
            OnboardingState.saveDraft(this, updated)
            if (previous.appUpdates != updated.appUpdates || previous.themeChanges != updated.themeChanges) {
                prefs.edit().remove("settings_deferred").remove("background_deferred").commit()
            }
            if (previous.notifications != updated.notifications) prefs.edit().remove("notifications_deferred").commit()
        }
        ui.group(root) { choices ->
            ui.toggle(choices, Feature.APPS, draft.appUpdates) {
                save { current -> current.copy(appUpdates = it) }
            }
            ui.toggle(choices, Feature.THEME, draft.themeChanges) {
                save { current -> current.copy(themeChanges = it) }
            }
            ui.toggle(choices, Feature.ALERTS, draft.notifications) {
                save { current -> current.copy(notifications = it) }
            }
            ui.toggle(choices, Feature.RELEASES, draft.appReleaseUpdates) {
                save { current -> current.copy(appReleaseUpdates = it) }
            }
        }
        ui.add(root, ui.text("Only theme detection keeps a silent notification running. App updates work independently.", 13f, muted = true), 10)
        ui.add(root, ui.text("Updates install only when you tap Update now. Pairing and installation use Wireless debugging and temporary notifications. You can turn debugging off afterward.", 13f, muted = true), 10)
        ui.add(root, ui.button("Continue", primary = true, action = ::next), 20)
    }

    private fun installation(root: LinearLayout) {
        val allowed = InstallAccess.canInstall(this)
        val card = section(root, "Icon pack installation", "IconGen creates a pack on this phone. Android needs your approval for the first install.")
        status(card, if (allowed) "Installation allowed" else "Installation not allowed")
        if (allowed) {
            ui.add(root, ui.button("Continue", primary = true, action = ::next), 20)
        } else {
            ui.add(card, ui.text("Turn on “Allow from this source” in Android Settings, then return here. If your administrator blocks it, choose Set up later.", muted = true), 12)
            ui.add(root, ui.button("Allow installation", primary = true) { openAccess(InstallAccess.settingsIntent(this)) }, 20)
            ui.add(root, ui.button("Set up later") {
                defer("Installation is still blocked", "Your pack cannot be installed or updated until you allow installation. Your selected features will stay selected.", "install_deferred")
            }, 8)
        }
    }

    private fun backgroundRefresh(root: LinearLayout) {
        val allowed = LauncherRefreshAccess.isGranted(this)
        val card = section(root, "Background icon refresh", SettingsAccessUi.BACKGROUND_EXPLANATION)
        status(card, if (allowed) "Background refresh access is allowed" else "Background refresh access is not allowed")
        if (allowed) {
            ui.add(root, ui.button("Continue", primary = true, action = ::next), 20)
        } else {
            ui.add(card, ui.text("Select IconGen in Android’s app list and allow Display over other apps, then return here. This applies rebuilt packs automatically; theme detection does not need it.", 13f, muted = true), 12)
            ui.add(root, ui.button("Allow background refresh", primary = true) {
                openAccess(LauncherRefreshAccess.settingsIntent(this))
            }, 20)
            ui.add(root, ui.button("Set up later") {
                defer("Background refresh is not ready", "Your pack can still be built and installed. To apply rebuilt icons automatically, allow background refresh later from Setup. Your selected features stay selected.", "background_deferred")
            }, 8)
        }
    }

    private fun notifications(root: LinearLayout) {
        // With targetSdk 22 Android, not a runtime permission launcher, owns any initial prompt.
        IconPackBuildService.ensureChannels(this)
        val available = NotificationAccessUi.available(this)
        val card = section(root, "Notifications", "Get build progress, approval requests, results and update alerts. Blocking notifications in Android won’t change your choice in IconGen.")
        status(card, if (available) "Notification access is ready" else "Notifications are blocked")
        if (available) {
            ui.add(root, ui.button("Continue", primary = true, action = ::next), 20)
        } else {
            ui.add(card, ui.text("Allow notifications in Android, including the progress and results channels. You may need to enable each channel separately.", muted = true), 12)
            ui.add(root, ui.button("Open notification settings", primary = true) { openAccess(NotificationAccessUi.settingsIntent(this)) }, 20)
            ui.add(root, ui.button("Continue without notifications") {
                defer("Notifications are unavailable", "Your notification choice stays enabled, but progress and results cannot appear until Android allows them. Wireless pairing, if you choose it, requires its own notification access.", "notifications_deferred")
            }, 8)
        }
    }

    private fun settings(root: LinearLayout) {
        val grants = WirelessGrantStatus.read(this)
        section(root, "Settings access", SettingsAccessUi.EXPLANATION)
        SettingsAccessUi.GrantRows(ui, root).update(grants)
        if (grants.complete) {
            ui.add(root, ui.button("Continue", primary = true, action = ::next), 20)
        } else {
            SettingsAccessUi.addChoices(ui, root, prefs.getBoolean("pc", false),
                onChoice = { prefs.edit().putBoolean("pc", it).commit() },
                openWireless = { accessLauncher.launch(Intent(this, WirelessDebuggingActivity::class.java)) })
            ui.add(root, ui.button("Check access") { render() }, 16)
            ui.add(root, ui.button("Continue without Settings access") {
                defer("Automatic refresh is not ready", "Your chosen automatic features stay enabled, but automatic application of rebuilt icons and theme refresh will not work until both grants are enabled. App updates can still rebuild and install a pack; you may need to select it manually. You can finish these grants later from Setup.", "settings_deferred")
            }, 8)
        }
    }

    private fun ready(root: LinearLayout, draft: OnboardingState.Draft) {
        val missing = missingAccess(draft)
        val card = section(root, if (missing.isEmpty()) "Ready for IconGen" else "Ready, with access deferred",
            "Finish setup to save your choices and open IconGen. This does not start a build.")
        ui.add(card, ui.text("App updates: ${if (draft.appUpdates) "on" else "off"}\nTheme changes: ${if (draft.themeChanges) "on" else "off"}\nNotifications: ${if (draft.notifications) "on" else "off"}\nUpdate checks: ${if (draft.appReleaseUpdates) "on" else "off"}", 14f).apply {
            setLineSpacing(ui.dp(6).toFloat(), 1f)
        }, 16)
        if (missing.isNotEmpty()) ui.add(card, ui.text(missing.joinToString("\n") { "• ${it.second}" }, 13f), 16)
        val pending = IconPackInstaller.pendingApk(this) != null
        val installed = try {
            packageManager.getPackageInfo(PackageChangeReceiver.PACK_PACKAGE, 0)
            true
        } catch (_: PackageManager.NameNotFoundException) { false }
        val firstAction = when {
            pending -> "Next: use Finish installation or Approve installation in IconGen to finish the existing pack. Then tap Choose in launcher."
            installed -> "Your pack is installed. Tap Choose in launcher if it isn’t selected, or Update icon pack to rebuild it."
            else -> "Next: tap Create icon pack in IconGen and approve Android’s installation. Then tap Choose in launcher and select IconGen Translucent Icons."
        }
        ui.add(card, ui.text(firstAction, 14f), 16)
        ui.add(root, ui.button("Finish setup", primary = true) { finishSetup() }, 20)
        ui.add(root, ui.button("Review choices") { go(OnboardingState.Step.FEATURES) }, 8)
    }

    private fun status(parent: LinearLayout, value: String) {
        ui.add(parent, ui.text(value, 15f).apply { accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE }, 16)
    }

    private fun defer(title: String, message: String, key: String) {
        ui.dialog(this, title) { content, dialog ->
            ui.add(content, ui.text(message, 14f))
            ui.add(content, ui.button("Continue without access", primary = true) {
                prefs.edit().putBoolean(key, true).commit()
                dialog.dismiss()
                next()
            }, 20)
            ui.add(content, ui.button("Go back") { dialog.dismiss() }, 8)
        }
    }

    private fun missingAccess(draft: OnboardingState.Draft): List<Pair<String, String>> = buildList {
        if (!InstallAccess.canInstall(this@OnboardingActivity)) add("install_deferred" to "Installation blocked: generated packs cannot be installed or updated yet.")
        if (draft.automaticRefresh && !LauncherRefreshAccess.isGranted(this@OnboardingActivity)) add("background_deferred" to "Background icon refresh is blocked: rebuilt packs cannot be applied automatically yet.")
        if (draft.notifications && !NotificationAccessUi.available(this@OnboardingActivity)) add("notifications_deferred" to "Optional progress and results are blocked by Android.")
        if (draft.automaticRefresh && !WirelessGrantStatus.read(this@OnboardingActivity).complete) add("settings_deferred" to "Automatic icon application and theme refresh are not ready: finish both Settings grants.")
    }

    private fun finishSetup() {
        val draft = OnboardingState.draft(this)
        // Access may have been revoked while a later page or the system Settings was open.
        val unacknowledged = missingAccess(draft).firstOrNull { !prefs.getBoolean(it.first, false) }
        if (unacknowledged != null) {
            go(when (unacknowledged.first) {
                "install_deferred" -> OnboardingState.Step.INSTALL
                "background_deferred" -> OnboardingState.Step.BACKGROUND
                "notifications_deferred" -> OnboardingState.Step.NOTIFICATIONS
                else -> OnboardingState.Step.SETTINGS
            })
            return
        }
        BuildCoordinator.setAutoUpdateEnabled(this, draft.appUpdates)
        ThemeRefreshController.saveEnabled(this, draft.themeChanges)
        NotificationPreferences.setEnabled(this, draft.notifications)
        AppUpdateChecker.setEnabled(this, draft.appReleaseUpdates)
        // Old operation recovery stays available, but its former first-run permission tour is done.
        getSharedPreferences("permission_setup", MODE_PRIVATE).edit()
            .putBoolean("notification_asked", true).putBoolean("source_asked", true)
            .putBoolean("flow_active", false).remove("awaiting").commit()
        OnboardingState.markComplete(this)
        PackageChangeMonitor.register(applicationContext)
        BackgroundMonitorService.sync(this, refresh = true)
        IconPackSelectionJobService.scheduleAfterAccessChange(this)
        startActivity(Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP)
            .putExtra(MainActivity.EXTRA_THEME_ACCESS, intent.getBooleanExtra(MainActivity.EXTRA_THEME_ACCESS, false)))
        finish()
    }

    private fun openAccess(intent: Intent) {
        error = null
        try {
            accessLauncher.launch(intent)
        } catch (_: ActivityNotFoundException) {
            try {
                accessLauncher.launch(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
            } catch (_: ActivityNotFoundException) {
                error = "Android could not open this access screen. Open Settings → Apps → IconGen manually, then return here."
                render()
            }
        }
    }

    companion object {
        const val EXTRA_RESTART = "restart_onboarding"
    }
}
