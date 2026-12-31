package space.linuxct.nothing.icongen

import android.content.Context
import java.io.File
import java.io.IOException

/** Persistent appearance choices shared by the editor and icon renderer. */
internal object IconAppearancePreferences {
    private const val PREFS = "icon_appearance"
    private const val COLOR_SOURCE = "color_source"
    private const val DEFAULT_OPACITY = "default_opacity"
    private const val OVERRIDE_PREFIX = "opacity:"
    private const val SOURCE_OVERRIDE_PREFIX = "source_monochrome:"
    private const val SOURCE_NOTHING = "nothing"
    private const val SOURCE_MATERIAL_YOU = "material_you"

    fun usesMaterialYou(context: Context): Boolean =
        preferences(context).getString(COLOR_SOURCE, SOURCE_NOTHING) == SOURCE_MATERIAL_YOU

    fun setUsesMaterialYou(context: Context, enabled: Boolean) {
        preferences(context).edit()
            .putString(COLOR_SOURCE, if (enabled) SOURCE_MATERIAL_YOU else SOURCE_NOTHING)
            .apply()
        ThemeColors.invalidate()
    }

    fun defaultOpacity(context: Context): Int =
        preferences(context).getInt(DEFAULT_OPACITY, DEFAULT_OPACITY_PERCENT).coerceIn(0, 100)

    fun setDefaultOpacity(context: Context, opacity: Int) {
        require(opacity in 0..100) { "Opacity must be between 0 and 100" }
        preferences(context).edit().putInt(DEFAULT_OPACITY, opacity).apply()
    }

    fun opacityOverride(context: Context, componentName: String): Int? =
        preferences(context).getInt("$OVERRIDE_PREFIX$componentName", -1)
            .takeIf { it in 0..100 }

    fun effectiveOpacity(context: Context, componentName: String): Int =
        opacityOverride(context, componentName) ?: defaultOpacity(context)

    fun setOpacityOverride(context: Context, componentName: String, opacity: Int?) {
        require(componentName.isNotBlank()) { "Component name must not be blank" }
        require(opacity == null || opacity in 0..100) { "Opacity must be between 0 and 100" }
        val editor = preferences(context).edit()
        if (opacity == null) editor.remove("$OVERRIDE_PREFIX$componentName")
        else editor.putInt("$OVERRIDE_PREFIX$componentName", opacity)
        editor.apply()
    }

    fun monochromeSource(context: Context, componentName: String, sourcePackage: String): Boolean =
        preferences(context).getBoolean(
            "$SOURCE_OVERRIDE_PREFIX$componentName",
            sourcePackage == MOVIO_PACKAGE,
        )

    fun setMonochromeSource(context: Context, componentName: String, enabled: Boolean?) {
        require(componentName.isNotBlank()) { "Component name must not be blank" }
        val editor = preferences(context).edit()
        val key = "$SOURCE_OVERRIDE_PREFIX$componentName"
        if (enabled == null) editor.remove(key) else editor.putBoolean(key, enabled)
        editor.apply()
    }

    fun customIconFile(context: Context, componentName: String): File =
        File(File(context.filesDir, "custom_icons"), "${AaptResourceCache.digest(componentName.toByteArray())}.png")

    fun hasCustomIcon(context: Context, componentName: String): Boolean =
        customIconFile(context, componentName).isFile

    fun removeCustomIcon(context: Context, componentName: String) {
        val file = customIconFile(context, componentName)
        if (file.exists() && !file.delete()) throw IOException("Could not remove the custom icon picture")
    }

    fun fingerprint(context: Context): String {
        val entries = preferences(context).all
            .filterKeys {
                it == COLOR_SOURCE || it == DEFAULT_OPACITY ||
                    it.startsWith(OVERRIDE_PREFIX) || it.startsWith(SOURCE_OVERRIDE_PREFIX)
            }
            .toSortedMap()
        val images = File(context.filesDir, "custom_icons").listFiles()?.filter { it.isFile }
            ?.sortedBy { it.name }
            ?.joinToString("\n") { "${it.name}=${AaptResourceCache.digest(it)}" }
            .orEmpty()
        return entries.entries.joinToString("\n") { "${it.key}=${it.value}" } + "\n" + images
    }

    private fun preferences(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private const val DEFAULT_OPACITY_PERCENT = 40
    private const val MOVIO_PACKAGE = "app.movio.android"
}
