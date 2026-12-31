package io.github.daviddhall.biscuit

import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/** The remote itself. It only draws and reports taps; [Actions] decides what they do. */
class RemoteScreen(private val kit: Kit, private val tv: Tv, private val actions: Actions, private val trying: Trying? = null, private val offer: Boolean = false) {

    /** Trying code set [at] of [count] with all the buttons, before keeping one. */
    class Trying(val at: Int, val count: Int, val now: Boolean, val bar: Boolean, val panel: Panel?, val go: (Int) -> Unit, val stop: () -> Unit, val keep: () -> Unit)

    interface Actions {
        fun onKey(id: String, spoken: String)

        /** Called while a key is held down. Returns how long to wait before the next call. */
        fun onHold(id: String, spoken: String): Long

        /** A key this TV, or its soundbar, has no code for. */
        fun onMissing(id: String, spoken: String)
        fun onTvs()
        fun onSettings()
        fun onFix()
        fun onAnotherPuck()
        fun onTryCodes()

        /** The user doesn't need other codes. */
        fun onSettled()
    }

    private val context = kit.context
    private val look = kit.look
    private val streaming = STREAMING.filter { it.first in tv.codes }.take(4)
    /** While codes are tried this row keeps its place even when it's empty, so the other keys stay where they are. */
    private val streamingRow = streaming.isNotEmpty() || trying != null
    private val beam = View(context)
    private val dot = View(context)
    private val status = kit.label("", 14f, look.dim).apply {
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
    }
    private val searching = ObjectAnimator.ofFloat(dot, View.ALPHA, 1f, 0.2f).apply {
        duration = 500
        repeatCount = ValueAnimator.INFINITE
        repeatMode = ValueAnimator.REVERSE
    }
    private val keys = Fitted()
    private val problem = FrameLayout(context)
    private var scale = 1f

    /** What fills the middle: the arrows, or something in their place. */
    enum class Panel { ARROWS, NUMBERS, BAR }
    var panel = trying?.panel ?: if (trying?.bar == true) Panel.BAR else Panel.ARROWS
        private set
    private var drawPanel = { }
    private var last = Status()

    /** The user closed the card about the current problem. The next press tries again, and may bring it back. */
    private var cardClosed = false

    /** A problem covers the keys. */
    val blocked get() = last.problem != null && !cardClosed

