package io.github.daviddhall.biscuit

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
 * With [barFor] it sets up the soundbar or receiver of that TV instead, new or again.
 */
class Setup(private val app: App, private val replacing: Tv? = null, private val barFor: Tv? = null, private val leave: () -> Unit = app::home) {

    private val kit = app.kit
    private val look = kit.look

    /** What is being set up, in words. */
    private val thing = if (barFor == null) "TV" else "soundbar"

    private var sawPuck = false
    private var noPuck = false

    /** Skips finding the puck when there already is one. */
    fun start() = if (app.status.hasPuck) afterPuck() else puck()

    /** For another brand, also when the soundbar still has to be tested. */
    fun startOver() {
        again = true
        start()
    }

    private var again = false

    /** A soundbar that was saved without testing only needs its test. */
    private fun afterPuck() {
        val bar = barFor?.bar
        if (bar == null || bar.tested || again) return brands()
        val (maker, families) = app.library.barOrigin(bar)
        test(maker, families, "Home", leave)
    }

    fun welcome() {
        app.show(Page(kit.page(null, null, centred = true, footer = kit.primary("Get started") { puck() }) {
            addView(BiscuitView(kit), LinearLayout.LayoutParams(kit.dp(190), kit.dp(190)))
            put(centred(kit.heading("Biscuit Remote", 34f)))
            put(centred(kit.label("Your phone, now a TV remote", 18f)), 4)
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

    /** Just the puck, no TV: for finding one later, or a different one. */
    fun anotherPuck() {
        app.findPuck()
        puck(only = true)
    }

    private fun puck(only: Boolean = false) {
        sawPuck = true
        val biscuit = BiscuitView(kit)
        val title = centred(kit.heading("", 26f)).apply { accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE }
        val text = centred(kit.label("", 17f, look.dim))
        var act = { }
        var actOther = { }
        val button = kit.primary("") { act() }
        val other = kit.secondary("") { actOther() }
        val away = { app.stopFinding(); leave() }
        val on = {
            app.stopFinding()
            val untested = app.store.tv?.takeIf { only && !it.tested }
            if (untested != null) Setup(app, untested).testNow() else if (only) leave() else afterPuck()
        }
        val again = kit.quiet("Light it again") { app.blink() }
        val skip = kit.quiet("I don\u2019t have my puck with me") {
            noPuck = true
            on()
        }
        val footer = kit.column().apply {
            put(button)
            put(other, 8)
            put(again)
            if (!only) put(skip)
        }
        fun say(heading: String, body: String, first: Pair<String, () -> Unit>?, second: Pair<String, () -> Unit>? = null) {
            title.text = heading
            text.text = body
            button.text = first?.first
            act = first?.second ?: { }
            button.visibility = if (first == null) View.GONE else View.VISIBLE
            other.text = second?.first
            actOther = second?.second ?: { }
            other.visibility = if (second == null) View.GONE else View.VISIBLE
        }
        val another = kit.quiet("Look for another one") { app.rejectPuck() }
        footer.put(another)
        // People first need to know where to look, and only then does the light come on.
        var lit = false
        lateinit var draw: (Status) -> Unit
        app.show(Page(kit.page(if (only) "Your puck" else step(1, "Your puck"), away, footer, true) {
            addView(biscuit, LinearLayout.LayoutParams(kit.dp(200), kit.dp(200)))
            put(title, 12)
            put(text, 8)
        }, away) { draw(it) }.also { draw = { now ->
            val problem = now.problem?.takeIf { it != Problem.NO_PUCK }
            val met = now.finding && now.ready
            val keepOld = if (now.hasPuck && only) "Keep the puck I have" to away else null
            biscuit.searching = now.finding && now.busy
            if (!met) lit = false
            again.visibility = if (met && lit) View.VISIBLE else View.GONE
            another.visibility = if (met && !lit || keepOld != null && problem == Problem.WONT_CONNECT) View.VISIBLE else View.GONE
            skip.visibility = if (now.hasPuck || met) View.GONE else View.VISIBLE
            when {
                problem == Problem.WONT_CONNECT -> say(problem.title, problem.help, problem.button to app::connect,
                    keepOld ?: ("Look for another one" to app::rejectPuck))
                problem == Problem.NO_PERMISSION_SETTINGS || problem == Problem.BLUETOOTH_OFF -> say(problem.title, problem.help, problem.button to app::fix, keepOld)
                problem != null && (now.finding || !now.hasPuck) -> say(problem.title, problem.help, problem.button to app::findPuck, keepOld)
                met && !lit -> say("Look at your puck", "There\u2019s a small green light on top. Tap the button below and see if it comes on.",
                    "Light it up" to {
                        lit = true
                        app.blink()
                        draw(app.status)
                    })
                met -> {
                    val battery = now.battery?.let { if (now.batteryLow) " Its battery is low ($it%), so change it soon." else " Its battery is at $it%." } ?: ""
                    say("Did the green light come on?", "It\u2019s on top of the puck and stays on for a few seconds.$battery",
                        "Yes, use this one" to { app.keepPuck(); on() }, "No, look for another" to app::rejectPuck)
                }
                now.finding && now.state == PuckLink.State.CONNECTING ->
                    say("Found one", "Connecting to it. That can take a few tries, up to half a minute.", null, keepOld)
                now.finding -> say(if (now.hasPuck) "Looking for another puck" else "Looking for your puck",
                    "Hold your phone near the one you want.", null, keepOld)
                now.hasPuck && only -> say("You still have your own puck", "Biscuit stopped looking for another one.", "Look for another" to app::findPuck, keepOld)
                now.hasPuck -> say("You have a puck", "On to the $thing.", "Next" to on, "Look for another puck" to app::findPuck)
                else -> say(if (barFor == null) "Let\u2019s find your puck" else "First, your puck",
                    (if (barFor == null) "" else "It sends the buttons to your soundbar too. ") + "Put it next to your phone. If Android asks about nearby devices, tap Allow.", "Find my puck" to app::findPuck)
            }
        } })
    }

    // --- 2: the TV ---

    fun brands() {
        val list = kit.column()
        fun fill(search: String) {
            list.removeAllViews()
            val all = if (barFor == null) app.library.brands else app.library.barBrands
            val found = all.filter { it.name.contains(search, ignoreCase = true) }
                .sortedByDescending { it.name.startsWith(search, ignoreCase = true) }
            fun add(maker: Maker) = list.put(kit.item(maker.name) { test(maker.name, maker.families, "Home") }, 8)
            if (search.isEmpty()) {
                if (barFor == null) list.put(kit.item("I\u2019m in a hotel", "Try this first. Hotel TVs often need special codes.", R.drawable.ic_hotel) { hotels() }, 4)
                list.put(kit.label("Popular", 14f, look.dim, true), 20)
                (if (barFor == null) POPULAR else POPULAR_BARS).mapNotNull { name -> all.find { it.name == name } }.forEach(::add)
                list.put(kit.label("All brands", 14f, look.dim, true), 20)
            }
            val hotels = if (search.isEmpty() || barFor != null) emptyList() else app.library.hotels.filter { it.name.contains(search, ignoreCase = true) }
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
        app.show(Page(kit.page(step(2, if (barFor == null) "Your TV" else "Your soundbar"), back) {
            if (barFor == null) put(kit.label("What does it say on the front of the TV?", 17f)) else {
                put(kit.label("Which brand is the soundbar or receiver?", 17f, bold = true))
                if (barFor.bar == null && !noPuck) put(kit.label("Try Volume up on the remote first. Many soundbars on an HDMI cable follow the TV. If yours gets louder, you don\u2019t need this.", 16f, look.dim), 6)
                put(kit.label("This is new: nobody has tried it on a real soundbar yet.", 16f, look.dim), 6)
            }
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

    private fun common() = test(null, if (barFor == null) app.library.common else app.library.barCommon, "Home")

    // --- 3: which code works ---

    /** The test that was skipped when this TV was saved without the puck. */
    private fun testNow() {
        val (maker, families) = app.library.origin(replacing!!)
        test(maker, families, "Home", app::home)
    }

    /**
     * One tap per try, until the TV or soundbar reacts. If other buttons turn out not to work, Help offers the sets after this one.
     */
    private fun test(maker: String?, families: List<Family>, place: String, back: () -> Unit = ::brands) {
        val tries = if (barFor == null) Search(families, replacing?.codes, replacing?.tested ?: true)
            else Search(families, barFor.bar?.codes, barFor.bar?.tested ?: true, bar = true)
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
        val unsure = kit.quiet("Save without testing") { name(tries.family, maker, place, tested = false) }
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
                tries.number == 1 -> if (barFor == null) "Turn the TV on, then press this" else "Play something, then press this"
                else -> "Now try this one"
            }
            text.text = when {
                problem != null -> problem.help
                connecting -> "Connecting to your puck first."
                failed -> "That one may not have reached the $thing. Please press it again."
                sent -> if (barFor != null) "Not sure? Press it a few more times." else if (check.button == "volup") "Look for the volume bar on the TV. Not sure? Press again." else "Not sure? Press it again."
                pressed -> ""
                tries.number == 1 -> "Put the puck where it can see the $thing."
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
            if (now.problem == Problem.NO_PUCK) puck() else if (now.problem != null) app.fix() else if (!pressed) {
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
        app.show(Page(kit.page(step(3, if (barFor == null) maker ?: "Common codes" else maker?.let { "$it soundbar" } ?: "Soundbar codes"), back, footer, true) {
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
        put(kit.heading("The $thing didn\u2019t react", 26f))
        put(kit.label("That\u2019s usually one of these:", 17f, look.dim), 8)
        tips(this)
    }, ::brands))

    /** Shared with the help screen. */
    fun tips(into: LinearLayout) = with(into) {
        val battery = app.status.battery

        listOf(
            "The $thing is off" to "Turn it on with its own button first.",
            "Something is in the way" to "The puck\u2019s light can\u2019t get through furniture or cabinet doors. Put it in view of the $thing.",
            "It\u2019s too far away" to "Try it within 10 feet (3 meters), then move it back.",
            "The puck\u2019s battery is weak" to when {
                battery == null -> "It may still connect, but its light can be too weak for the $thing."
                app.status.batteryLow -> "It\u2019s at $battery%, so change it first."
                else -> "It\u2019s at $battery%, so that\u2019s probably not it."
            },
            if (barFor == null) "The TV doesn\u2019t listen to infrared" to "Some Fire TV and Apple TV remotes use Bluetooth. For those, pick the brand of the TV itself."
            else "It doesn\u2019t listen to infrared" to "Some soundbars only listen to Bluetooth or to the TV. If its own remote works from behind a pillow, it\u2019s one of those.",
        ).forEach { (title, text) ->
            put(kit.label(title, 17f, bold = true), 18)
            put(kit.label(text, 16f, look.dim), 2)
        }
    }

    // --- 4: the name ---

    private fun name(family: Family, maker: String?, place: String, tested: Boolean = true) {
        if (barFor != null) {
            val tv = barFor.copy(bar = Bar(maker ?: family.brand ?: "Soundbar", family.codes, tested))
            app.store.save(tv)
            app.store.use(tv)
            return barFinished(tv.bar!!)
        }
        val brand = maker ?: family.brand ?: "TV"
        if (replacing != null) {
            val better = replacing.copy(brand = brand, codes = family.codes, tested = tested, settled = false)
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
            val tv = Tv(System.currentTimeMillis(), field.text.toString().trim().ifEmpty { choices.first() }, brand, family.codes, tested)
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
        put(centred(kit.heading(if (tv.tested) "${tv.name} is ready" else "${tv.name} is saved, but not tested yet", 28f)))
        if (!tv.tested) {
            val next = if (app.status.hasPuck) "If the buttons do nothing, go to Settings, then \u201cThe TV isn\u2019t reacting\u201d."
                else "Once you\u2019ve found your puck, one button shows if they\u2019re right."
            put(centred(kit.label("Its codes are a best guess. $next", 17f, look.dim)), 8)
        }
        lines(
            R.drawable.ic_volume to "Your phone\u2019s volume buttons change the TV\u2019s volume while Biscuit is open.",
            R.drawable.ic_settings to "Do some buttons do nothing? Tap \u201cTry other codes\u201d at the bottom of the remote.",
            R.drawable.ic_tv to "Tap the TV\u2019s name at the top to add another TV or switch.",
        )
        if (tv.tested) put(Pages(app).reportItem(tv), 28)
    }, { app.home() }))

    private fun barFinished(bar: Bar) = app.show(Page(kit.page(null, null, kit.primary("Open the remote") { app.home() }, true) {
        addView(BiscuitView(kit), LinearLayout.LayoutParams(kit.dp(150), kit.dp(150)))
        put(centred(kit.heading(if (bar.tested) "Your soundbar is ready" else "Your soundbar is saved, but not tested yet", 28f)))
        if (!bar.tested) put(centred(kit.label("Its codes are a best guess. If the volume does nothing, go to Settings, then \u201cSoundbar\u201d.", 17f, look.dim)), 8)
        lines(
            R.drawable.ic_volume to "Volume and mute now go to the soundbar. All other buttons still go to the TV.",
            R.drawable.ic_speaker to "Tap this at the top of the remote for the soundbar\u2019s own power, input and bass.",
            R.drawable.ic_settings to "Do some buttons do nothing? Another code may fit better: Settings, \u201cSoundbar\u201d.",
        )
        app.store.tv?.takeIf { bar.tested && it.bar == bar }?.let { put(Pages(app).reportItem(it, true), 28) }
    }, { app.home() }))

    // --- pieces ---

    private fun LinearLayout.lines(vararg lines: Pair<Int, String>) = lines.forEach { (icon, text) ->
        put(kit.row().apply {
            addView(kit.picture(icon, look.accent), LinearLayout.LayoutParams(kit.dp(24), kit.dp(24)).apply { marginEnd = kit.dp(14) })
            addView(kit.label(text, 16f), LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        }, 16)
    }

    private fun step(number: Int, name: String) = if (replacing == null && barFor == null) "$number of 3: $name" else name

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
        val POPULAR_BARS = listOf("Samsung", "Sony", "LG", "Bose", "Vizio", "JBL", "Yamaha", "Sonos", "Denon")
    }
}
