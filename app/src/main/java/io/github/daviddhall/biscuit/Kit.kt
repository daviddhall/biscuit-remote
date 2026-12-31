package io.github.daviddhall.biscuit

import android.animation.ValueAnimator
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.animation.LinearInterpolator
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/** A colour scheme. Text colours keep at least 4.5:1 against [ground] and [key] (LookTest). */
class Look(
    val id: String, val name: String, val light: Boolean,
    val sky: Int, val ground: Int, val key: Int, val keyLit: Int, val edge: Int,
    val text: Int, val dim: Int, val accent: Int, val onAccent: Int, val hot: Int, val good: Int,
) {
    companion object {
        val ALL = listOf(
            Look("warm", "Warm", false, 0xFF2A1F18.toInt(), 0xFF14100D.toInt(), 0xFF271E18.toInt(), 0xFF3A2D24.toInt(),
                0xFF4D3D31.toInt(), 0xFFF8EEE0.toInt(), 0xFFBDA995.toInt(), 0xFFF2B45A.toInt(), 0xFF2A1A08.toInt(), 0xFFFF8573.toInt(), 0xFF7BD88F.toInt()),
            Look("cool", "Cool", false, 0xFF141B2B.toInt(), 0xFF07090F.toInt(), 0xFF171D2A.toInt(), 0xFF252E40.toInt(),
                0xFF3A4660.toInt(), 0xFFE9EEF7.toInt(), 0xFF9BA7BD.toInt(), 0xFF3DE0C5.toInt(), 0xFF07211D.toInt(), 0xFFFF7A86.toInt(), 0xFF7BD88F.toInt()),
            Look("cream", "Cream", true, 0xFFFCF6EC.toInt(), 0xFFF3E8D7.toInt(), 0xFFFFFAF1.toInt(), 0xFFFFFFFF.toInt(),
                0xFFD8C5AB.toInt(), 0xFF33241A.toInt(), 0xFF6E5946.toInt(), 0xFFA2540F.toInt(), 0xFFFFFFFF.toInt(), 0xFFB03223.toInt(), 0xFF2B7A3B.toInt()),
        )

        fun of(id: String) = ALL.find { it.id == id } ?: ALL.first()
    }
}

/** The pieces every screen is built from, in one [look]. */
class Kit(val context: Context, val look: Look, private val buzz: () -> Boolean) {

    fun dp(value: Int) = (value * context.resources.displayMetrics.density).toInt()

    val buzzes get() = buzz()

    fun tap(view: View) {
        if (buzzes) view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
    }

