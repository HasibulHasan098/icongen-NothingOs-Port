package space.linuxct.nothing.icongen

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.net.Uri
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.Drawable
import android.content.pm.PackageManager
import android.content.res.Resources
import android.content.res.ColorStateList
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.Executors

/** Global icon colors and per-activity plate opacity controls. */
class IconAppearanceActivity : AppCompatActivity() {
    private val worker = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private lateinit var ui: LucentUi
    private lateinit var appList: LinearLayout
    private lateinit var listStatus: TextView
    private lateinit var coverageStatus: TextView
    private lateinit var coverageDetails: TextView
    private var apps: List<AppScanner.AppIcon> = emptyList()
    private var search = ""
    private var pendingPictureComponent: String? = null
    private var installedPackResources: Resources? = null
    private var checkedInstalledPackResources = false
    private val picturePicker = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        val component = pendingPictureComponent
        pendingPictureComponent = null
        if (uri != null && component != null) saveCustomPicture(uri, component)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ui = LucentUi(this)
        val root = ui.screen(this)
        ui.header(root, "Icon appearance", back = ::finish)
        ui.add(root, ui.text(
            "Choose an icon style and plate opacity. Changes apply when you rebuild the pack.",
            14f, muted = true,
        ), 8)

        val coverageCard = ui.card()
        val coverageRow = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        val coverageCopy = ui.column()
        ui.add(coverageCopy, ui.text("Pack coverage", 15f))
        coverageStatus = ui.text("Not checked", 12f, muted = true)
        ui.add(coverageCopy, coverageStatus, 4)
        coverageRow.addView(coverageCopy, LinearLayout.LayoutParams(0, -2, 1f))
        coverageRow.addView(ui.button("Check", action = ::checkMissingIcons).apply {
            minWidth = 0
            minimumWidth = 0
            setPadding(ui.dp(16), ui.dp(8), ui.dp(16), ui.dp(8))
        }, LinearLayout.LayoutParams(ui.dp(104), -2))
        coverageCard.addView(coverageRow)
        coverageDetails = ui.text("", 12f, muted = true).apply { visibility = View.GONE }
        ui.add(coverageCard, coverageDetails, 8)
        ui.add(root, coverageCard, 12)

        ui.group(root, "Plate color") { choices ->
            val nothing = ui.radio(
                choices, "Nothing translucent", !IconAppearancePreferences.usesMaterialYou(this),
            ) {
                IconAppearancePreferences.setUsesMaterialYou(this, false)
                updateColorSelection()
            }
            val material = ui.radio(
                choices, "Material You wallpaper color", IconAppearancePreferences.usesMaterialYou(this),
            ) {
                IconAppearancePreferences.setUsesMaterialYou(this, true)
                updateColorSelection()
            }
            colorChoices = nothing to material
        }

