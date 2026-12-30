package dev.diypuck.remote

import android.text.Editable
import android.text.InputFilter
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.LinearLayout

/**
 * Setting up: welcome, find the puck, pick the TV's brand, find the code that works, name the TV.
 * [replacing] is the TV being fixed, when someone looks for better codes for a TV they already have.
 * [leave] is where Back goes from the first screen.
 */
class Setup(private val app: App, private val replacing: Tv? = null, private val leave: () -> Unit = app::home) {

    private val kit = app.kit
    private val look = kit.look

    private var sawPuck = false
    private var noPuck = false

    /** Skips finding the puck when it's already there. */
    fun start() = if (app.status.ready) brands() else puck()

    fun welcome() {
        app.show(Page(kit.page(null, null, centred = true, footer = kit.primary("Get started") { puck() }) {
            addView(BiscuitView(kit), LinearLayout.LayoutParams(kit.dp(190), kit.dp(190)))
            put(centred(kit.heading("Biscuit", 38f)))
            put(centred(kit.label("A TV remote in your phone", 18f)), 4)
            put(kit.column().apply {
                background = kit.shape(look.key, 20, look.edge)
                setPadding(kit.dp(18), kit.dp(6), kit.dp(18), kit.dp(14))
                listOf("Find your puck", "Pick your TV", "Test one button").forEachIndexed { i, text ->
                    put(kit.row().apply {
                        addView(centred(kit.label("${i + 1}", 15f, look.onAccent, true)).apply { background = kit.shape(look.accent, 14) },
                            LinearLayout.LayoutParams(kit.dp(28), kit.dp(28)).apply { marginEnd = kit.dp(12) })
                        addView(kit.label(text, 16f))
                    }, 10)
                }
            }, 22)
            put(centred(kit.label("For the PUCK 2. Takes a minute.", 14f, look.dim)), 14)
        }, null))
    }

    // --- 1: the puck ---

    /** With [only], this is just about the puck: no TV follows. */
    fun puck(only: Boolean = false) {
        sawPuck = true
        val biscuit = BiscuitView(kit)
        val title = centred(kit.heading("", 26f)).apply { accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE }
        val text = centred(kit.label("", 17f, look.dim))
        var act = { }
        val button = kit.primary("") { act() }
        val skip = kit.quiet("I don\u2019t have my puck with me") {
            noPuck = true
            brands()
        }
        val other = kit.quiet("Use a different puck") { app.findAnotherPuck() }
        var greeted = false
        val footer = kit.column().apply {
            put(button)
            put(other, 4)
            if (!only) put(skip)
        }
        fun say(heading: String, body: String, press: String?, searching: Boolean, action: () -> Unit = {}) {
            title.text = heading
            text.text = body
            act = action
            button.text = press ?: ""
            button.visibility = if (press == null) View.INVISIBLE else View.VISIBLE
            biscuit.searching = searching
        }
        app.show(Page(kit.page(if (only) "Your puck" else step(1, "Your puck"), leave, footer, true) {
            addView(biscuit, LinearLayout.LayoutParams(kit.dp(200), kit.dp(200)))
            put(title, 12)
            put(text, 8)
        }, leave) { now ->
            other.visibility = if (now.maybeAnotherPuck) View.VISIBLE else View.GONE
            skip.visibility = if (now.ready) View.GONE else View.VISIBLE
            when {
                now.ready -> {
                    val battery = now.battery?.let { if (now.batteryLow) " Its battery is low ($it%), so change it soon." else " Its battery is at $it%." } ?: ""
                    say("Found it!", "Your puck\u2019s light is blinking to say hello.$battery", if (only) "Done" else "Next", false) { if (only) leave() else brands() }
                    if (!greeted) {
                        greeted = true
                        app.blink()
                    }
                }
                now.problem != null -> say(now.problem.title, now.problem.help, now.problem.button, false) { app.fix() }
                now.busy -> say("Looking for your puck", "Keep it close to your phone. This can take a few seconds.", null, true)
                else -> say("Let\u2019s find your puck",
                    "Put it next to your phone. If Android asks about nearby devices, tap Allow.", "Find my puck", false) { app.connect() }
            }
        })
    }

    // --- 2: the TV ---

