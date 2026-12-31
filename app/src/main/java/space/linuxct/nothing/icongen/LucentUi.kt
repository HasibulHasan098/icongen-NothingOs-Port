package space.linuxct.nothing.icongen

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.os.Build
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.res.ResourcesCompat
import androidx.core.graphics.ColorUtils
import androidx.core.graphics.PathParser
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.dynamicanimation.animation.FloatPropertyCompat
import androidx.dynamicanimation.animation.SpringAnimation
import androidx.dynamicanimation.animation.SpringForce
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.google.android.material.color.DynamicColors
import com.google.android.material.color.MaterialColors
import com.google.android.material.color.utilities.Hct
import java.io.File
import kotlin.math.min

private const val LUCENT_SPRING_STIFFNESS = 400f

/** Shared View tokens, drawing and interaction for the app's Lucent surfaces. */
internal class LucentUi(val context: Context) {
    val dark = context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
    private val dynamic = DynamicColors.wrapContextIfAvailable(context)
    val accent = MaterialColors.getColor(dynamic, com.google.android.material.R.attr.colorPrimary, Color.GRAY)
    val onAccent = MaterialColors.getColor(dynamic, com.google.android.material.R.attr.colorOnPrimary, Color.BLACK)
    private val seed = Hct.fromInt(accent)
    private val hue = (seed.hue + 337.0) % 360.0
    private val monochrome = seed.chroma < 6.0
    private fun tone(chroma: Double, tone: Double) = Hct.from(hue, if (monochrome) 0.0 else chroma, tone).toInt()
    private val extraDark = dark && Settings.Secure.getInt(context.contentResolver, "theme_extra_darkmode", 0) != 0
    val page = tone(if (dark) 16.5 else 8.0, if (extraDark) 0.0 else if (dark) 8.9 else 94.0)
    val surface = tone(if (dark) 31.0 else 5.0, if (dark) 20.6 else 99.0)
    val bright = tone(if (dark) 31.0 else 5.0, if (dark) 30.0 else 100.0)
    val ink = tone(if (dark) 17.0 else 10.0, if (dark) 86.0 else 12.0)
    val muted = tone(if (dark) 19.0 else 12.0, if (dark) 74.0 else 40.0)
    val pressed = tone(if (dark) 31.0 else 5.0, if (dark) 35.0 else if (monochrome) 86.0 else 92.0)
    val body: Typeface = requireNotNull(ResourcesCompat.getFont(context, R.font.geist_variable))
    val headline: Typeface = headlineFont
    fun dp(value: Int) = (value * context.resources.displayMetrics.density + .5f).toInt()
    fun alpha(color: Int, value: Float) = ColorUtils.setAlphaComponent(color, (255 * value).toInt())
    private fun shape(color: Int, radius: Int, bottomRadius: Int = radius, border: Boolean = false) = GradientDrawable().apply {
        setColor(color)
        val top = dp(radius).toFloat()
        if (radius == bottomRadius) {
            cornerRadius = top
        } else {
            val bottom = dp(bottomRadius).toFloat()
            cornerRadii = floatArrayOf(top, top, top, top, bottom, bottom, bottom, bottom)
        }
        if (border) setStroke(dp(1), alpha(ink, .1f))
    }
    private fun touch(color: Int, radius: Int = 20, pressedColor: Int = pressed, bottomRadius: Int = radius): Drawable {
        fun fill(value: Int) = shape(value, radius, bottomRadius)
        return StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_pressed), fill(pressedColor))
            addState(intArrayOf(android.R.attr.state_focused), fill(pressedColor))
            addState(intArrayOf(android.R.attr.state_hovered), fill(pressedColor))
            addState(intArrayOf(), fill(color))
            setEnterFadeDuration(80)
            setExitFadeDuration(140)
        }
    }

    fun column(padding: Int = 0) = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(padding), dp(padding), dp(padding), dp(padding))
    }
    fun text(value: CharSequence, size: Float = 14f, muted: Boolean = false, heading: Boolean = false) = TextView(context).apply {
        text = value
        textSize = size
        typeface = if (heading) headline else body
        setTextColor(if (muted) this@LucentUi.muted else ink)
        setLineSpacing(dp(2).toFloat(), 1f)
        includeFontPadding = false
    }
    fun label(value: String) = text(value, 16f).apply { typeface = Typeface.create(body, 500, false) }
    fun card() = column(16).apply {
        background = shape(alpha(surface, .82f), 28)
        clipToOutline = true
    }
    /** Style the actual rows after optional actions have been added, including single-row groups. */
    fun group(
        parent: LinearLayout, title: String? = null, top: Int = if (title == null) 16 else 22,
        build: (LinearLayout) -> Unit,
    ): LinearLayout {
        if (title != null) {
            add(parent, text(title, 14f, muted = true).apply {
                ViewCompat.setAccessibilityHeading(this, true)
            }, top)
        }
        val rows = column()
        build(rows)
        val color = alpha(surface, .82f)
        for (index in 0 until rows.childCount) {
            val child = rows.getChildAt(index)
            val upper = if (index == 0) 28 else 8
            val lower = if (index == rows.childCount - 1) 28 else 8
            child.background = if (child.isClickable) touch(color, upper, bottomRadius = lower)
                else shape(color, upper, lower)
            if (index > 0) (child.layoutParams as LinearLayout.LayoutParams).topMargin = dp(2)
        }
        add(parent, rows, if (title == null) top else 10)
        return rows
    }
    fun add(parent: LinearLayout, child: View, top: Int = 0) {
        parent.addView(child, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(top) })
    }
    fun button(label: String, primary: Boolean = false, action: () -> Unit) = Button(context).apply {
        text = label
        textSize = 15f
        typeface = Typeface.create(body, 500, false)
        isAllCaps = false
        minHeight = dp(52)
        minimumHeight = dp(52)
        setPadding(dp(20), dp(12), dp(20), dp(12))
        stateListAnimator = null
        backgroundTintList = null
        background = touch(if (primary) accent else alpha(surface, .86f), 36, if (primary) ColorUtils.blendARGB(accent, onAccent, .12f) else pressed)
        setTextColor(ColorStateList(arrayOf(intArrayOf(-android.R.attr.state_enabled), intArrayOf()), intArrayOf(alpha(if (primary) onAccent else ink, .45f), if (primary) onAccent else ink)))
        setOnClickListener { action() }
    }
    fun row(
        parent: LinearLayout, title: String, icon: Glyph, detail: String? = null,
        navigate: Boolean = true, action: () -> Unit,
    ) = LucentRow(this, title, detail, icon, navigate, action = action).also { add(parent, it) }

    fun menuItem(
        parent: LinearLayout, title: String, icon: Glyph, detail: String?, navigate: Boolean, action: () -> Unit,
    ) {
        if (parent.childCount > 0) {
            parent.addView(View(context).apply { setBackgroundColor(alpha(ink, .10f)) },
                LinearLayout.LayoutParams(-1, 1).apply { marginStart = dp(54); marginEnd = dp(16) })
        }
        row(parent, title, icon, detail, navigate, action).background = touch(Color.TRANSPARENT)
    }

    fun statusRow(icon: Glyph) = text("", 15f).apply {
        val size = dp(22)
        val drawable = LucentIcon(icon, ink).apply { setBounds(0, 0, size, size) }
        setCompoundDrawablesRelative(drawable, null, null, null)
        compoundDrawablePadding = dp(16)
        setPaddingRelative(dp(16), dp(12), dp(16), dp(12))
        minimumHeight = dp(64)
        gravity = Gravity.CENTER_VERTICAL
        accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
    }

    fun progressBar() = ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal).apply {
        max = 100
        progressTintList = ColorStateList.valueOf(ink)
        indeterminateTintList = progressTintList
        progressBackgroundTintList = ColorStateList.valueOf(alpha(ink, .12f))
    }

    fun toggle(
        parent: LinearLayout, feature: Feature, checked: Boolean,
        onChange: (Boolean) -> Unit,
    ): LucentToggle {
        val toggle = LucentToggle(this, radio = false, checked = checked)
        add(parent, LucentRow(this, feature.title, feature.detail, choice = toggle) {
            toggle.isChecked = !toggle.isChecked
            onChange(toggle.isChecked)
        })
        return toggle
    }

    fun radio(parent: LinearLayout, title: String, checked: Boolean, action: () -> Unit): LucentToggle {
        val radio = LucentToggle(this, radio = true, checked = checked)
        add(parent, LucentRow(this, title, choice = radio, action = action))
        return radio
    }

    fun screen(activity: Activity): LinearLayout {
        WindowCompat.setDecorFitsSystemWindows(activity.window, false)
        activity.window.statusBarColor = page
        activity.window.navigationBarColor = page
        activity.window.isNavigationBarContrastEnforced = false
        WindowCompat.getInsetsController(activity.window, activity.window.decorView).apply {
            isAppearanceLightStatusBars = !dark
            isAppearanceLightNavigationBars = !dark
        }
        val content = column()
        val scroll = ScrollView(context).apply {
            id = android.R.id.list
            setBackgroundColor(page)
            isFillViewport = true
            clipToPadding = false
            addView(content, ViewGroup.LayoutParams(-1, -2))
        }
        ViewCompat.setOnApplyWindowInsetsListener(scroll) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            view.setPadding(bars.left + dp(20), bars.top + dp(16), bars.right + dp(20), bars.bottom + dp(16))
            insets
        }
        activity.setContentView(scroll)
        ViewCompat.requestApplyInsets(scroll)
        return content
    }
    fun header(
        parent: LinearLayout, title: String,
        back: (() -> Unit)? = null, menu: (() -> Unit)? = null, help: (() -> Unit)? = null,
    ) {
        val line = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
        if (back != null) line.addView(iconButton(Glyph.BACK, "Back", back),
            LinearLayout.LayoutParams(dp(48), dp(48)))
        line.addView(text(title, 36f, heading = true).apply {
            ViewCompat.setAccessibilityHeading(this, true)
        }, LinearLayout.LayoutParams(0, -2, 1f))
        val trailing = when {
            menu != null -> iconButton(Glyph.MORE, "More options", menu)
            help != null -> iconButton(Glyph.HELP, "Pairing help", help)
            else -> null
        }
        if (trailing != null) line.addView(trailing,
            LinearLayout.LayoutParams(dp(48), dp(48)))
        add(parent, line)
    }
    private fun iconButton(icon: Glyph, description: String, action: () -> Unit) = android.widget.ImageButton(context).apply {
        setPadding(dp(12), dp(12), dp(12), dp(12))
        setImageDrawable(LucentIcon(icon, ink))
        contentDescription = description
        background = touch(Color.TRANSPARENT, 28)
        isFocusable = true
        setOnClickListener { action() }
    }

    private var currentDialog: LucentDialog? = null
    val hasDialog get() = currentDialog != null

    fun dialog(activity: AppCompatActivity, title: String, build: (LinearLayout, Dialog) -> Unit): Dialog {
        val dialog = LucentDialog(activity) { if (currentDialog === it) currentDialog = null }
        if (activity.isFinishing || activity.isDestroyed) return dialog
        currentDialog?.dismiss()
        currentDialog = dialog
        dialog.setTitle(title)
        val content = column(24)
        add(content, text(title, 26f, heading = true).apply {
            ViewCompat.setAccessibilityHeading(this, true)
            setPadding(0, 0, 0, dp(16))
        })
        build(content, dialog)
        val scroll = object : ScrollView(context) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                val limit = (resources.displayMetrics.heightPixels * .84f).toInt()
                val height = if (MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.UNSPECIFIED) limit
                    else min(limit, MeasureSpec.getSize(heightMeasureSpec))
                super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(height, MeasureSpec.AT_MOST))
            }
        }.apply { background = shape(surface, 32, border = true); clipToOutline = true; addView(content) }
        dialog.setContentView(scroll)
        dialog.show()
        dialog.window?.apply {
            setBackgroundDrawableResource(android.R.color.transparent)
            setLayout(min(dp(560), context.resources.displayMetrics.widthPixels - dp(48)), -2)
            addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            attributes = attributes.also { it.dimAmount = .4f; it.windowAnimations = 0 }
            if (Build.VERSION.SDK_INT >= 31 && context.getSystemService(WindowManager::class.java).isCrossWindowBlurEnabled) {
                addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
                attributes = attributes.also { it.blurBehindRadius = dp(28) }
            }
        }
        if (android.animation.ValueAnimator.areAnimatorsEnabled()) {
            scroll.scaleX = .85f
            scroll.scaleY = .85f
            scroll.alpha = 0f
            scroll.animate().alpha(1f).setDuration(180).start()
            for (axis in arrayOf(SpringAnimation.SCALE_X, SpringAnimation.SCALE_Y)) {
                SpringAnimation(scroll, axis, 1f).apply {
                    spring.dampingRatio = .55f
                    spring.stiffness = LUCENT_SPRING_STIFFNESS
                    start()
                }
            }
        }
        return dialog
    }
    companion object {
        private val headlineFont: Typeface by lazy {
            sequenceOf("/system/fonts", "/product/fonts", "/system_ext/fonts")
                .flatMap { dir -> sequenceOf("otf", "ttf").map { File(dir, "NType82-Regular.$it") } }
                .firstOrNull { it.isFile }?.let { runCatching { Typeface.createFromFile(it) }.getOrNull() }
                ?: Typeface.SERIF
        }
    }
}

