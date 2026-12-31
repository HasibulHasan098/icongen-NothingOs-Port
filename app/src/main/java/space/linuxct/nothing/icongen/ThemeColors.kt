package space.linuxct.nothing.icongen

import android.content.Context
import android.app.WallpaperManager
import android.content.res.Configuration
import android.content.res.Resources
import android.graphics.Color
import android.provider.Settings
import androidx.core.graphics.ColorUtils
import androidx.core.graphics.toColorInt

/** Wallpaper-aware foreground and translucent plate colors used by generated icons. */
object ThemeColors {
    data class Palette(val foreground: Int, val background: Int, val isDark: Boolean)

    private var resources: Resources? = null
    private var configuration: Configuration? = null
    private var style: Int? = null
    private var materialYou: Boolean? = null
    private var light: Palette? = null
    private var night: Palette? = null

    @Synchronized
    fun resolve(context: Context, dark: Boolean? = null, opacity: Int? = null): Palette {
        val current = context.resources.configuration
        val currentStyle = Settings.Secure.getInt(context.contentResolver, "nt_theme_style", 0)
        val currentMaterialYou = IconAppearancePreferences.usesMaterialYou(context)
        if (resources !== context.resources || configuration != current || style != currentStyle ||
            materialYou != currentMaterialYou
        ) {
            invalidate()
            configuration = Configuration(current)
            resources = context.resources
            style = currentStyle
            materialYou = currentMaterialYou
        }
        val isDark = dark ?: (current.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES)
        val base = (if (isDark) night else light) ?: resolveBase(context, current, currentStyle, currentMaterialYou, isDark)
            .also { if (isDark) night = it else light = it }
        val opacityPercent = (opacity ?: IconAppearancePreferences.defaultOpacity(context)).coerceIn(0, 100)
        val alpha = (255 * opacityPercent / 100f + .5f).toInt()
        return base.copy(background = ColorUtils.setAlphaComponent(base.background, alpha))
    }

    private fun resolveBase(
        context: Context,
        current: Configuration,
        currentStyle: Int,
        currentMaterialYou: Boolean,
        isDark: Boolean,
    ): Palette {
        val configured = context.createConfigurationContext(Configuration(current).apply {
            uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or
                if (isDark) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO
        })
        val plate = if (currentMaterialYou) {
            materialYouColor(context)
        } else {
            dynamicColor(
                configured, "container_frosted_backdrop",
                if (isDark) 0x66000000 else 0x66FFFFFF,
            )
        }
        val foreground = if (currentMaterialYou) {
            contrastingForeground(plate)
        } else if (currentStyle == 2) {
                dynamicColor(
                    configured, "content_on_solid_primary",
                    configured.getColor(if (isDark) android.R.color.system_accent1_100 else android.R.color.system_neutral2_700),
                )
        } else {
                configured.getColor(if (isDark) android.R.color.system_neutral1_50 else android.R.color.system_neutral1_900)
        }
        return Palette(foreground, ColorUtils.setAlphaComponent(plate, 255), isDark)
    }

    @Synchronized
    fun invalidate() {
        light = null
        night = null
        configuration = null
        style = null
        materialYou = null
        resources = null
    }

    private fun materialYouColor(context: Context): Int {
        val accent = systemColor(context, "system_accent1_600")
        if (accent != null) return accent
        if (android.os.Build.VERSION.SDK_INT >= 27) {
            val wallpaper = WallpaperManager.getInstance(context)
                .getWallpaperColors(WallpaperManager.FLAG_SYSTEM)?.primaryColor
            if (wallpaper != null) return wallpaper.toArgb()
        }
        return "#6750A4".toColorInt()
    }

    private fun contrastingForeground(background: Int): Int {
        val whiteContrast = ColorUtils.calculateContrast(Color.WHITE, background)
        val blackContrast = ColorUtils.calculateContrast(Color.BLACK, background)
        return if (whiteContrast >= blackContrast) Color.WHITE else Color.BLACK
    }

    private fun systemColor(context: Context, name: String): Int? {
        val id = context.resources.getIdentifier(name, "color", "android")
        if (id == 0) return null
        return try {
            context.getColor(id)
        } catch (_: Resources.NotFoundException) {
            null
        }
    }

    private fun dynamicColor(context: Context, token: String, fallback: Int): Int {
        // These OS tokens and Android's system palettes follow the current wallpaper/theme.
        val id = context.resources.getIdentifier(token, "color", "com.nothing.dynamiccolor")
        return if (id == 0) fallback else try {
            context.getColor(id)
        } catch (_: Resources.NotFoundException) {
            fallback
        }
    }
}