    fun brands() {
        val list = kit.column()
        fun fill(search: String) {
            list.removeAllViews()
            val all = app.library.brands
            val found = all.filter { it.name.contains(search, ignoreCase = true) }
                .sortedByDescending { it.name.startsWith(search, ignoreCase = true) }
            fun add(maker: Maker) = list.put(kit.item(maker.name) { test(maker.name, maker.families, "Home") }, 8)
            if (search.isEmpty()) {
                list.put(kit.item("I\u2019m in a hotel", "Try this first. Hotel TVs often need special codes.", R.drawable.ic_hotel) { hotels() }, 4)
                list.put(kit.label("Popular", 14f, look.dim, true), 20)
                POPULAR.mapNotNull { name -> all.find { it.name == name } }.forEach(::add)
                list.put(kit.label("All brands", 14f, look.dim, true), 20)
            }
            val hotels = if (search.isEmpty()) emptyList() else app.library.hotels.filter { it.name.contains(search, ignoreCase = true) }
            hotels.forEach { list.put(kit.item(it.name, icon = R.drawable.ic_hotel) { test(it.name, it.families, "Hotel") }, 8) }
            found.forEach(::add)
            list.put(kit.label(if (found.isEmpty() && hotels.isEmpty()) "No brand called \u201c$search\u201d here." else "Not in the list?", 16f, look.dim), 20)
            list.put(kit.secondary("Try the most common codes") { common() }, 8)
        }
        val search = field("Search brands").apply {
            onChange { fill(it.trim()) }
            setCompoundDrawablesRelative(kit.sized(R.drawable.ic_search, kit.dp(22)).apply {
                setTint(look.dim)
                setBounds(0, 0, kit.dp(22), kit.dp(22))
            }, null, null, null)
            compoundDrawablePadding = kit.dp(10)
        }
        fill("")
        val back = { if (sawPuck) puck() else leave() }
        app.show(Page(kit.page(step(2, "Your TV"), back) {
            put(kit.label("What does it say on the front of the TV?", 17f))
            put(search, 12)
            put(list, 8)
        }, back))
    }

    private fun hotels() = app.show(Page(kit.page("Hotel TV", ::brands) {
        put(kit.label("Many hotels run the TV through a box of their own. If you see yours, try it first.", 16f, look.dim))
        app.library.hotels.forEach { put(kit.item(it.name) { test(it.name, it.families, "Hotel") }, 8) }
        put(kit.label("Not here, or it didn\u2019t work?", 16f, look.dim), 20)
        put(kit.secondary("Pick the TV\u2019s brand") { brands() }, 8)
        put(kit.secondary("Try the most common codes") { common() }, 8)
    }, ::brands))

    private fun common() = test(null, app.library.common, "Home")

    // --- 3: which code works ---

    /**
     * One tap per try, until the TV reacts. If other buttons turn out not to work, Help offers the sets after this one.
     */
    private fun test(maker: String?, families: List<Family>, place: String) {
        val tries = Search(families, replacing?.codes)
        val title = kit.heading("", 26f).apply {
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
            gravity = Gravity.CENTER_HORIZONTAL or Gravity.BOTTOM
            minLines = 2   // room for the longest words, so the button below never moves under the finger
        }
        val text = kit.label("", 17f, look.dim).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            minLines = 2
        }
        val count = centred(kit.label("", 14f, look.dim))
        val send = centred(kit.label("", 19f, look.onAccent, true)).apply {
            background = kit.ripple(kit.shape(look.accent, 80), null, look.onAccent)
            setPadding(kit.dp(14), 0, kit.dp(14), 0)
        }
        val yes = kit.primary("Yes") {}
        val no = kit.secondary("No") {}
        val answers = kit.row().apply {
            addView(no, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = kit.dp(12) })
            addView(yes, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        }
        val unsure = kit.quiet("Save without testing") { save(tries.family, maker, place) }
        val footer = kit.column().apply {
            put(answers)
            put(unsure)
        }
        // pressed: the button went down and we don't know yet if the code went out. sent: it did, so there's something to answer.
        var pressed = false
        var sent = false
        var failed = false
        lateinit var now: Status