        val defaultCard = ui.card()
        val opacityLabel = ui.text("", 15f)
        ui.add(defaultCard, opacityLabel)
        val defaultSlider = opacitySlider(IconAppearancePreferences.defaultOpacity(this), opacityLabel)
        ui.add(defaultCard, defaultSlider, 10)
        ui.add(defaultCard, ui.text(
            "Used unless an app has its own opacity. 100% is solid.",
            13f, muted = true,
        ), 10)
        ui.add(root, defaultCard, 18)
        defaultSlider.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar, progress: Int, fromUser: Boolean) {
                opacityLabel.text = "Default plate opacity: $progress%"
                seekBar.contentDescription = "Default plate opacity, $progress percent"
            }

            override fun onStartTrackingTouch(seekBar: SeekBar) = Unit

            override fun onStopTrackingTouch(seekBar: SeekBar) {
                IconAppearancePreferences.setDefaultOpacity(this@IconAppearanceActivity, seekBar.progress)
            }
        })

        ui.add(root, ui.text("Customize app icons", 14f, muted = true).apply {
            androidx.core.view.ViewCompat.setAccessibilityHeading(this, true)
        }, 22)
        val searchBox = EditText(this).apply {
            hint = "Search apps"
            isSingleLine = true
            textSize = 16f
            setPadding(ui.dp(16), ui.dp(14), ui.dp(16), ui.dp(14))
            contentDescription = "Search apps to customize"
            background = GradientDrawable().apply {
                setColor(ui.alpha(ui.surface, .82f))
                cornerRadius = ui.dp(20).toFloat()
            }
        }
        ui.add(root, searchBox)
        listStatus = ui.text("Loading installed apps…", 14f, muted = true)
        ui.add(root, listStatus, 12)
        appList = ui.card()
        ui.add(root, appList)
        searchBox.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                search = s?.toString()?.trim().orEmpty()
                renderApps()
            }
            override fun afterTextChanged(s: Editable?) = Unit
        })
        loadApps()
        root.isFocusableInTouchMode = true
        root.requestFocus()
    }

    private var colorChoices: Pair<LucentToggle, LucentToggle>? = null

    private fun updateColorSelection() {
        colorChoices?.let { (nothing, material) ->
            val useMaterial = IconAppearancePreferences.usesMaterialYou(this)
            nothing.isChecked = !useMaterial
            material.isChecked = useMaterial
        }
    }

    private fun opacitySlider(value: Int, label: TextView) = SeekBar(this).apply {
        max = 100
        progress = value
        contentDescription = "Plate opacity, $value percent"
        label.text = "Default plate opacity: $value%"
    }

    private fun loadApps() {
        worker.execute {
            try {
                val found = AppScanner.scanInstalledApps(this)
                    .filter { it.sourcePackage != packageName && it.componentName != IconPackAssembler.PACKAGE_NAME }
                    .sortedWith(compareBy<AppScanner.AppIcon> { it.label.lowercase() }.thenBy { it.componentName })
                main.post {
                    if (isFinishing || isDestroyed) return@post
                    apps = found
                    renderApps()
                }
            } catch (error: Exception) {
                android.util.Log.e("IconAppearance", "Could not load installed launcher apps", error)
                main.post {
                    if (isFinishing || isDestroyed) return@post
                    listStatus.text = "Could not load apps: ${error.message ?: error.javaClass.simpleName}"
                }
            }
        }
    }

    private fun renderApps() {
        if (!::appList.isInitialized) return
        appList.removeAllViews()
        val matches = apps.filter { app ->
            search.isBlank() || app.label.contains(search, ignoreCase = true) ||
                app.sourcePackage.contains(search, ignoreCase = true) ||
                app.componentName.contains(search, ignoreCase = true)
        }
        listStatus.text = if (apps.isEmpty()) {
            "No launchable apps were found."
        } else if (matches.isEmpty()) {
            "No apps match “$search”."
        } else {
            "${matches.size} apps · Tap an icon to preview and edit it"
        }
        for ((index, app) in matches.withIndex()) {
            val override = IconAppearancePreferences.opacityOverride(this, app.componentName)
            val opacity = override ?: IconAppearancePreferences.defaultOpacity(this)
            val generated = installedPackDrawable(app.componentName)
            val picture = when {
                IconAppearancePreferences.hasCustomIcon(this, app.componentName) -> "Custom picture"
                IconAppearancePreferences.monochromeSource(this, app.componentName, app.sourcePackage) -> "One color"
                else -> "Automatic"
            }
            val row = LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                isClickable = true
                isFocusable = true
                setPadding(ui.dp(12), ui.dp(12), ui.dp(12), ui.dp(12))
                contentDescription = "${app.label}, ${app.sourcePackage}, $picture, $opacity percent plate opacity"
                setOnClickListener { customizeIcon(app) }
            }
            val icon = ImageView(this).apply {
                setImageDrawable(generated ?: app.icon)
                scaleType = ImageView.ScaleType.FIT_CENTER
                contentDescription = if (generated == null) "Original app icon, not found in current pack"
                    else "Current generated icon"
            }
            row.addView(icon, LinearLayout.LayoutParams(ui.dp(48), ui.dp(48)))
            val details = ui.column().apply {
                setPadding(ui.dp(12), 0, ui.dp(8), 0)
                addView(ui.text(app.label, 15f))
                addView(ui.text(
                    if (generated == null) "Not in current pack"
                    else "$picture · $opacity% plate",
                    12f, muted = true,
                ))
            }
            row.addView(details, LinearLayout.LayoutParams(0, -2, 1f))
            row.addView(ui.text("›", 24f, muted = true))
            appList.addView(row, LinearLayout.LayoutParams(-1, -2))
            if (index < matches.lastIndex) {
                appList.addView(View(this).apply {
                    setBackgroundColor(ui.alpha(ui.ink, .1f))
                }, LinearLayout.LayoutParams(-1, ui.dp(1)))
            }
        }

    }

    private fun installedPackDrawable(componentName: String): Drawable? {
        if (!checkedInstalledPackResources) {
            checkedInstalledPackResources = true
            installedPackResources = try {
                packageManager.getResourcesForApplication(IconPackAssembler.PACKAGE_NAME)
            } catch (_: PackageManager.NameNotFoundException) {
                null
            }
        }
        val resources = installedPackResources ?: return null
        val drawableId = resources.getIdentifier(
            IconPackAssembler.packDrawableName(componentName), "drawable", IconPackAssembler.PACKAGE_NAME,
        )
        return if (drawableId == 0) null else resources.getDrawable(drawableId, theme)
    }

    private fun customizeIcon(app: AppScanner.AppIcon) {
        val default = IconAppearancePreferences.defaultOpacity(this)
        val existing = IconAppearancePreferences.opacityOverride(this, app.componentName)
        val hasCustomPicture = IconAppearancePreferences.hasCustomIcon(this, app.componentName)
        var useCustomPicture = hasCustomPicture
        var monochrome = IconAppearancePreferences.monochromeSource(
            this, app.componentName, app.sourcePackage,
        )
        var useDefaultOpacity = existing == null
        var previewRequest = 0
        var previewImage: ImageView? = null
        var previewStatus: TextView? = null
        var opacityValue: TextView? = null
        var iconOpacitySlider: SeekBar? = null
        var foregroundChoices: LinearLayout? = null

        fun refreshControls() {
            foregroundChoices?.let { choices ->
                if (useCustomPicture) setInlineChoice(choices, 1)
                choices.isEnabled = !useCustomPicture
                for (index in 0 until choices.childCount) {
                    choices.getChildAt(index).isEnabled = !useCustomPicture
                }
            }
            iconOpacitySlider?.visibility = if (useDefaultOpacity) View.GONE else View.VISIBLE
            opacityValue?.text = if (useDefaultOpacity) {
                "Using global default · $default%"
            } else {
                "Custom plate opacity · ${iconOpacitySlider?.progress ?: existing ?: default}%"
            }
            previewStatus?.text = when {
                useCustomPicture -> "Custom picture · one-color foreground"
                monochrome -> "App picture · one-color foreground"
                else -> "App picture · automatic conversion"
            }
        }

        fun updatePreview(dialog: android.app.Dialog) {
            val image = previewImage ?: return
            val request = ++previewRequest
            val opacity = if (useDefaultOpacity) default else iconOpacitySlider?.progress ?: default
            val custom = useCustomPicture
            val oneColor = monochrome
            previewStatus?.text = "Rendering preview…"
            worker.execute {
                val bitmap = try {
                    renderPreview(app, custom, oneColor, opacity)
                } catch (error: Exception) {
                    android.util.Log.e("IconAppearance", "Could not render icon preview for ${app.componentName}", error)
                    null
                }
                main.post {
                    if (request != previewRequest || !dialog.isShowing || isFinishing || isDestroyed) {
                        bitmap?.recycle()
                        return@post
                    }
                    if (bitmap == null) {
                        image.visibility = View.GONE
                        previewStatus?.text = "Preview unavailable"
                    } else {
                        image.setImageBitmap(bitmap)
                        image.visibility = View.VISIBLE
                        refreshControls()
                    }
                }
            }
        }

        val dialog = ui.dialog(this, "Customize icon") { content, activeDialog ->
            val previewRow = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
            val preview = ImageView(this).apply {
                scaleType = ImageView.ScaleType.FIT_CENTER
                contentDescription = "Generated icon preview"
            }
            previewImage = preview
            previewRow.addView(preview, LinearLayout.LayoutParams(ui.dp(72), ui.dp(72)))
            val previewCopy = ui.column().apply { setPadding(ui.dp(16), 0, 0, 0) }
            ui.add(previewCopy, ui.text(app.label, 17f))
            val status = ui.text("", 12f, muted = true)
            previewStatus = status
            ui.add(previewCopy, status, 5)
            previewRow.addView(previewCopy, LinearLayout.LayoutParams(0, -2, 1f))
            content.addView(previewRow, LinearLayout.LayoutParams(-1, -2))

            inlineChoices(content, "Picture", listOf("App icon", "Custom picture"),
                if (useCustomPicture) 1 else 0) { choice ->
                if (choice == 1 && !hasCustomPicture) {
                    pendingPictureComponent = app.componentName
                    activeDialog.dismiss()
                    picturePicker.launch("image/*")
                } else {
                    useCustomPicture = choice == 1
                    if (useCustomPicture) monochrome = true
                    refreshControls()
                    updatePreview(activeDialog)
                }
            }
            ui.add(content, ui.text("Custom pictures use a one-color foreground.", 12f, muted = true), 2)

            foregroundChoices = inlineChoices(content, "Foreground", listOf("Automatic", "One color"),
                if (monochrome) 1 else 0) { choice ->
                val next = choice == 1
                if (monochrome != next) {
                    monochrome = next
                    refreshControls()
                    updatePreview(activeDialog)
                }
            }

            inlineChoices(content, "Plate opacity", listOf("Global · $default%", "Per app"),
                if (useDefaultOpacity) 0 else 1) { choice ->
                val next = choice == 0
                if (useDefaultOpacity != next) {
                    useDefaultOpacity = next
                    refreshControls()
                    updatePreview(activeDialog)
                }
            }
            val value = ui.text("", 13f, muted = true)
            opacityValue = value
            ui.add(content, value, 4)
            val slider = opacitySlider(existing ?: default, value)
            iconOpacitySlider = slider
            ui.add(content, slider, 0)
            slider.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar, progress: Int, fromUser: Boolean) {
                    refreshControls()
                }

                override fun onStartTrackingTouch(seekBar: SeekBar) = Unit
                override fun onStopTrackingTouch(seekBar: SeekBar) {
                    refreshControls()
                    updatePreview(activeDialog)
                }
            })

            val actions = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
            val cancel = ui.button("Cancel") { activeDialog.dismiss() }.apply {
                minWidth = 0
                minimumWidth = 0
            }
            val save = ui.button("Save changes", primary = true) {
                try {
                    if (useCustomPicture && !IconAppearancePreferences.hasCustomIcon(this, app.componentName)) {
                        throw IOException("Choose a picture before saving this icon")
                    }
                    if (!useCustomPicture && hasCustomPicture) {
                        IconAppearancePreferences.removeCustomIcon(this, app.componentName)
                    }
                    IconAppearancePreferences.setMonochromeSource(
                        this, app.componentName, useCustomPicture || monochrome,
                    )
                    IconAppearancePreferences.setOpacityOverride(
                        this, app.componentName,
                        if (useDefaultOpacity) null else iconOpacitySlider?.progress ?: default,
                    )
                    activeDialog.dismiss()
                    renderApps()
                    Toast.makeText(this, "Saved. Rebuild the pack to apply it.", Toast.LENGTH_SHORT).show()
                } catch (error: IOException) {
                    android.util.Log.e("IconAppearance", "Could not save icon settings for ${app.componentName}", error)
                    Toast.makeText(this, error.message ?: "Could not save icon settings.", Toast.LENGTH_LONG).show()
                }
            }.apply {
                minWidth = 0
                minimumWidth = 0
            }
            actions.addView(cancel, LinearLayout.LayoutParams(0, -2, 1f).apply {
                marginEnd = ui.dp(8)
            })
            actions.addView(save, LinearLayout.LayoutParams(0, -2, 1f))
            ui.add(content, actions, 10)
            refreshControls()
        }
        updatePreview(dialog)
    }

    private fun inlineChoices(
        parent: LinearLayout,
        title: String,
        labels: List<String>,
        selected: Int,
        onSelected: (Int) -> Unit,
    ): LinearLayout {
        ui.add(parent, ui.text(title, 13f, muted = true), 12)
        val group = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        labels.forEachIndexed { index, label ->
            val choice = RadioButton(this).apply {
                text = label
                textSize = 13f
                setTextColor(ui.ink)
                buttonTintList = ColorStateList.valueOf(ui.accent)
                setPadding(0, ui.dp(8), ui.dp(8), ui.dp(8))
                isChecked = index == selected
                minHeight = ui.dp(48)
                setOnClickListener {
                    setInlineChoice(group, index)
                    onSelected(index)
                }
            }
            group.addView(choice, LinearLayout.LayoutParams(0, -2, 1f))
        }
        ui.add(parent, group, 2)
        return group
    }

    private fun setInlineChoice(group: LinearLayout, selected: Int) {
        for (index in 0 until group.childCount) {
            (group.getChildAt(index) as RadioButton).isChecked = index == selected
        }
    }

    private fun renderPreview(
        app: AppScanner.AppIcon,
        useCustomPicture: Boolean,
        monochrome: Boolean,
        opacity: Int,
    ): Bitmap {
        val customFile = IconAppearancePreferences.customIconFile(this, app.componentName)
            .takeIf { useCustomPicture && it.isFile }
        if (useCustomPicture && customFile == null) {
            throw IOException("The selected custom picture is no longer available")
        }
        val glyphs = when {
            customFile != null -> CustomIconGlyphs.render(customFile)
            monochrome -> requireNotNull(CustomIconGlyphs.render(
                app.icon, preferDominantColor = app.sourcePackage == "app.movio.android",
            )) { "No foreground shape was found in the app icon" }
            else -> NothingIconRenderer(this).use { it.glyph(app.icon) }
        }
        val night = resources.configuration.uiMode and
            android.content.res.Configuration.UI_MODE_NIGHT_MASK ==
            android.content.res.Configuration.UI_MODE_NIGHT_YES
        val palette = ThemeColors.resolve(this, night, opacity)
        return try {
            IconArtwork.buildIcon(palette, glyphs.forColor(palette.foreground))
        } finally {
            glyphs.recycle()
        }
    }

    private fun checkMissingIcons() {
        coverageStatus.text = "Checking detected apps…"
        coverageDetails.text = ""
        coverageDetails.visibility = View.GONE
        worker.execute {
            try {
                val current = AppScanner.scanInstalledApps(this)
                    .filter { it.sourcePackage != packageName }
                    .sortedWith(compareBy<AppScanner.AppIcon> { it.label.lowercase() }.thenBy { it.componentName })
                val missing = IconPackCoverage.missingComponents(this, current.map { it.componentName })
                val labels = current.associateBy { it.componentName }
                main.post {
                    if (isFinishing || isDestroyed) return@post
                    apps = current
                    renderApps()
                    coverageStatus.text = if (missing.isEmpty()) {
                        "All ${current.size} detected activities are mapped."
                    } else {
                        "${missing.size} detected activities are missing."
                    }
                    coverageDetails.text = missing.mapNotNull { component ->
                        labels[component]?.let { "${it.label} · ${it.sourcePackage}" }
                    }.joinToString("\n")
                    coverageDetails.visibility = if (missing.isEmpty()) View.GONE else View.VISIBLE
                }
            } catch (error: Exception) {
                android.util.Log.e("IconAppearance", "Could not check icon-pack coverage", error)
                main.post {
                    if (isFinishing || isDestroyed) return@post
                    coverageStatus.text = error.message ?: "Could not check the installed icon pack."
                }
            }
        }
    }

    private fun saveCustomPicture(uri: Uri, component: String) {
        worker.execute {
            var bitmap: Bitmap? = null
            var temporary: File? = null
            try {
                bitmap = decodePicture(uri)
                val target = IconAppearancePreferences.customIconFile(this, component)
                check(target.parentFile?.isDirectory == true || target.parentFile?.mkdirs() == true) {
                    "Could not create custom icon storage"
                }
                temporary = File(target.parentFile, ".${target.name}.${System.nanoTime()}")
                FileOutputStream(temporary).use { output ->
                    if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)) {
                        throw IOException("Could not save the selected picture")
                    }
                }
                if (target.exists() && !target.delete()) throw IOException("Could not replace the previous custom picture")
                if (!temporary.renameTo(target)) throw IOException("Could not publish the custom picture")
                IconAppearancePreferences.setMonochromeSource(this, component, true)
                main.post {
                    if (isFinishing || isDestroyed) return@post
                    renderApps()
                    Toast.makeText(this, "Picture saved as a one-color foreground. Build the pack to apply it.", Toast.LENGTH_LONG).show()
                }
            } catch (error: Exception) {
                android.util.Log.e("IconAppearance", "Could not save a custom icon picture", error)
                main.post {
                    if (!isFinishing && !isDestroyed) {
                        Toast.makeText(this, error.message ?: "Could not save the selected picture.", Toast.LENGTH_LONG).show()
                    }
                }
            } finally {
                bitmap?.recycle()
                temporary?.delete()
            }
        }
    }

    private fun decodePicture(uri: Uri): Bitmap {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            ?: throw IOException("Could not open the selected picture")
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) throw IOException("The selected file is not a supported picture")
        var sample = 1
        while (maxOf(bounds.outWidth / sample, bounds.outHeight / sample) > 1024) sample *= 2
        val decoded = contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
            })
        } ?: throw IOException("Could not decode the selected picture")
        val longest = maxOf(decoded.width, decoded.height)
        if (longest <= 512) return decoded
        val width = (decoded.width * 512f / longest).toInt().coerceAtLeast(1)
        val height = (decoded.height * 512f / longest).toInt().coerceAtLeast(1)
        val resized = Bitmap.createScaledBitmap(decoded, width, height, true)
        if (resized !== decoded) decoded.recycle()
        return resized
    }

    override fun onDestroy() {
        worker.shutdownNow()
        super.onDestroy()
    }
}