    /** A whole screen: a title bar, what [fill] adds (it scrolls if it must), and [footer] always in reach at the bottom. */
    fun page(title: String?, onBack: (() -> Unit)?, footer: View? = null, centred: Boolean = false, fill: LinearLayout.() -> Unit): View =
        column().apply {
            if (title != null || onBack != null) addView(row().apply {
                setPadding(dp(8), dp(4), dp(20), dp(4))
                if (onBack != null) addView(icon(R.drawable.key_back, "Go back", look.text) { onBack() }, dp(48), dp(48))
                addView(heading(title ?: "", 22f).apply { setPadding(dp(if (onBack == null) 12 else 4), 0, 0, 0) },
                    LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            addView(ScrollView(context).apply {
                isFillViewport = true
                isVerticalFadingEdgeEnabled = true
                addView(column().apply {
                    setPadding(dp(20), dp(8), dp(20), dp(16))
                    if (centred) gravity = Gravity.CENTER
                    fill()
                })
            }, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
            footer?.let {
                addView(column().apply {
                    setPadding(dp(20), dp(8), dp(20), dp(16))
                    put(it)
                }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            }
        }

    fun column() = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }

    fun row() = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }

    fun label(text: CharSequence, size: Float = 16f, color: Int = look.text, bold: Boolean = false) = TextView(context).apply {
        this.text = text
        textSize = size
        setTextColor(color)
        setLineSpacing(0f, 1.15f)
        if (bold) typeface = BOLD
    }

    fun heading(text: CharSequence, size: Float = 28f) = label(text, size, bold = true).apply { isAccessibilityHeading = true }

    /** The one thing to do on a screen. */
    fun primary(text: String, onTap: () -> Unit) = button(text, look.accent, look.onAccent, null, onTap)

    fun secondary(text: String, onTap: () -> Unit) = button(text, look.key, look.text, look.edge, onTap)

    /** A way out that shouldn't compete with the main button. */
    fun quiet(text: String, onTap: () -> Unit) = button(text, Color.TRANSPARENT, look.dim, null, onTap).apply { textSize = 15f }

    private fun button(text: String, back: Int, front: Int, edge: Int?, onTap: () -> Unit) = label(text, 17f, front, true).apply {
        gravity = Gravity.CENTER
        minHeight = dp(54)
        setPadding(dp(18), dp(10), dp(18), dp(10))
        background = ripple(shape(back, 27, edge), shape(Color.WHITE, 27), front)
        press(this, onTap)
        asButton(this)
    }

    /** A tappable line in a list. The arrow at its end says it leads somewhere. */
    fun item(
        title: String, note: String? = null, icon: Int? = null, selected: Boolean = false,
        color: Int = look.text, end: Int? = R.drawable.key_right, onTap: () -> Unit,
    ) = row().apply {
        minimumHeight = dp(58)
        setPadding(dp(16), dp(10), dp(16), dp(10))
        background = ripple(shape(look.key, 18, if (selected) look.accent else look.edge), shape(Color.WHITE, 18), look.accent)
        if (icon != null) addView(picture(icon, look.accent), LinearLayout.LayoutParams(dp(24), dp(24)).apply { marginEnd = dp(14) })
        addView(column().apply {
            addView(label(title, 17f, color, note != null))
            if (note != null) addView(label(note, 14f, look.dim))
        }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        if (end != null) addView(picture(end, if (selected) look.accent else look.dim), LinearLayout.LayoutParams(dp(22), dp(22)))
        if (selected) stateDescription = "In use"
        press(this, onTap)
        asButton(this)
    }

    fun picture(image: Int, color: Int) = ImageView(context).apply {
        setImageResource(image)
        imageTintList = ColorStateList.valueOf(color)
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    fun icon(image: Int, spoken: String, color: Int, onTap: () -> Unit) = ImageButton(context).apply {
        setImageDrawable(sized(image, dp(26)))
        imageTintList = ColorStateList.valueOf(color)
        scaleType = ImageView.ScaleType.CENTER
        setPadding(0, 0, 0, 0)
        background = ripple(null, shape(Color.WHITE, 24), look.accent)
        contentDescription = spoken
        press(this, onTap)
    }

    fun sized(image: Int, pixels: Int): Drawable =
        LayerDrawable(arrayOf(context.getDrawable(image))).apply { setLayerSize(0, pixels, pixels) }

    fun press(view: View, onTap: () -> Unit) {
        view.isClickable = true
        view.isFocusable = true
        // Android's click sound would go to headphones that are also connected to the TV, and cut off the TV's sound at every press.
        view.isSoundEffectsEnabled = false
        view.setOnClickListener {
            tap(it)
            onTap()
        }
    }

    private fun asButton(view: View) {
        view.accessibilityDelegate = object : View.AccessibilityDelegate() {
            override fun onInitializeAccessibilityNodeInfo(host: View, info: android.view.accessibility.AccessibilityNodeInfo) {
                super.onInitializeAccessibilityNodeInfo(host, info)
                info.className = "android.widget.Button"
            }
        }
    }

    fun shape(color: Int, radius: Int, edge: Int? = null) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radius).toFloat()
        edge?.let { setStroke(dp(1), it) }
    }

    fun ripple(content: Drawable?, mask: Drawable?, color: Int) =
        RippleDrawable(ColorStateList.valueOf(color and 0x00FFFFFF or 0x44000000), content, mask)

    fun gap(height: Int) = View(context).apply { layoutParams = LinearLayout.LayoutParams(1, dp(height)) }

    fun sky() = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(look.sky, look.ground))

    companion object {
        val BOLD: Typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }
}

/** Adds [view] across the whole width, [space] dp below the one before it. */
fun LinearLayout.put(view: View, space: Int = 0) = addView(view, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
    topMargin = (space * resources.displayMetrics.density).toInt()
})

/** The biscuit, with rings going out while it is looking for something. */
class BiscuitView(private val kit: Kit) : View(kit.context) {
    private val biscuit = kit.context.getDrawable(R.drawable.biscuit)!!
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = kit.dp(2).toFloat(); color = kit.look.accent }
    private var phase = 0f
    private val waves = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 2400
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener { phase = it.animatedValue as Float; invalidate() }
    }

    var searching = false
        set(value) {
            field = value
            run()
        }

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    private fun run() {
        if (searching && isAttachedToWindow) { if (!waves.isStarted) waves.start() } else waves.cancel()
        invalidate()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        run()
    }

    override fun onDetachedFromWindow() {
        waves.cancel()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        val x = width / 2f
        val y = height / 2f
        val most = minOf(x, y) - ring.strokeWidth
        val inner = most * 0.6f
        if (searching) for (i in 0..2) {
            val far = (phase + i / 3f) % 1f
            ring.alpha = ((1 - far) * 200).toInt()
            canvas.drawCircle(x, y, inner * 0.9f + (most - inner * 0.9f) * far, ring)
        }
        biscuit.setBounds((x - inner).toInt(), (y - inner).toInt(), (x + inner).toInt(), (y + inner).toInt())
        biscuit.draw(canvas)
    }
}