        fun draw() {
            val check = tries.check
            val problem = now.problem
            // Once connected a press goes out too fast to be worth showing, which would only make the screen flicker.
            val connecting = pressed && !now.ready
            send.text = problem?.button ?: check.press
            send.contentDescription = problem?.button ?: "Send ${check.press}"
            title.text = when {
                problem != null -> problem.title
                connecting -> "Sending\u2026"
                sent -> check.question
                pressed -> "Sending\u2026"
                tries.number == 1 -> "Turn the TV on, then press this"
                else -> "Now try this one"
            }
            text.text = when {
                problem != null -> problem.help
                connecting -> "Connecting to your puck first."
                failed -> "That one didn\u2019t go out. Please press it again."
                sent -> if (check.button == "volup") "Look for the volume bar on the TV. Not sure? Press again." else "Not sure? Press it again."
                pressed -> ""
                tries.number == 1 -> "Put the puck where it can see the TV."
                else -> "It\u2019s normal to need a few tries."
            }
            count.text = if (tries.total == 1) "" else "Code ${tries.number} of ${tries.total}"
            answers.visibility = if (sent && !connecting && problem == null) View.VISIBLE else View.INVISIBLE
            unsure.visibility = if (problem != null || noPuck && !now.ready) View.VISIBLE else View.GONE
        }
        fun next() {
            pressed = false
            sent = false
            failed = false
            draw()
        }
        kit.press(send) {
            if (now.problem != null) app.fix() else if (!pressed) {
                val number = tries.number
                pressed = true
                failed = false
                draw()
                app.send(tries.check.press, tries.code) { wentOut ->
                    // An answer given meanwhile has moved on to another code.
                    if (pressed && number == tries.number) {
                        pressed = false
                        sent = sent || wentOut
                        failed = !wentOut
                        draw()
                    }
                }
            }
        }
        kit.press(yes) { name(tries.family, maker, place) }
        kit.press(no) { if (tries.next()) next() else nothingWorked(maker, families, place) }
        val back = { brands() }
        app.show(Page(kit.page(step(3, maker ?: "Common codes"), back, footer, true) {
            put(title)
            put(text, 8)
            addView(send, LinearLayout.LayoutParams(kit.dp(160), kit.dp(160)).apply { topMargin = kit.dp(24) })
            put(count, 14)
        }, back) {
            now = it
            if (it.problem != null) sent = false
            draw()
        })
    }

    private fun nothingWorked(maker: String?, families: List<Family>, place: String) = app.show(Page(kit.page(step(3, "No luck yet"), ::brands, kit.column().apply {
        put(kit.primary("Try again") { test(maker, families, place) })
        if (maker != null) put(kit.secondary("Try the most common codes") { common() }, 8)
        put(kit.quiet("Pick another brand") { brands() }, 4)
    }) {
        put(kit.heading("The TV didn\u2019t react", 26f))
        put(kit.label("That\u2019s usually one of these:", 17f, look.dim), 8)
        tips(this)
    }, ::brands))

    /** Shared with the help screen. */
    fun tips(into: LinearLayout) = with(into) {
        val battery = app.status.battery

        listOf(
            "The TV is off" to "Turn it on with its own button first.",
            "Something is in the way" to "The puck\u2019s light can\u2019t get through furniture or cabinet doors. Put it in view of the TV.",
            "It\u2019s too far away" to "Try it within 10 feet (3 meters), then move it back.",
            "The puck\u2019s battery is weak" to when {
                battery == null -> "It may still connect, but its light can be too weak for the TV."
                app.status.batteryLow -> "It\u2019s at $battery%, so change it first."
                else -> "It\u2019s at $battery%, so that\u2019s probably not it."
            },
            "The TV doesn\u2019t listen to infrared" to "Some Fire TV and Apple TV remotes use Bluetooth. For those, pick the brand of the TV itself.",
        ).forEach { (title, text) ->
            put(kit.label(title, 17f, bold = true), 18)
            put(kit.label(text, 16f, look.dim), 2)
        }
    }

    // --- 4: the name ---

    private fun save(family: Family, maker: String?, place: String) = name(family, maker, place)

    private fun name(family: Family, maker: String?, place: String) {
        val brand = maker ?: family.brand ?: "TV"
        if (replacing != null) {
            val better = replacing.copy(brand = brand, codes = family.codes)
            app.store.save(better)
            app.store.use(better)
            return app.home()
        }
        val taken = app.store.tvs.map { it.name }
        fun free(name: String) = if (name !in taken) name else generateSequence(2) { it + 1 }.map { "$name $it" }.first { it !in taken }
        val choices = (if (place == "Hotel") listOf("Hotel", "Living room", "Bedroom") else listOf("Living room", "Bedroom", "Hotel")).map(::free)
        val field = field("Name").apply {
            setText(choices.first())
            setSelection(text.length)
        }
        val chips = choices.map { name ->
            kit.secondary(name) {
                field.setText(name)
                field.setSelection(name.length)
            }.apply {
                textSize = 14f
                maxLines = 1
                setPadding(kit.dp(4), kit.dp(8), kit.dp(4), kit.dp(8))
            }
        }
        fun mark(name: String) = chips.forEachIndexed { i, chip ->
            chip.isSelected = choices[i] == name
            chip.background = kit.ripple(kit.shape(look.key, 27, if (chip.isSelected) look.accent else look.edge), null, look.accent)
        }
        mark(choices.first())
        field.onChange { mark(it.trim()) }
        val done = kit.primary("Save") {
            val tv = Tv(System.currentTimeMillis(), field.text.toString().trim().ifEmpty { choices.first() }, brand, family.codes)
            app.store.save(tv)
            app.store.use(tv)
            finished(tv)
        }
        app.show(Page(kit.page("Name this TV", ::brands, done) {
            put(kit.label("So you can tell your TVs apart.", 17f, look.dim))
            put(field, 14)
            put(kit.row().apply {
                chips.forEachIndexed { i, chip ->
                    addView(chip, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 4f + chip.text.length).apply { if (i > 0) marginStart = kit.dp(8) })
                }
            }, 12)
        }, ::brands))
    }

    private fun finished(tv: Tv) = app.show(Page(kit.page(null, null, kit.primary("Open the remote") { app.home() }, true) {
        addView(BiscuitView(kit), LinearLayout.LayoutParams(kit.dp(150), kit.dp(150)))
        put(centred(kit.heading("${tv.name} is ready", 28f)))
        listOf(
            R.drawable.ic_volume to "Your phone\u2019s volume buttons change the TV\u2019s volume while Biscuit is open.",
            R.drawable.key_arrows to "Hold an arrow or a volume button to keep going.",
            R.drawable.ic_tv to "Tap the TV\u2019s name at the top to add another TV or switch.",
        ).forEach { (icon, text) ->
            put(kit.row().apply {
                addView(kit.picture(icon, look.accent), LinearLayout.LayoutParams(kit.dp(24), kit.dp(24)).apply { marginEnd = kit.dp(14) })
                addView(kit.label(text, 16f), LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            }, 16)
        }
    }, { app.home() }))

    // --- pieces ---

    private fun step(number: Int, name: String) = if (replacing == null) "$number of 3: $name" else name

    private fun <V : android.widget.TextView> centred(view: V) = view.apply { gravity = Gravity.CENTER }

    fun field(hint: String) = EditText(kit.context).apply {
        this.hint = hint
        textSize = 17f
        setTextColor(look.text)
        setHintTextColor(look.dim)
        background = kit.shape(look.key, 18, look.edge)
        setPadding(kit.dp(16), kit.dp(12), kit.dp(16), kit.dp(12))
        minHeight = kit.dp(54)
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        imeOptions = EditorInfo.IME_ACTION_DONE
        filters = arrayOf(InputFilter.LengthFilter(24))
    }

    fun EditText.onChange(action: (String) -> Unit) = addTextChangedListener(object : TextWatcher {
        override fun beforeTextChanged(s: CharSequence, start: Int, count: Int, after: Int) = Unit
        override fun onTextChanged(s: CharSequence, start: Int, before: Int, count: Int) = action(s.toString())
        override fun afterTextChanged(s: Editable) = Unit
    })

    private companion object {
        val POPULAR = listOf("Samsung", "LG", "Sony", "TCL", "Hisense", "Vizio", "Roku TV", "Panasonic", "Philips")
    }
}