private class LucentDialog(activity: AppCompatActivity, private val onClose: (Dialog) -> Unit) : Dialog(activity) {
    private val ownerLifecycle = activity.lifecycle
    private val destroyObserver = LifecycleEventObserver { _, event ->
        if (event == Lifecycle.Event.ON_DESTROY) dismiss()
    }

    init { requestWindowFeature(android.view.Window.FEATURE_NO_TITLE) }

    override fun show() {
        if (ownerLifecycle.currentState == Lifecycle.State.DESTROYED) return
        ownerLifecycle.addObserver(destroyObserver)
        super.show()
    }

    override fun dismiss() {
        ownerLifecycle.removeObserver(destroyObserver)
        onClose(this)
        super.dismiss()
    }
}

internal enum class Feature(val title: String, val detail: String) {
    APPS("App updates", "Rebuild when app icons change"),
    THEME("Theme refresh", "Optional refresh for compatible launcher integrations"),
    ALERTS("Notifications", "Progress, results and update alerts"),
    RELEASES("Update checks", "Check GitHub daily for stable releases"),
}

/** One focus stop and one action, including taps on the indicator or the padding. */
internal class LucentRow(
    ui: LucentUi,
    private val title: String,
    detail: String? = null,
    icon: Glyph? = null,
    navigate: Boolean = false,
    private val choice: LucentToggle? = null,
    action: () -> Unit,
) : LinearLayout(ui.context) {
    private val description = detail?.let { ui.text(it, 12f, muted = true) }

    init {
        gravity = Gravity.CENTER_VERTICAL
        isFocusable = true
        setOnClickListener { action() }
        fun glyph(kind: Glyph) = ImageView(context).apply {
            setImageDrawable(LucentIcon(kind, ui.ink))
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        if (icon != null) {
            addView(glyph(icon), LayoutParams(ui.dp(22), ui.dp(22)).apply { marginEnd = ui.dp(16) })
        }
        when (choice?.radio) {
            true -> {
                minimumHeight = ui.dp(52)
                addView(choice, LayoutParams(ui.dp(48), ui.dp(48)))
            }
            false -> {
                minimumHeight = ui.dp(68)
                setPaddingRelative(ui.dp(16), ui.dp(9), ui.dp(8), ui.dp(9))
            }
            null -> {
                minimumHeight = ui.dp(64)
                setPaddingRelative(ui.dp(16), ui.dp(12), ui.dp(12), ui.dp(12))
            }
        }
        val labels = ui.column().apply { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS }
        ui.add(labels, ui.text(title, 15f))
        if (description != null) ui.add(labels, description, if (choice == null) 4 else 3)
        addView(labels, LayoutParams(0, -2, 1f))
        if (choice?.radio == false) {
            addView(choice, LayoutParams(ui.dp(56), ui.dp(48)))
        } else if (navigate) {
            addView(glyph(Glyph.NEXT), LayoutParams(ui.dp(24), ui.dp(24)).apply { marginStart = ui.dp(12) })
        }
        setDetail(detail)
    }

    fun setDetail(value: String?) {
        if (description?.text != value) description?.text = value
        contentDescription = if (value.isNullOrEmpty()) title else "$title, $value"
    }

    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        info.className = when (choice?.radio) {
            true -> "android.widget.RadioButton"
            false -> "android.widget.Switch"
            null -> "android.widget.Button"
        }
        if (choice != null) {
            info.isCheckable = true
            info.isChecked = choice.isChecked
        }
    }
}