    init {
        if (trying != null) status.setTextColor(look.onAccent)
        // An endless animation keeps running, and keeps the whole screen in memory, unless it is stopped.
        dot.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) = Unit
            override fun onViewDetachedFromWindow(v: View) = searching.cancel()
        })
    }

    val root: View = build()

    fun showStatus(now: Status) {
        last = now
        if (now.problem == null) cardClosed = false
        val next = now.waiting?.let { ", then $it" } ?: ""
        status.text = when {
            now.problem != null -> if (cardClosed) "Press any button to try again" else "Not connected"
            now.state == PuckLink.State.SCANNING -> if (now.waiting == null) "Looking for your puck" else "Searching$next"
            now.state == PuckLink.State.CONNECTING -> "Connecting$next"
            now.ready && now.batteryLow -> "Ready. Puck battery is low: ${now.battery}%"
            now.ready -> if (trying?.now == true) "In use now" else "Ready"
            else -> "Press any button to connect"
        }
        dot.background = oval(if (now.problem != null) look.hot else if (now.ready) look.good else if (now.busy) look.accent else look.dim)
        if (now.busy) {
            if (!searching.isStarted) searching.start()
        } else {
            searching.cancel()
            dot.alpha = 1f
        }
        // Dimmed until a press can go out at once. Presses still count: the last one is kept.
        keys.animate().alpha(if (blocked) 0.12f else if (now.busy) 0.55f else 1f).setDuration(200).start()
        showProblem(if (blocked) now.problem else null)
    }

    /** Covers the keys, which can't work until this is solved. */
    private fun showProblem(what: Problem?) {
        problem.removeAllViews()
        problem.visibility = if (what == null) View.GONE else View.VISIBLE
        keys.importantForAccessibility =
            if (what == null) View.IMPORTANT_FOR_ACCESSIBILITY_AUTO else View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        if (what == null) return
        problem.addView(kit.column().apply {
            background = kit.shape(look.keyLit, 24, look.edge)
            setPadding(kit.dp(22), kit.dp(22), kit.dp(22), kit.dp(22))
            put(kit.heading(what.title, 21f))
            put(kit.label(what.help, 16f, look.dim), 8)
            put(kit.primary(what.button) { actions.onFix() }, 18)
            if (last.maybeAnotherPuck) put(kit.secondary("Use a different puck") { actions.onAnotherPuck() }, 8)
            put(kit.quiet("Not now") {
                cardClosed = true
                showStatus(last)
            }, 4)
        }, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.CENTER).apply { setMargins(kit.dp(20), 0, kit.dp(20), 0) })
    }

    /** A flash along the top edge, where the puck's light would leave the phone. */
    fun flash() {
        beam.animate().cancel()
        beam.alpha = 1f
        beam.animate().alpha(0f).setDuration(450).start()
    }

    // --- layout ---

    private fun build(): View {
        beam.background = GradientDrawable(
            GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(Color.TRANSPARENT, look.accent, Color.TRANSPARENT))
        beam.alpha = 0f
        // Swallows taps meant for the keys underneath.
        problem.isClickable = true
        return FrameLayout(context).apply {
            addView(kit.column().apply {
                if (trying == null) addView(header(), LinearLayout.LayoutParams(MATCH_PARENT, kit.dp(HEADER))) else put(tryingCard(trying))
                addView(FrameLayout(context).apply {
                    addView(keys, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
                    addView(problem, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
                }, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
                if (offer) addView(offerLine(), LinearLayout.LayoutParams(MATCH_PARENT, kit.dp(48)))
            })
            addView(beam, FrameLayout.LayoutParams(MATCH_PARENT, kit.dp(4), Gravity.TOP))
        }
    }

    private fun header() = kit.row().apply {
        setPadding(kit.dp(8), 0, kit.dp(8), 0)
        addView(kit.column().apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(kit.dp(12), 0, kit.dp(12), 0)
            background = kit.ripple(null, kit.shape(Color.WHITE, 16), look.accent)
            contentDescription = "${tv.name}. Change TV"
            kit.press(this) { actions.onTvs() }
            addView(kit.row().apply {
                addView(kit.label(tv.name, 19f, bold = true).apply {
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    setLineSpacing(0f, 1f)
                    maxWidth = kit.dp(if (tv.bar == null) 190 else 142)   // leaves room for the arrow on the narrowest phone
                }, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
                addView(kit.picture(R.drawable.key_down, look.dim), LinearLayout.LayoutParams(kit.dp(24), kit.dp(24)))
            })
            addView(kit.row().apply {
                addView(dot, LinearLayout.LayoutParams(kit.dp(8), kit.dp(8)).apply { marginEnd = kit.dp(7) })
                addView(status)
            })
        }, LinearLayout.LayoutParams(0, MATCH_PARENT, 1f))
        if (tv.bar != null) addView(kit.icon(R.drawable.ic_speaker, "Soundbar buttons", look.dim) {
            panel = if (panel == Panel.BAR) Panel.ARROWS else Panel.BAR
            drawPanel()
        }, kit.dp(48), kit.dp(48))
        addView(kit.icon(R.drawable.ic_settings, "Settings", look.dim) { actions.onSettings() }, kit.dp(48), kit.dp(48))
    }

    /** Takes the place of the header, in the look's strongest colour, so nobody takes this for the normal remote. */
    private fun tryingCard(it: Trying) = kit.column().apply {
        fun words(text: String, size: Float, bold: Boolean = false) = kit.label(text, size, look.onAccent, bold)
        background = kit.shape(look.accent, 22)
        setPadding(kit.dp(14), kit.dp(6), kit.dp(6), kit.dp(8))
        layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
        put(kit.row().apply {
            addView(kit.column().apply {
                addView(words("Trying ${if (it.bar) "soundbar" else "TV"} code ${it.at + 1} of ${it.count}", 17f, true).apply { isAccessibilityHeading = true })
                addView(words("Do the buttons work?", 14f))
            }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            addView(kit.icon(R.drawable.ic_close, "Stop without changing anything", look.onAccent) { it.stop() }, kit.dp(48), kit.dp(48))
        })
        put(kit.row().apply {
            // Round and round, so nobody gets stuck at the end.
            addView(kit.icon(R.drawable.key_left, "Code before this one", look.onAccent) { it.go((it.at + it.count - 1) % it.count) }, kit.dp(48), kit.dp(48))
            addView(kit.row().apply {
                gravity = Gravity.CENTER
                addView(dot, LinearLayout.LayoutParams(kit.dp(8), kit.dp(8)).apply { marginEnd = kit.dp(6) })
                addView(status)
            }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            addView(kit.icon(R.drawable.key_right, "Next code", look.onAccent) { it.go((it.at + 1) % it.count) }, kit.dp(48), kit.dp(48))
            addView(kit.secondary("Save") { it.keep() }.apply { minHeight = kit.dp(48) }, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginStart = kit.dp(4); marginEnd = kit.dp(8) })
        }, 2)
    }.let { card -> FrameLayout(context).apply { setPadding(kit.dp(10), kit.dp(4), kit.dp(10), kit.dp(6)); addView(card) } }

    /** Until the user says the buttons are fine. */
    private fun offerLine() = kit.row().apply {
        setPadding(kit.dp(12), 0, kit.dp(8), 0)
        addView(kit.quiet("Buttons wrong? Try other codes") { actions.onTryCodes() }.apply {
            minHeight = kit.dp(48)
            textSize = 14f
            maxLines = 2
            setTextColor(look.accent)
            setPadding(kit.dp(4), 0, kit.dp(4), 0)
        }, LinearLayout.LayoutParams(0, MATCH_PARENT, 1f))
        addView(kit.icon(R.drawable.ic_close, "The buttons are fine, hide this", look.dim) { actions.onSettled() }, kit.dp(48), kit.dp(48))
    }

    /** Sizes the keys to the space there is, whatever the phone's display size. Only a very low window has to scroll. */
    private inner class Fitted : ScrollView(context) {
        private var built = false

        init {
            isVerticalScrollBarEnabled = false
        }

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val density = resources.displayMetrics.density
            val fit = fitScale(MeasureSpec.getSize(widthMeasureSpec) / density, MeasureSpec.getSize(heightMeasureSpec) / density,
                streamingRow)
            if (fit != scale || !built) {
                built = true
                scale = fit
                removeAllViews()
                addView(keyColumn())
            }
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        }
    }

    /** All keys at the current [scale]. The heights and gaps here add up to [keysHeight]. */
    private fun keyColumn(): View = kit.column().apply {
        gravity = Gravity.CENTER_HORIZONTAL
        setPadding(kit.dp(SIDE), 0, kit.dp(SIDE), 0)
        val arrows = pad()
        val below = spread(
            key("back", R.drawable.key_back, "Back"),
            key("home", R.drawable.key_home, "Home"),
            key("menu", R.drawable.key_menu, "Menu"),
            key("info", R.drawable.key_info, "Info"),
        )
        val numbers = numbers()
        val bar = tv.bar?.let(::barKeys)
        val swap = face(R.drawable.key_numbers, look.text)
        val swapName = caption("Numbers")
        val powerName = caption("Power")
        val inputName = caption("Input")
        fun shown(on: Boolean) = if (on) View.VISIBLE else View.INVISIBLE
        drawPanel = {
            val home = panel == Panel.ARROWS
            arrows.visibility = shown(home)
            below.visibility = shown(home)
            numbers.visibility = shown(panel == Panel.NUMBERS)
            bar?.visibility = shown(panel == Panel.BAR)
            swap.setImageDrawable(kit.sized(if (home) R.drawable.key_numbers else R.drawable.key_arrows, size(26)))
            swap.contentDescription = if (home) "Show the numbers" else "Show the arrows"
            swapName.text = if (home) "Numbers" else "Arrows"
            // With the soundbar's own Power and Input below them, these need to say whose they are.
            powerName.text = if (panel == Panel.BAR) "TV power" else "Power"
            inputName.text = if (panel == Panel.BAR) "TV input" else "Input"
        }
        kit.press(swap) {
            panel = if (panel == Panel.ARROWS) Panel.NUMBERS else Panel.ARROWS
            drawPanel()
        }
        drawPanel()
        addView(spread(
            withCaption(wire(face(R.drawable.key_power, look.hot), "power", "Power", false), powerName),
            withCaption(wire(face(R.drawable.key_input, look.text), "input", "Input", false), inputName),
            key("guide", R.drawable.key_guide, "Guide"),
            withCaption(swap, swapName),
        ), line(TOP, KEY))
        // The numbers take the place of the arrows and the row below, so each is big enough to hit in the dark.
        addView(FrameLayout(context).apply {
            addView(arrows, FrameLayout.LayoutParams(size(PAD), size(PAD), Gravity.TOP or Gravity.CENTER_HORIZONTAL))
            addView(below, FrameLayout.LayoutParams(MATCH_PARENT, size(KEY), Gravity.BOTTOM))
            addView(numbers, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
            if (bar != null) addView(bar, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        }, line(GAP, PAD + GAP + KEY))
        addView(spread(
            rocker("Volume", "volup", "Volume up", "voldown", "Volume down"),
            kit.column().apply {
                addView(key("mute", R.drawable.key_mute, "Mute"))
                addView(View(context), LinearLayout.LayoutParams(1, 0, 1f))
                addView(key("playpause", R.drawable.key_play, "Play", spoken = "Play or pause"))
                layoutParams = LinearLayout.LayoutParams(WRAP_CONTENT, size(ROCKER))
            },
            rocker("Channel", "chup", "Channel up", "chdown", "Channel down"),
        ), line(GAP, ROCKER))
        if (streamingRow) addView(kit.row().apply {
            streaming.forEachIndexed { i, (id, name) ->
                addView(word(id, name, 13), LinearLayout.LayoutParams(0, MATCH_PARENT, 1f).apply { if (i > 0) marginStart = size(8) })
            }
        }, line(GAP, STREAM))
        addView(View(context), line(0, BOTTOM))
    }

    /** Arrows around a ring, OK in the middle. */
    private fun pad() = FrameLayout(context).apply {
        background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            gradientType = GradientDrawable.RADIAL_GRADIENT
            gradientRadius = size(PAD / 2).toFloat()
            colors = intArrayOf(look.keyLit, look.key)
            setStroke(kit.dp(1), look.edge)
        }
        val long = size(PAD / 2)
        val short = size(PAD * 32 / 100)
        fun arrow(id: String, image: Int, spoken: String, wide: Boolean, gravity: Int) {
            val view = picture(image, look.text, 42).apply { background = kit.ripple(null, block(size(32).toFloat()), look.accent) }
            addView(wire(view, id, spoken, true), FrameLayout.LayoutParams(if (wide) long else short, if (wide) short else long, gravity))
        }
        arrow("up", R.drawable.key_up, "Up", true, Gravity.TOP or Gravity.CENTER_HORIZONTAL)
        arrow("down", R.drawable.key_down, "Down", true, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL)
        arrow("left", R.drawable.key_left, "Left", false, Gravity.START or Gravity.CENTER_VERTICAL)
        arrow("right", R.drawable.key_right, "Right", false, Gravity.END or Gravity.CENTER_VERTICAL)
        val ok = text("OK", 21, look.onAccent).apply {
            background = kit.ripple(oval(look.accent), null, look.onAccent)
            elevation = size(6).toFloat()
        }
        addView(wire(ok, "ok", "OK", false), FrameLayout.LayoutParams(size(PAD * 35 / 100), size(PAD * 35 / 100), Gravity.CENTER))
    }

    /** Numbers for channels. Many TVs want OK after the number. */
    private fun numbers() = kit.column().apply {
        listOf(listOf("1", "2", "3"), listOf("4", "5", "6"), listOf("7", "8", "9"), listOf("left", "0", "ok")).forEachIndexed { r, names ->
            addView(kit.row().apply {
                names.forEachIndexed { i, name ->
                    val view = when (name) {
                        "left" -> if ("dash" in tv.codes) word("dash", "\u2013", 24, "Dash") else word("back", "Back", 17)
                        "ok" -> word("ok", "OK", 20, back = oval(look.accent).apply { shape = GradientDrawable.RECTANGLE; cornerRadius = size(28).toFloat() },
                            color = look.onAccent)
                        else -> word("digit$name", name, 24)
                    }
                    addView(view, LinearLayout.LayoutParams(0, MATCH_PARENT, 1f).apply { if (i > 0) marginStart = size(8) })
                }
            }, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f).apply { if (r > 0) topMargin = size(8) })
        }
    }

    /** The soundbar's own keys. Its volume and mute are where they always are. */
    private fun barKeys(bar: Bar) = kit.column().apply {
        addView(text(if (bar.brand == "Soundbar") bar.brand else "${bar.brand} soundbar", 15, look.dim), LinearLayout.LayoutParams(MATCH_PARENT, size(30)))
        listOf(
            listOf("power" to "Power", "input" to "Input"),
            listOf("mode" to "Sound mode", "bluetooth" to "Bluetooth"),
            listOf("bassdown" to "Bass \u2013", "bassup" to "Bass +"),
        ).forEachIndexed { r, keys ->
            addView(kit.row().apply {
                keys.forEachIndexed { i, (id, name) ->
                    val spoken = "Soundbar " + when (id) { "bassdown" -> "bass down"; "bassup" -> "bass up"; else -> name.lowercase().replace("bluetooth", "Bluetooth") }
                    addView(word(Tv.BAR + id, name, 17, spoken, color = if (id == "power") look.hot else look.text),
                        LinearLayout.LayoutParams(0, MATCH_PARENT, 1f).apply { if (i > 0) marginStart = size(8) })
                }
            }, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f).apply { if (r > 0) topMargin = size(8) })
        }
    }

    private fun rocker(name: String, upId: String, upSpoken: String, downId: String, downSpoken: String) = kit.column().apply {
        gravity = Gravity.CENTER_HORIZONTAL
        background = raised(size(33).toFloat())
        clipToOutline = true
        val half = LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f)
        fun end(id: String, image: Int, spoken: String) =
            wire(picture(image, look.text, 28).apply { background = kit.ripple(null, block(0f), look.accent) }, id, spoken, true)
        addView(end(upId, R.drawable.key_plus, upSpoken), half)
        addView(caption(name))
        addView(end(downId, R.drawable.key_minus, downSpoken), half)
        layoutParams = LinearLayout.LayoutParams(size(68), size(ROCKER))
    }

    private fun key(id: String, image: Int, name: String, spoken: String = name) =
        withCaption(wire(face(image, look.text), id, spoken, false), caption(name))

    private fun withCaption(view: View, caption: View) = kit.column().apply {
        gravity = Gravity.CENTER_HORIZONTAL
        addView(view, LinearLayout.LayoutParams(size(ROUND), size(ROUND)))
        addView(caption, LinearLayout.LayoutParams(WRAP_CONTENT, size(KEY - ROUND)))
        layoutParams = LinearLayout.LayoutParams(size(62), size(KEY))
    }

    private fun face(image: Int, color: Int) = picture(image, color, 26).apply {
        background = kit.ripple(raised(size(ROUND / 2).toFloat()), null, look.accent)
    }

    private fun word(
        id: String, name: String, textSize: Int, spoken: String = name,
        back: Drawable = raised(size(28).toFloat()), color: Int = look.text,
    ) = wire(text(name, textSize, color).apply { background = kit.ripple(back, null, look.accent) }, id, spoken, false)

    private fun spread(vararg views: View) = kit.row().apply {
        views.forEachIndexed { i, view ->
            if (i > 0) addView(View(context), LinearLayout.LayoutParams(0, 1, 1f))
            addView(view)
        }
    }

    private fun line(gap: Int, height: Int) = LinearLayout.LayoutParams(MATCH_PARENT, size(height)).apply { topMargin = size(gap) }

    // --- pieces ---

    /** Makes [view] a key. Holding a [repeats] key keeps sending it; Android ends the press if the finger slides off. */
    private fun <V : View> wire(view: V, id: String, spoken: String, repeats: Boolean): V {
        if (tv.code(id) == null) {
            view.alpha = 0.45f
            view.contentDescription = "$spoken, not in this code"
            kit.press(view) { actions.onMissing(id, spoken) }
            return view
        }
        view.contentDescription = spoken
        kit.press(view) { actions.onKey(id, spoken) }
        if (!repeats) return view
        val again = object : Runnable {
            override fun run() {
                if (view.isPressed && view.isAttachedToWindow) view.postDelayed(this, actions.onHold(id, spoken))
            }
        }
        // Android buzzes for every long press by itself, so tell it when the user doesn't want that.
        view.isHapticFeedbackEnabled = kit.buzzes
        view.setOnLongClickListener {
            view.removeCallbacks(again)
            // The first one is a press like any other: it connects if it must.
            actions.onKey(id, spoken)
            view.postDelayed(again, FIRST_REPEAT_MS)
            true
        }
        return view
    }

    private fun picture(image: Int, color: Int, size: Int) = ImageButton(context).apply {
        imageTintList = ColorStateList.valueOf(color)
        scaleType = ImageView.ScaleType.CENTER
        setImageDrawable(kit.sized(image, size(size)))
        setPadding(0, 0, 0, 0)
    }

    /** Text on the keys grows with the keys, not with the phone's font size, so it always fits. */
    private fun text(words: String, size: Int, color: Int) = TextView(context).apply {
        text = words
        setTextColor(color)
        setTextSize(TypedValue.COMPLEX_UNIT_PX, size(size).toFloat())
        typeface = Kit.BOLD
        gravity = Gravity.CENTER
        maxLines = 1
        includeFontPadding = false
    }

    private fun caption(words: String) = text(words, 13, look.dim).apply { importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }

    private fun oval(color: Int) = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(color)
    }

    private fun block(radius: Float) = GradientDrawable().apply {
        setColor(Color.WHITE)
        cornerRadius = radius
    }

    private fun raised(radius: Float): Drawable =
        GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(look.keyLit, look.key)).apply {
            cornerRadius = radius
            setStroke(kit.dp(1), look.edge)
        }

    /** Like [Kit.dp], for everything that grows and shrinks to fit the screen. */
    private fun size(value: Int) = (value * scale * context.resources.displayMetrics.density).toInt()

    companion object {
        const val HEADER = 56
        private const val SIDE = 20
        private const val TOP = 4
        private const val GAP = 8
        private const val BOTTOM = 14   // keeps thumbs off the phone's own Home button
        private const val ROUND = 54
        private const val KEY = 71
        private const val PAD = 190
        private const val ROCKER = 149
        private const val STREAM = 48
        private const val FIRST_REPEAT_MS = 250L
        private const val KEYS_WIDTH = 4 * 62 + 3 * 6
        private val STREAMING =
            listOf("netflix" to "Netflix", "prime" to "Prime", "youtube" to "YouTube", "disney" to "Disney+", "hulu" to "Hulu")

        fun keysHeight(streaming: Boolean) =
            TOP + KEY + GAP + PAD + GAP + KEY + GAP + ROCKER + BOTTOM + if (streaming) GAP + STREAM else 0

        /** How much to stretch or shrink the keys for a space of this many dp. Below 0.75 they get too small, so it scrolls. */
        fun fitScale(width: Float, height: Float, streaming: Boolean) =
            minOf(height / keysHeight(streaming), (width - 2 * SIDE) / KEYS_WIDTH, 1.25f).coerceAtLeast(0.75f)
    }
}
