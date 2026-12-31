package space.linuxct.nothing.icongen

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.view.View
import android.widget.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import java.io.File
import java.util.concurrent.CancellationException

class MainActivity : AppCompatActivity() {

    private lateinit var tvStatus: TextView
    private lateinit var ui: LucentUi
    private lateinit var btnGenerate: Button
    private lateinit var btnStopGeneration: Button
    private lateinit var progress: ProgressBar
    private lateinit var workControls: LinearLayout
    private lateinit var setupRow: LucentRow
    private lateinit var releaseChecks: LucentToggle
    private lateinit var inventoryStatus: TextView
    private lateinit var inventoryWirelessSetup: Button
    private var details = ""
    private var updateConsentDialog: android.app.Dialog? = null
    private var manualUpdateDialog: android.app.Dialog? = null
    private var manualUpdateInFlight = false
    private var selfUpdateDialog: android.app.Dialog? = null
    private var selfUpdateContent: LinearLayout? = null
    private var restoreSelfUpdateDialog = false
    private val selfUpdatePrefs by lazy { getSharedPreferences(AppSelfUpdater.PREFS, MODE_PRIVATE) }
    private val selfUpdateListener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
        runOnUiThread {
            if (activityResumed && !isFinishing && !isDestroyed) renderSelfUpdateStatus()
        }
    }
    private var builtApk: File? = null
    private var activityResumed = false
    private var resumingInstall = false
    private var refreshingIcons = false
    private var inventoryScanRunning = false
    private val setupPrefs by lazy { getSharedPreferences("permission_setup", MODE_PRIVATE) }

    companion object {
        private const val TAG = "MainActivity"
        private const val KEY_NOTIFICATION_ASKED = "notification_asked"
        const val EXTRA_THEME_ACCESS = "show_theme_access"
        const val EXTRA_CHECK_ICONGEN_UPDATES = "check_icongen_updates"
        private const val KEY_SOURCE_ASKED = "source_asked"
        private const val KEY_FLOW_ACTIVE = "flow_active"
        private const val KEY_AWAITING = "awaiting"
        private const val KEY_ACTION = "action"
        private const val KEY_APK = "built_apk"
        private const val AWAITING_NOTIFICATION = "notification"
        private const val AWAITING_SOURCE = "source"
        private const val ACTION_GENERATE = "generate"
        private const val ACTION_INSTALL = "install"
    }

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) {
        setupPrefs.edit().remove(KEY_AWAITING).apply()
        advancePermissionSetup()
    }

    private val installAccessLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) {
        setupPrefs.edit().remove(KEY_AWAITING).putBoolean(KEY_FLOW_ACTIVE, false).apply()
        refreshPermissionStatus()
        if (InstallAccess.canInstall(this)) {
            resumeRequestedOperation()
        }
    }

    private val removeOldPack = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        // Only a verified removal advances to normal permission/installation recovery in onResume.
        IconPackInstaller.restoreState(this)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!OnboardingState.isComplete(this)) {
            startActivity(Intent(this, OnboardingActivity::class.java)
                .putExtra(EXTRA_THEME_ACCESS, intent.getBooleanExtra(EXTRA_THEME_ACCESS, false)))
            finish()
            return
        }
        ui = LucentUi(this)
        createHome()
        restoreSelfUpdateDialog = savedInstanceState?.getBoolean("self_update_dialog", false) == true
        // With the legacy target Android owns the notification prompt. Only prepare
        // optional channels here when the user actually chose those notifications.
        if (NotificationPreferences.isEnabled(this)) IconPackBuildService.ensureChannels(this)

        builtApk = setupPrefs.getString(KEY_APK, null)?.let(::File)?.takeIf { it.exists() }
        // ActivityResultRegistry restores in-flight prompts when there is saved state.
        // A genuinely new Activity must not remain stuck waiting for a lost result.
        if (savedInstanceState == null) setupPrefs.edit().remove(KEY_AWAITING).apply()

        btnGenerate.setOnClickListener {
            when (BuildCoordinator.state.phase) {
                BuildCoordinator.Phase.WAITING_CONFIRMATION, BuildCoordinator.Phase.WAITING_PERMISSION ->
                    requestOperation(ACTION_INSTALL)
                else -> requestOperation(ACTION_GENERATE)
            }
        }
        btnStopGeneration.setOnClickListener {
            setupPrefs.edit().remove(KEY_ACTION).remove(KEY_AWAITING).putBoolean(KEY_FLOW_ACTIVE, false).apply()
            BuildCoordinator.stopAll(this)
            renderBuildState(BuildCoordinator.state)
        }
        IconPackInstaller.statusListener = { onUi { syncInstallState(); refreshPermissionStatus() } }
    }

    private fun addPreferences(root: LinearLayout) {
        ui.group(root, "Appearance") { appearance ->
            ui.row(appearance, "Customize icon appearance", Glyph.PACK, "Wallpaper color and per-icon opacity") {
                startActivity(Intent(this, IconAppearanceActivity::class.java))
            }
        }
        ui.group(root, "Automation") { automation ->
            val apps = getSharedPreferences(PackageChangeReceiver.PREFS, MODE_PRIVATE)
            ui.toggle(automation, Feature.APPS, apps.getBoolean(PackageChangeReceiver.KEY_ENABLED, true)) { checked ->
                apps.edit().putBoolean(PackageChangeReceiver.KEY_ENABLED, checked).apply()
                if (checked) requestOperation("auto_update") else {
                    if (setupPrefs.getString(KEY_ACTION, null) == "auto_update") setupPrefs.edit().remove(KEY_ACTION).apply()
                    BuildCoordinator.setAutoUpdateEnabled(this, false)
                }
                refreshPermissionStatus()
            }
            ui.toggle(automation, Feature.THEME, ThemeRefreshController.isEnabled(this)) { enabled ->
                ThemeRefreshController.setEnabled(this, enabled)
                refreshPermissionStatus()
            }
            ui.toggle(automation, Feature.ALERTS, NotificationPreferences.isEnabled(this)) { enabled ->
                NotificationPreferences.setEnabled(this, enabled)
                refreshPermissionStatus()
            }
            releaseChecks = ui.toggle(automation, Feature.RELEASES, AppUpdateChecker.isEnabled(this)) { enabled ->
                AppUpdateChecker.setEnabled(this, enabled)
            }
        }
        ui.group(root, top = 14) { access ->
            setupRow = ui.row(access, "Setup", Glyph.SETUP, "") { startActivity(Intent(this, SetupActivity::class.java)) }
        }
    }

    private fun postUpdateConsent() {
        window.decorView.post {
            if (!activityResumed || isFinishing || isDestroyed ||
                !OnboardingState.isComplete(this) || AppUpdateChecker.hasDecision(this) ||
                !window.decorView.hasWindowFocus() || ui.hasDialog ||
                setupPrefs.getBoolean(KEY_FLOW_ACTIVE, false) ||
                setupPrefs.contains(KEY_AWAITING) || intent.getBooleanExtra(EXTRA_THEME_ACCESS, false)
            ) return@post
            updateConsentDialog = ui.dialog(this, "Check for updates daily?") { content, dialog ->
                ui.add(content, ui.text("Allow IconGen to check GitHub for stable releases about once a day? You can also check from the menu."))
                ui.add(content, ui.text("Nothing downloads or installs until you choose Update now. Installation uses Wireless debugging.", 14f, muted = true), 12)
                ui.add(content, ui.button("Enable daily checks", primary = true) {
                    AppUpdateChecker.setEnabled(this, true)
                    dialog.dismiss()
                }, 20)
                ui.add(content, ui.button("Keep checks off") {
                    AppUpdateChecker.setEnabled(this, false)
                    dialog.dismiss()
                }, 8)
            }.apply {
                setOnDismissListener {
                    // Back and outside taps are a saved decline, never an opt-in.
                    if (!AppUpdateChecker.hasDecision(this@MainActivity)) {
                        AppUpdateChecker.setEnabled(this@MainActivity, false)
                    }
                    if (updateConsentDialog === this) updateConsentDialog = null
                    releaseChecks.isChecked = AppUpdateChecker.isEnabled(this@MainActivity)
                }
            }
        }
    }

    private fun createHome() {
        val root = ui.screen(this)
        ui.header(root, "IconGen", menu = ::showMoreOptions)
        ui.add(root, ui.text("Making your apps a bit more Lucent!", 13f, muted = true), 6)
        val main = ui.card()
        ui.add(main, ui.text(getString(R.string.icon_pack_name), 15f).apply {
            val artwork = requireNotNull(getDrawable(R.drawable.ic_icon_pack))
            artwork.setBounds(0, 0, ui.dp(28), ui.dp(28))
            setCompoundDrawablesRelative(artwork, null, null, null)
            compoundDrawablePadding = ui.dp(12)
            gravity = android.view.Gravity.CENTER_VERTICAL
        })
        btnGenerate = ui.button("Create icon pack", primary = true) {}
        ui.add(main, btnGenerate, 16)
        tvStatus = ui.text("", 18f).apply {
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        ui.add(main, tvStatus, 12)
        workControls = LinearLayout(this).apply {
            gravity = android.view.Gravity.CENTER_VERTICAL
            minimumHeight = ui.dp(48)
            visibility = View.GONE
        }
        progress = ui.progressBar()
        workControls.addView(progress, LinearLayout.LayoutParams(0, ui.dp(4), 1f))
        btnStopGeneration = ui.button("Cancel") {}
        workControls.addView(btnStopGeneration, LinearLayout.LayoutParams(-2, -2).apply { marginStart = ui.dp(12) })
        ui.add(main, workControls, 8)
        ui.add(root, main, 22)
        ui.group(root, "Find every launchable app") { inventory ->
            ui.row(
                inventory, "Scan with Shizuku", Glyph.SETUP,
                "Shizuku must be installed and running. No root is needed when started with Wireless debugging.",
            ) { scanWithShizuku() }
            ui.row(
                inventory, "Scan with Wireless ADB", Glyph.WIFI,
                "Uses IconGen’s pairing for a read-only scan. No Settings grants.",
            ) { scanWithWirelessAdb() }
        }
        inventoryStatus = ui.text(
            "These scans add apps Android hides from IconGen to Customize icon appearance and new icon packs.",
            13f, muted = true,
        ).apply { accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE }
        ui.add(root, inventoryStatus, 8)
        inventoryWirelessSetup = ui.button("Pair or reconnect for app scan") {
            openInventoryWirelessSetup()
        }.apply { visibility = View.GONE }
        ui.add(root, inventoryWirelessSetup, 8)
        addPreferences(root)
    }

    private fun scanWithShizuku() {
        if (!ShizukuInventoryAccess.isSupported()) {
            inventoryStatus.text = "Shizuku app-list scanning requires Android 7.0 or later."
            return
        }
        if (!ShizukuInventoryAccess.isRunning()) {
            val shizukuIntent = packageManager.getLaunchIntentForPackage("moe.shizuku.privileged.api")
            ui.dialog(this, "Start Shizuku") { content, dialog ->
                ui.add(content, ui.text(
                    if (shizukuIntent == null) {
                        "Install Shizuku, then start it using Android’s Wireless debugging. IconGen does not ask for root. Return here and scan again."
                    } else {
                        "Open Shizuku and start it using Android’s Wireless debugging. IconGen does not ask for root. Return here and scan again."
                    },
                ))
                ui.add(content, ui.button(if (shizukuIntent == null) "Shizuku setup" else "Open Shizuku") {
                    try {
                        if (shizukuIntent == null) {
                            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://shizuku.rikka.app/")))
                        } else {
                            startActivity(shizukuIntent)
                        }
                    } catch (_: ActivityNotFoundException) {
                        inventoryStatus.text = "Open shizuku.rikka.app in a browser to install and start Shizuku."
                    }
                    dialog.dismiss()
                }, 16)
                ui.add(content, ui.button("Done") { dialog.dismiss() }, 8)
            }
            return
        }
        if (ShizukuInventoryAccess.hasPermission()) {
            runInventoryScan("Shizuku", "IconGen is already authorized in Shizuku. Scanning all launchable apps…") {
                ShizukuLauncherQuery(this)
            }
            return
        }
        inventoryStatus.text = "Waiting for you to authorize IconGen in Shizuku."
        try {
            ShizukuInventoryAccess.requestPermission()
        } catch (error: RuntimeException) {
            inventoryStatus.text = "Could not request Shizuku access: ${error.message ?: "try starting Shizuku again."}"
        }
    }

    private fun scanWithWirelessAdb() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            inventoryStatus.text = "Wireless ADB app-list scanning requires Android 11 or later."
            return
        }
        if (!WirelessAdbAccess.hasIdentity(this)) {
            openInventoryWirelessSetup()
            return
        }
        try {
            AppSelfUpdater.requireWirelessDebuggingNotDisabled(this)
        } catch (_: IllegalStateException) {
            openInventoryWirelessSetup()
            return
        }
        runInventoryScan("Wireless ADB") { WirelessAdbLauncherQuery(this) }
    }

    private fun openInventoryWirelessSetup() {
        startActivity(Intent(this, WirelessDebuggingActivity::class.java)
            .putExtra(WirelessDebuggingActivity.EXTRA_FOR_INVENTORY, true))
    }

    private fun runInventoryScan(
        method: String,
        statusMessage: String = "Scanning all launchable apps with $method…",
        query: () -> PrivilegedLauncherQuery,
    ) {
        if (inventoryScanRunning) return
        inventoryScanRunning = true
        inventoryStatus.text = statusMessage
        inventoryWirelessSetup.visibility = View.GONE
        Thread({
            val result = try {
                Result.success(PrivilegedInventoryScanner.refresh(applicationContext, query()))
            } catch (error: Exception) {
                Log.e(TAG, "$method app inventory scan failed", error)
                Result.failure<Int>(error)
            }
            onUi {
                if (isFinishing || isDestroyed) return@onUi
                inventoryScanRunning = false
                inventoryStatus.text = result.fold(
                    onSuccess = { count ->
                        inventoryWirelessSetup.visibility = View.GONE
                        if (count == 0) {
                            "Scan complete. Android already shows every launchable app to IconGen."
                        } else {
                            "Scan complete: added $count hidden app${if (count == 1) "" else "s"}. " +
                                "They are now available in Customize icon appearance and the next icon pack."
                        }
                    },
                    onFailure = { error ->
                        inventoryWirelessSetup.visibility =
                            if (method == "Wireless ADB") View.VISIBLE else View.GONE
                        "Could not scan all apps: ${error.message ?: "an unexpected error occurred."}"
                    },
                )
            }
        }, "IconGen-app-inventory").start()
    }

    override fun onStart() {
        super.onStart()
        if (::ui.isInitialized && ShizukuInventoryAccess.isSupported()) {
            ShizukuInventoryAccess.listenForPermissionResult { granted ->
                onUi {
                    if (granted) runInventoryScan("Shizuku") { ShizukuLauncherQuery(this) }
                    else inventoryStatus.text = "Shizuku access was not allowed. Approve IconGen in Shizuku to scan all apps."
                }
            }
        }
    }

    private fun showMoreOptions() {
        ui.dialog(this, "More options") { content, dialog ->
            val actions = ui.column()
            ui.add(content, actions)
            fun option(title: String, icon: Glyph, detail: String? = null, navigate: Boolean = true, action: () -> Unit) {
                ui.menuItem(actions, title, icon, detail, navigate) {
                    dialog.dismiss()
                    action()
                }
            }
            val installed = ThemeRefreshController.isPackInstalled(this)
            val idle = !BuildCoordinator.state.isRunning && BuildCoordinator.state.phase != BuildCoordinator.Phase.QUEUED &&
                !IconPackInstaller.hasPendingOperation(this)
            if (installed && idle) {
                option("How to select the pack", Glyph.PACK, action = ::showLauncherSelectionHelp)
                option("Rebuild icon pack", Glyph.REFRESH, "Keep your launcher selection", navigate = false) {
                    requestOperation(ACTION_GENERATE)
                }
            }
            if (builtApk?.isFile == true && idle) {
                option("Reinstall icon pack", Glyph.INSTALL, "Use the last build", navigate = false) {
                    requestOperation(ACTION_INSTALL)
                }
            }
            option("Build details", Glyph.DETAILS, action = ::showBuildDetails)
            val update = if (AppSelfUpdater.isRunning(this)) "View installation progress" else "Check for a newer version"
            option("IconGen updates", Glyph.UPDATE, update, action = ::openIconGenUpdateStatus)
            ui.add(content, ui.button("Done") { dialog.dismiss() }, 12)
        }
    }

    private fun openIconGenUpdateStatus() {
        if (AppSelfUpdater.isRunning(this)) showSelfUpdateStatus() else checkForUpdates()
    }

    private fun checkForUpdates() {
        if (!activityResumed || isFinishing || isDestroyed) return
        if (manualUpdateInFlight) {
            Toast.makeText(this, "An update check is already running.", Toast.LENGTH_SHORT).show()
            return
        }
        if (manualUpdateDialog?.isShowing == true) return

        manualUpdateInFlight = true
        lateinit var resultContent: LinearLayout
        val dialog = ui.dialog(this, "IconGen updates") { content, _ ->
            resultContent = ui.column()
            ui.add(content, resultContent)
            ui.add(resultContent, ui.text("Checking GitHub for updates…", 15f).apply {
                accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
            })
            ui.add(resultContent, ui.progressBar().apply { isIndeterminate = true }, 12)
            ui.add(resultContent, ui.button("Done") { dismissManualUpdateDialog() }, 20)
        }
        manualUpdateDialog = dialog
        // Invalidate immediately on Back/outside taps, before the dialog's exit animation.
        dialog.setOnCancelListener {
            if (manualUpdateDialog === dialog) manualUpdateDialog = null
        }
        dialog.setOnDismissListener {
            if (manualUpdateDialog === dialog) manualUpdateDialog = null
        }
        AppUpdateChecker.checkNow(this) { result ->
            manualUpdateInFlight = false
            if (activityResumed && intent.getBooleanExtra(EXTRA_CHECK_ICONGEN_UPDATES, false)) {
                handleUpdateCheckIntent()
                return@checkNow
            }
            if (!activityResumed || isFinishing || isDestroyed ||
                manualUpdateDialog !== dialog || !dialog.isShowing
            ) return@checkNow

            resultContent.removeAllViews()
            when (result) {
                is AppUpdateChecker.CheckResult.Available -> {
                    val release = result.release
                    val installedVersion = packageManager.getPackageInfo(packageName, 0).versionName ?: "Unknown"
                    ui.add(resultContent, ui.label("Version ${release.version} available"))
                    ui.add(resultContent, ui.text("Installed: $installedVersion", 14f, muted = true), 4)
                    ui.add(resultContent, ui.text("IconGen will download and verify the official APK. Android will restart IconGen to install it."), 16)
                    val wireless = if (WirelessAdbAccess.hasIdentity(this)) {
                        "Keep Wireless debugging on until installation finishes. IconGen will check the saved pairing."
                    } else {
                        "Installation requires pairing this phone through Wireless debugging. Settings access alone isn’t enough."
                    }
                    ui.add(resultContent, ui.text("Use trusted Wi-Fi. $wireless", muted = true), 10)
                    ui.add(resultContent, ui.button("Update now", primary = true) {
                        val accepted = AppSelfUpdater.start(this, release)
                        dismissManualUpdateDialog()
                        showSelfUpdateStatus()
                        if (!accepted) {
                            Toast.makeText(this, "Update could not start. Check the status and Wireless debugging setup.", Toast.LENGTH_LONG).show()
                        }
                    }, 20)
                    ui.add(resultContent, ui.button("View release") {
                        try {
                            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(release.url)))
                            dismissManualUpdateDialog()
                        } catch (_: ActivityNotFoundException) {
                            Toast.makeText(this, "No app can open the release page.", Toast.LENGTH_LONG).show()
                        }
                    }, 8)
                }
                is AppUpdateChecker.CheckResult.Current -> {
                    ui.add(resultContent, ui.label("You’re up to date"))
                    ui.add(resultContent, ui.text("Installed: ${result.installedVersion}", muted = true), 6)
                }
                AppUpdateChecker.CheckResult.NoStableRelease -> {
                    ui.add(resultContent, ui.text("No stable release is available on GitHub.", 15f))
                }
                is AppUpdateChecker.CheckResult.Failed -> {
                    ui.add(resultContent, ui.label("Couldn’t check for updates"))
                    ui.add(resultContent, ui.text("${result.reason}\nTry again from More options.", muted = true), 8)
                }
            }
            ui.add(resultContent, ui.button("Done") { dismissManualUpdateDialog() },
                if (result is AppUpdateChecker.CheckResult.Available) 8 else 20)
        }
    }

    private fun dismissManualUpdateDialog() {
        val dialog = manualUpdateDialog
        manualUpdateDialog = null
        dialog?.dismiss()
    }

    private fun openUpdaterWirelessSetup() {
        startActivity(Intent(this, WirelessDebuggingActivity::class.java)
            .putExtra(WirelessDebuggingActivity.EXTRA_FOR_APP_UPDATE, true))
    }

    private fun showSelfUpdateStatus() {
        if (!activityResumed || isFinishing || isDestroyed) return
        if (selfUpdateDialog?.isShowing == true) {
            renderSelfUpdateStatus()
            return
        }
        selfUpdateDialog = ui.dialog(this, "IconGen update") { content, _ ->
            selfUpdateContent = ui.column()
            ui.add(content, selfUpdateContent!!)
        }.apply {
            setOnCancelListener {
                if (selfUpdateDialog === this) {
                    selfUpdateDialog = null
                    selfUpdateContent = null
                }
                restoreSelfUpdateDialog = false
            }
            setOnDismissListener {
                if (selfUpdateDialog === this) {
                    selfUpdateDialog = null
                    selfUpdateContent = null
                }
            }
        }
        renderSelfUpdateStatus()
    }

    private fun renderSelfUpdateStatus() {
        val content = selfUpdateContent ?: return
        if (selfUpdateDialog?.isShowing != true || !activityResumed) return
        val status = AppSelfUpdater.status(this)
        val running = AppSelfUpdater.isRunning(this)
        content.removeAllViews()
        val title = when (status.phase) {
            AppSelfUpdater.Phase.DISCOVERING -> "Connecting"
            AppSelfUpdater.Phase.DOWNLOADING -> "Downloading · ${status.downloadPercent}%"
            AppSelfUpdater.Phase.VERIFYING -> "Verifying download"
            AppSelfUpdater.Phase.INSTALLING -> "Installing"
            AppSelfUpdater.Phase.DONE -> "Update installed"
            AppSelfUpdater.Phase.FAILED -> "Update stopped"
            AppSelfUpdater.Phase.IDLE -> "Ready"
        }
        ui.add(content, ui.label(title).apply {
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        })
        status.version?.let { ui.add(content, ui.text("Version $it", muted = true), 4) }
        if (status.phase != AppSelfUpdater.Phase.DOWNLOADING) {
            ui.add(content, ui.text(status.message, 14f), 12)
        }
        if (running) {
            ui.add(content, ui.progressBar().apply {
                isIndeterminate = status.phase != AppSelfUpdater.Phase.DOWNLOADING
                progress = status.downloadPercent
            }, 16)
        }
        val preinstall = status.phase == AppSelfUpdater.Phase.DISCOVERING ||
            status.phase == AppSelfUpdater.Phase.DOWNLOADING || status.phase == AppSelfUpdater.Phase.VERIFYING
        if (status.phase == AppSelfUpdater.Phase.INSTALLING) {
            ui.add(content, ui.text("You can’t cancel now. If Android closes IconGen, reopen it to confirm the installed version.", muted = true), 12)
        } else if (!running) {
            val needsWirelessSetup = status.phase == AppSelfUpdater.Phase.FAILED && status.needsWirelessSetup
            val available = AppUpdateChecker.availableRelease(this)
            if (available != null) {
                ui.add(content, ui.button(if (status.phase == AppSelfUpdater.Phase.FAILED) "Retry update" else "Update now", primary = true) {
                    AppSelfUpdater.start(this, available)
                }, 16)
            }
            if (needsWirelessSetup) {
                ui.add(content, ui.button("Pair or reconnect") {
                    dismissSelfUpdateDialog()
                    openUpdaterWirelessSetup()
                }, 16)
            }
        }
        if (running && preinstall) {
            ui.add(content, ui.button("Cancel update") { AppSelfUpdater.cancel(this) }, 16)
        }
        ui.add(content, ui.button(if (running) "Close · continue in background" else "Done") {
            dismissSelfUpdateDialog()
        }, 8)
    }

    private fun dismissSelfUpdateDialog() {
        val dialog = selfUpdateDialog
        selfUpdateDialog = null
        selfUpdateContent = null
        restoreSelfUpdateDialog = false
        dialog?.dismiss()
    }

    private fun handleUpdateCheckIntent() {
        if (!activityResumed || !intent.getBooleanExtra(EXTRA_CHECK_ICONGEN_UPDATES, false) ||
            manualUpdateInFlight
        ) return
        intent.removeExtra(EXTRA_CHECK_ICONGEN_UPDATES)
        updateConsentDialog?.dismiss()
        dismissSelfUpdateDialog()
        dismissManualUpdateDialog()
        openIconGenUpdateStatus()
    }

    private fun refreshIcons() {
        if (refreshingIcons) return
        if (!ThemeRefreshController.canWriteSettings(this)) {
            showSettingsAccessInstructions()
            return
        }
        refreshingIcons = true
        renderBuildState(BuildCoordinator.state)
        val app = applicationContext
        Thread {
            val success = try {
                IconPackSelector.shared.apply(app, manual = true)
            } finally {
                IconPackSelectionJobService.schedule(app)
            }
            onUi {
                refreshingIcons = false
                if (activityResumed) {
                    renderBuildState(BuildCoordinator.state)
                    val message = when {
                        success -> "Icons refreshed"
                        !IconPackSelector.isSelected(this) -> "Select IconGen in Lunaris Launcher settings first"
                        else -> "Couldn’t refresh icons. Check Settings access in Setup."
                    }
                    Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
                }
            }
        }.start()
    }

    private fun showBuildDetails() {
        ui.dialog(this, "Build details") { content, dialog ->
            val state = BuildCoordinator.state
            val description = buildString {
                append(state.message.ifBlank { "No build is running." })
                state.detail?.takeIf { it.isNotBlank() }?.let { append("\n\n").append(it) }
                details.takeIf { it.isNotBlank() }?.let { append("\n\n").append(it) }
            }
            ui.add(content, ui.text(description, 14f).apply { setTextIsSelectable(true) })
            val report = IconRefreshDiagnostics.report(this)
            ui.add(content, ui.label("Refresh diagnostics"), 20)
            ui.add(content, ui.text(report, 14f, muted = true).apply {
                setTextIsSelectable(true)
                setLineSpacing(ui.dp(5).toFloat(), 1f)
            }, 10)
            ui.add(content, ui.button("Copy diagnostics", primary = true) {
                getSystemService(ClipboardManager::class.java).setPrimaryClip(
                    ClipData.newPlainText("IconGen icon refresh", report)
                )
            }, 20)
            ui.add(content, ui.button("Done") { dialog.dismiss() }, 8)
        }
    }

    private fun requestOperation(action: String) {
        setupPrefs.edit()
            .putString(KEY_ACTION, action)
            .putBoolean(KEY_FLOW_ACTIVE, true)
            .apply()
        advancePermissionSetup()
    }

    private fun advancePermissionSetup() {
        refreshPermissionStatus()
        if (!activityResumed || setupPrefs.contains(KEY_AWAITING)) return
        if (!setupPrefs.getBoolean(KEY_FLOW_ACTIVE, false)) {
            if (InstallAccess.canInstall(this)) resumeRequestedOperation()
            return
        }
        if (!setupPrefs.getBoolean(KEY_NOTIFICATION_ASKED, false)) {
            setupPrefs.edit().putBoolean(KEY_NOTIFICATION_ASKED, true).apply()
            // Ask for notification access only as part of the user's chosen setup flow.
            if (Build.VERSION.SDK_INT >= 33 && applicationInfo.targetSdkVersion >= 33 &&
                ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) !=
                PackageManager.PERMISSION_GRANTED
            ) {
                setupPrefs.edit().putString(KEY_AWAITING, AWAITING_NOTIFICATION).apply()
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                return
            }
        }
        if (!InstallAccess.canInstall(this)) {
            // Only an initial setup or a deliberate operation opens this screen.
            openInstallAccessSettings()
            return
        }
        setupPrefs.edit()
            .putBoolean(KEY_SOURCE_ASKED, true)
            .putBoolean(KEY_FLOW_ACTIVE, false)
            .apply()
        resumeRequestedOperation()
    }

    private fun openInstallAccessSettings() {
        if (setupPrefs.contains(KEY_AWAITING)) return
        if (InstallAccess.canInstall(this)) {
            setupPrefs.edit().putBoolean(KEY_FLOW_ACTIVE, false).apply()
            resumeRequestedOperation()
            refreshPermissionStatus()
            return
        }
        setupPrefs.edit()
            .putBoolean(KEY_SOURCE_ASKED, true)
            .putString(KEY_AWAITING, AWAITING_SOURCE)
            .apply()
        try {
            installAccessLauncher.launch(InstallAccess.settingsIntent(this))
        } catch (e: android.content.ActivityNotFoundException) {
            setupPrefs.edit().remove(KEY_AWAITING).putBoolean(KEY_FLOW_ACTIVE, false).apply()
            tvStatus.text = "Cannot open install access settings: ${e.message}"
        }
    }

    private fun refreshPermissionStatus() {
        setupRow.setDetail(SetupAccess(this).summary)
    }

    private fun showSettingsAccessInstructions() {
        startActivity(Intent(this, SettingsAccessActivity::class.java))
    }

    private fun resumeRequestedOperation() {
        if (!activityResumed || !InstallAccess.canInstall(this)) return
        val action = setupPrefs.getString(KEY_ACTION, null)
        // Consume the durable intent before starting work so another onResume cannot replay it.
        setupPrefs.edit().remove(KEY_ACTION).apply()
        when (action) {
            "auto_update" -> BuildCoordinator.setAutoUpdateEnabled(this, true)
        }
        if (BuildCoordinator.state.phase == BuildCoordinator.Phase.STOPPED &&
            action != ACTION_GENERATE && action != ACTION_INSTALL
        ) return
        if (IconPackInstaller.needsReplacement(this)) {
            if (action == ACTION_INSTALL) showPackReplacement()
            return
        }
        if (action == ACTION_INSTALL &&
            BuildCoordinator.state.phase == BuildCoordinator.Phase.WAITING_CONFIRMATION
        ) {
            IconPackInstaller.resumePendingInstall(this)
            return
        }
        if (IconPackInstaller.pendingApk(this) != null) {
            if (resumingInstall) return
            val cancellation = BuildCoordinator.cancellation(this)
            resumingInstall = true
            Thread {
                try {
                    IconPackInstaller.resumePendingInstall(
                        applicationContext,
                        cancellation = cancellation,
                    )
                } catch (_: CancellationException) {
                    onUi { renderBuildState(BuildCoordinator.state) }
                } catch (t: Throwable) {
                    Log.e(TAG, "Resuming install failed", t)
                    onUi {
                        if (BuildCoordinator.state.phase == BuildCoordinator.Phase.STOPPED) {
                            renderBuildState(BuildCoordinator.state)
                        } else {
                            tvStatus.text = "Install failed: ${t.message}"
                        }
                    }
                } finally {
                    onUi {
                        resumingInstall = false
                        syncInstallState()
                    }
                }
            }.start()
            return
        }
        when (action) {
            ACTION_GENERATE -> BuildCoordinator.start(this, trigger = "ui")
            ACTION_INSTALL -> installIconPack()
        }
    }

    private val buildListener: (BuildCoordinator.State) -> Unit = {
        // A queued UI callback must not repaint a phase that Stop has superseded.
        runOnUiThread { renderBuildState(BuildCoordinator.state) }
    }

    private fun renderBuildState(state: BuildCoordinator.State) {
        details = state.error.orEmpty()
        state.apkPath?.let {
            builtApk = File(it).takeIf { apk -> apk.exists() }
            setupPrefs.edit().putString(KEY_APK, it).apply()
        }
        val pending = state.phase == BuildCoordinator.Phase.WAITING_CONFIRMATION || state.phase == BuildCoordinator.Phase.WAITING_PERMISSION
        val working = state.isRunning || state.phase == BuildCoordinator.Phase.QUEUED
        val installed = ThemeRefreshController.isPackInstalled(this)
        val replace = pending && IconPackInstaller.needsReplacement(this)
        btnGenerate.text = when {
            replace -> "Replace old icon pack"
            state.phase == BuildCoordinator.Phase.WAITING_CONFIRMATION -> "Approve installation"
            state.phase == BuildCoordinator.Phase.WAITING_PERMISSION -> "Finish installation"
            installed || builtApk?.exists() == true -> "Update icon pack"
            else -> "Create icon pack"
        }
        btnGenerate.isEnabled = !working && !refreshingIcons
        workControls.visibility = if (working || pending) View.VISIBLE else View.GONE
        progress.visibility = if (working) View.VISIBLE else View.INVISIBLE
        btnStopGeneration.visibility = if (working || pending) View.VISIBLE else View.INVISIBLE
        progress.isIndeterminate = state.phase == BuildCoordinator.Phase.QUEUED || state.percent <= 0
        progress.progress = state.percent.coerceIn(0, 100)
        tvStatus.text = when {
            replace -> state.message
            state.phase == BuildCoordinator.Phase.FAILED -> "Couldn’t update the pack. See Build details."
            state.phase == BuildCoordinator.Phase.WAITING_PERMISSION -> "Allow installation to finish your pack"
            state.phase == BuildCoordinator.Phase.WAITING_CONFIRMATION -> "Your pack is ready for approval"
            refreshingIcons && !working -> "Refreshing icons…"
            state.phase == BuildCoordinator.Phase.IDLE -> if (installed) {
                "Installed. Select it in your launcher’s icon-pack settings."
            } else "Not installed"
            state.phase == BuildCoordinator.Phase.STOPPED -> state.message.ifBlank { "Generation stopped" }
            else -> state.message.ifBlank { if (working) "Updating your icon pack…" else "Your icon pack is ready" }
        }
        if (pending) refreshPermissionStatus()
    }

    private fun showPackReplacement() {
        ui.dialog(this, "Replace old icon pack?") { content, dialog ->
            ui.add(content, ui.text("The old pack has a different signing key, so Android can’t update it in place."))
            ui.add(content, ui.text("Android will ask you to uninstall only IconGen Translucent Icons. IconGen and your settings stay on this phone. After removal, approve the new pack and select it in Lunaris Launcher.", 14f), 12)
            ui.add(content, ui.button("Uninstall old pack", primary = true) {
                dialog.dismiss()
                Thread {
                    val intent = IconPackInstaller.replacementIntent(applicationContext)
                    onUi {
                        if (!activityResumed || !IconPackInstaller.needsReplacement(this)) return@onUi
                        if (intent == null) {
                            IconPackInstaller.restoreState(this)
                            tvStatus.text = "The pack changed. Cancel and generate it again."
                        } else try {
                            removeOldPack.launch(intent)
                        } catch (_: ActivityNotFoundException) {
                            tvStatus.text = "Uninstall IconGen Translucent Icons from Settings → Apps, then return here."
                        }
                    }
                }.start()
            }, 20)
            ui.add(content, ui.button("Keep old pack") {
                dialog.dismiss()
                if (IconPackInstaller.needsReplacement(this)) BuildCoordinator.stopAll(this)
            }, 8)
        }
    }

    private fun installIconPack() {
        val apk = builtApk
        if (apk == null || !apk.exists()) {
            tvStatus.text = "Create an icon pack before reinstalling"
            details = "No generated APK is available."
            return
        }
        btnGenerate.isEnabled = false
        tvStatus.text = "Installing..."
        val cancellation = BuildCoordinator.cancellation(this)
        Thread {
            try {
                IconPackInstaller.install(this, apk, cancellation = cancellation)
                onUi { syncInstallState() }
            } catch (_: CancellationException) {
                onUi { syncInstallState() }
            } catch (t: Throwable) {
                Log.e(TAG, "Install failed", t)
                onUi {
                    if (BuildCoordinator.state.phase == BuildCoordinator.Phase.STOPPED) {
                        renderBuildState(BuildCoordinator.state)
                    } else {
                        tvStatus.text = "Installation failed. See Build details."
                        details = t.stackTraceToString()
                        btnGenerate.isEnabled = true
                    }
                }
            }
        }.start()
    }

    private fun syncInstallState() {
        val state = BuildCoordinator.state
        if (state.phase != BuildCoordinator.Phase.STOPPED) {
            IconPackInstaller.pendingApk(this)?.let { builtApk = it }
        }
        renderBuildState(state)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (::ui.isInitialized && activityResumed) {
            handleUpdateCheckIntent()
            handleAccessIntent()
        }
    }

    override fun onResume() {
        super.onResume()
        if (!::ui.isInitialized) return
        activityResumed = true
        selfUpdatePrefs.registerOnSharedPreferenceChangeListener(selfUpdateListener)
        IconPackInstaller.restoreState(this)
        // Re-attach: the build may have started while this Activity did not exist.
        BuildCoordinator.addListener(buildListener)
        syncInstallState()
        advancePermissionSetup()
        BackgroundMonitorService.sync(this)
        AppUpdateChecker.sync(this)
        AppSelfUpdater.recover(this)
        if (intent.getBooleanExtra(EXTRA_CHECK_ICONGEN_UPDATES, false)) {
            handleUpdateCheckIntent()
        } else if (restoreSelfUpdateDialog || AppSelfUpdater.isRunning(this)) {
            restoreSelfUpdateDialog = false
            showSelfUpdateStatus()
        }
        handleAccessIntent()
        postUpdateConsent()
    }

    private fun handleAccessIntent() {
        if (!intent.getBooleanExtra(EXTRA_THEME_ACCESS, false)) return
        intent.removeExtra(EXTRA_THEME_ACCESS)
        showSettingsAccessInstructions()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean("self_update_dialog", selfUpdateDialog?.isShowing == true || restoreSelfUpdateDialog)
        super.onSaveInstanceState(outState)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && ::ui.isInitialized) postUpdateConsent()
    }

    override fun onPause() {
        activityResumed = false
        selfUpdatePrefs.unregisterOnSharedPreferenceChangeListener(selfUpdateListener)
        val restoreStatus = selfUpdateDialog?.isShowing == true
        dismissSelfUpdateDialog()
        restoreSelfUpdateDialog = restoreStatus
        dismissManualUpdateDialog()
        BuildCoordinator.removeListener(buildListener)
        super.onPause()
    }

    override fun onDestroy() {
        ShizukuInventoryAccess.stopListening()
        dismissManualUpdateDialog()
        dismissSelfUpdateDialog()
        IconPackInstaller.statusListener = null
        super.onDestroy()
    }

    private fun onUi(block: () -> Unit) = runOnUiThread(block)


    private fun showLauncherSelectionHelp() {
        ui.dialog(this, "Select the icon pack") { content, dialog ->
            ui.add(content, ui.text(
                "Open your launcher’s icon or theme settings and select IconGen Translucent Icons. " +
                    "The launcher controls selection and must support standard third-party icon packs.",
                14f,
            ))
            ui.add(content, ui.button("Done") { dialog.dismiss() }, 20)
        }
    }
}