internal class LucentToggle(private val ui: LucentUi, val radio: Boolean, checked: Boolean) : View(ui.context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()
    private var position = if (checked) 1f else 0f
    private val property = object : FloatPropertyCompat<LucentToggle>("position") {
        override fun getValue(view: LucentToggle) = view.position
        override fun setValue(view: LucentToggle, value: Float) { view.position = value; view.invalidate() }
    }
    private val motion = SpringAnimation(this, property).apply {
        spring = SpringForce(0f).apply { dampingRatio = .55f; stiffness = LUCENT_SPRING_STIFFNESS }
    }
    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }
    var isChecked = checked
        set(value) {
            if (value == field) return
            field = value
            val target = if (value) 1f else 0f
            if (isAttachedToWindow && android.animation.ValueAnimator.areAnimatorsEnabled()) {
                motion.animateToFinalPosition(target)
            } else {
                position = target
                invalidate()
            }
        }
    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val density = resources.displayMetrics.density
        val x = width / 2f; val y = height / 2f
        val fill = position.coerceIn(0f, 1f)
        paint.style = Paint.Style.FILL
        if (radio) {
            if (fill < 1f) {
                paint.color = ui.alpha(ui.ink, .25f * (1 - fill)); paint.style = Paint.Style.STROKE; paint.strokeWidth = density
                canvas.drawCircle(x, y, 9.5f * density, paint)
            }
            paint.style = Paint.Style.FILL
            paint.color = ui.alpha(ui.ink, fill); canvas.drawCircle(x, y, 10f * density, paint)
            paint.color = ui.surface; canvas.drawCircle(x, y, 3f * density * fill, paint)
        } else {
            paint.color = ui.alpha(ui.ink, .45f + .55f * fill)
            rect.set(x - 20 * density, y - 14 * density, x + 20 * density, y + 14 * density)
            canvas.drawRoundRect(rect, 14 * density, 14 * density, paint)
            paint.color = ui.surface
            val direction = if (layoutDirection == LAYOUT_DIRECTION_RTL) -1 else 1
            canvas.drawCircle(x + direction * density * (12 * position - 6), y, 12 * density, paint)
        }
    }
    override fun onDetachedFromWindow() {
        motion.cancel()
        position = if (isChecked) 1f else 0f
        super.onDetachedFromWindow()
    }
}

internal enum class Glyph(data: String) {
    MORE("M12,5v.1 M12,12v.1 M12,19v.1"),
    BACK("M14,5l-7,7 7,7"),
    NEXT("M9,6l6,6 -6,6"),
    SETUP("M3,7h4 M13,7h8 M3,17h10 M19,17h2 M7,7a3,3 0,1 0,6 0a3,3 0,1 0,-6 0 M13,17a3,3 0,1 0,6 0a3,3 0,1 0,-6 0"),
    INSTALL("M12,3v12 M7,10l5,5 5,-5 M4,15v4q0,2 2,2h12q2,0 2,-2v-4"),
    KEY("M10,9a6,6 0,1 1,5 5l-2,2h-3v3H7v2H3v-5l7,-7Z M17,7h.1"),
    BACKGROUND("M8,3h11q2,0 2,2v10 M5,8h9q2,0 2,2v9q0,2 -2,2H5q-2,0 -2,-2v-9q0,-2 2,-2Z"),
    BELL("M5,10a7,7 0,0 1,14 0v3l2,4H3l2,-4Z M10,20q2,2 4,0"),
    WIFI("M2,8q10,-9 20,0 M5.5,12q6.5,-6 13,0 M9,16q3,-3 6,0 M12,20v.1"),
    RESTART("M3,5v5h5 M3.5,10a9,9 0,1 1,1.3 7"),
    REFRESH("M4,10a8.3,8.3 0,0 1,14,-4l2,2 M20,3v5h-5 M20,14a8.3,8.3 0,0 1,-14,4l-2,-2 M4,21v-5h5"),
    PACK("M3,3h7v7H3Z M14,3h7v7h-7Z M3,14h7v7H3Z M14,14h7v7h-7Z"),
    DETAILS("M6,3h12q2,0 2,2v14q0,2 -2,2H6q-2,0 -2,-2V5q0,-2 2,-2Z M8,8h8 M8,12h8 M8,16h5"),
    UPDATE("M3,12a9,9 0,1 0,18 0a9,9 0,1 0,-18 0 M12,16V8 M8,12l4,-4 4,4"),
    HELP("M2,12a10,10 0,1 0,20 0a10,10 0,1 0,-20 0 M9,9a3,3 0,1 1,4,2.8q-1,.4 -1,2 M12,17v.1");

    val path = requireNotNull(PathParser.createPathFromPathData(data))
}

private class LucentIcon(private val kind: Glyph, color: Int) : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = color
        style = Paint.Style.STROKE
        strokeWidth = if (kind == Glyph.MORE) 3.2f else 1.7f
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val path = kind.path
    override fun draw(canvas: Canvas) {
        canvas.save()
        canvas.translate(bounds.left.toFloat(), bounds.top.toFloat())
        canvas.scale(bounds.width() / 24f, bounds.height() / 24f)
        if (layoutDirection == View.LAYOUT_DIRECTION_RTL && (kind == Glyph.NEXT || kind == Glyph.BACK)) {
            canvas.scale(-1f, 1f, 12f, 12f)
        }
        canvas.drawPath(path, paint)
        canvas.restore()
    }
    override fun setAlpha(alpha: Int) { paint.alpha = alpha }
    override fun setColorFilter(colorFilter: android.graphics.ColorFilter?) { paint.colorFilter = colorFilter }
    @Deprecated("Deprecated in Java") override fun getOpacity() = android.graphics.PixelFormat.TRANSLUCENT
}
