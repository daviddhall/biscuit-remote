package io.github.daviddhall.biscuit

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.LinearLayout
import android.widget.Switch
import android.widget.Toast

/** Everything that isn't the remote or the setup: the list of TVs, settings and help. */
class Pages(private val app: App) {

    private val kit = app.kit
    private val look = kit.look

    fun tvs() = app.show(Page(kit.page("Your TVs", app::home, kit.primary("Add a TV") { Setup(app, leave = ::tvs).start() }) {
        app.store.tvs.forEach { tv ->
            put(kit.row().apply {
                val inUse = tv.id == app.store.tv?.id
                addView(kit.item(tv.name, tv.brand, R.drawable.ic_tv, inUse, end = if (inUse) R.drawable.ic_check else null) {
                    app.store.use(tv)
                    app.home()
                }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
                addView(kit.icon(R.drawable.ic_edit, "Change ${tv.name}", look.dim) { edit(tv) },
                    LinearLayout.LayoutParams(kit.dp(48), kit.dp(48)).apply { marginStart = kit.dp(6) })
            }, 10)
        }
    }, app::home))

    private fun edit(tv: Tv) {
        val setup = Setup(app, tv, leave = { edit(tv) })
        val field = setup.field("Name").apply {
            setText(tv.name)
            setSelection(text.length)
        }
        val save = kit.primary("Save the new name") {
            app.store.save(tv.copy(name = field.text.toString().trim().ifEmpty { tv.name }))
            tvs()
        }
        // Nothing to save until the name is different.
        save.visibility = View.INVISIBLE
        with(setup) { field.onChange { save.visibility = if (it.trim() in listOf("", tv.name)) View.INVISIBLE else View.VISIBLE } }
        app.show(Page(kit.page("Change this TV", ::tvs, save) {
            put(kit.label("Name", 14f, look.dim, true))
            put(field, 6)
            put(kit.item("Try other codes", "On the remote itself, with all its buttons") { others(tv) { edit(tv) } }, 24)
            put(kit.item("Pick another brand", "The name stays") { setup.start() }, 10)
            put(barItem(tv) { edit(tv) }, 10)
            put(reportItem(tv), 10)
            put(kit.item("Remove this TV", color = look.hot) { remove(tv) }, 28)
        }, ::tvs))
    }

    /** Flips through the codes on the remote. With only one set for this TV, what's left is another brand. */
    fun others(tv: Tv, back: () -> Unit) =
        app.library.others(tv).let { if (it.size > 1 && tv.tested) app.tryCodes(it, false) else Setup(app, tv, leave = back).start() }

    /** Leads to the soundbar of [tv], or to adding one. */
    private fun barItem(tv: Tv, back: () -> Unit) = tv.bar.let { bar ->
        if (bar == null) kit.item("Add a soundbar or receiver", "The volume buttons then work that, not the TV", R.drawable.ic_speaker) { Setup(app, barFor = tv, leave = back).start() }
        else kit.item("Soundbar", bar.brand + if (bar.tested) "" else ", not tested yet", R.drawable.ic_speaker) { bar(tv, bar, back) }
    }

    private fun bar(tv: Tv, bar: Bar, back: () -> Unit): Unit = app.show(Page(kit.page("Soundbar", back) {
        put(kit.label("${tv.name}: ${bar.brand}", 17f, bold = true))
        put(kit.label((if (bar.tested) "" else "Not tested yet. ") + "Volume and mute go to the soundbar. All other buttons go to the TV.", 16f, look.dim), 2)
        val setup = Setup(app, barFor = tv, leave = { bar(tv, bar, back) })
        val others = app.library.otherBars(tv)
        if (bar.tested && others.size > 1) put(kit.item("Try other codes", "On the remote itself, with all its buttons") { app.tryCodes(others, true) }, 24)
        if (!bar.tested) put(kit.item("Test it now", "One button shows if its codes are right") { setup.start() }, 24)
        put(kit.item("Pick another brand") { setup.startOver() }, 10)
        put(reportItem(tv, true), 10)
        put(kit.item("Remove the soundbar", "Volume and mute go back to the TV", color = look.hot, end = null) {
            app.store.save(tv.copy(bar = null))
            app.home()
        }, 28)
    }, back))

    /** Leads to the form about [tv], or about its soundbar. */
    fun reportItem(tv: Tv, bar: Boolean = false) =
        kit.item("Tell me if it works", "Opens a short form in your browser, with the brand and your phone\u2019s model filled in") { report(tv, bar) }

    private fun report(tv: Tv, bar: Boolean) {
        val library = app.library
        val sound = tv.bar?.takeIf { bar }
        val kind = if (sound != null) Report.BAR else if (library.hotels.any { it.name == library.origin(tv).first }) Report.HOTEL else Report.TV
        val all = if (sound != null) library.otherBars(tv).mapNotNull { it.bar?.codes } else library.others(tv).map { it.codes }
        val version = kit.context.packageManager.getPackageInfo(kit.context.packageName, 0).versionName
        val link = Report.link(kind, sound?.brand ?: tv.brand, sound?.codes ?: tv.codes, all,
            "${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE}", version, app.status.firmware)
        try {
            kit.context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(link)))
        } catch (e: ActivityNotFoundException) {
            Toast.makeText(kit.context, "There\u2019s no browser on this phone.", Toast.LENGTH_SHORT).show()
        }
    }

    private fun remove(tv: Tv) = app.show(Page(kit.page("Remove this TV?", { edit(tv) }, kit.column().apply {
        put(kit.primary("Keep it") { edit(tv) })
        put(kit.secondary("Remove ${tv.name}") {
            app.store.remove(tv)
            if (app.store.tvs.isEmpty()) app.home() else tvs()
        }, 8)
    }) {
        put(kit.label("${tv.name} disappears from your list. You can set it up again at any time.", 17f, look.dim))
    }, { edit(tv) }))

    fun settings() {
        val puck = kit.label("", 17f, bold = true)
        val note = kit.label("", 15f, look.dim)
        val fix = kit.primary("") { app.fix() }
        val blink = kit.item("Light it up", "A green light on top shows which puck you\u2019re using", end = null) { app.blink() }
        val another = kit.item("Switch to another puck", "You keep this one until you\u2019ve found the other") { Setup(app, leave = ::settings).anotherPuck() }
        app.show(Page(kit.page("Settings", app::home) {
            put(section("Your puck"))
            put(puck, 6)
            put(note, 2)
            put(fix, 12)
            put(blink, 14)
            put(another, 8)

            app.store.tv?.let { tv ->
                put(section("Your TV"), 26)
                put(kit.item("Some buttons don\u2019t work", "Try other codes for ${tv.name}", R.drawable.ic_tv) { others(tv, ::settings) }, 8)
                put(barItem(tv, ::settings), 8)
            }

            put(section("Look"), 26)
            put(kit.row().apply {
                Look.ALL.forEachIndexed { i, it ->
                    addView(swatch(it), LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { if (i > 0) marginStart = kit.dp(10) })
                }
            }, 8)

            put(section("Buttons"), 26)
            put(toggle("Phone\u2019s volume buttons", "Change the volume while Biscuit is open", app.store.sideButtons) { app.store.sideButtons = it }, 8)
            put(toggle("Vibrate", "A small buzz on every press", app.store.buzz) { app.store.buzz = it }, 8)
            put(toggle("Keep the screen on", "Turns off after 10 minutes without a press", app.store.stayOn) {
                app.store.stayOn = it
                app.settingsChanged()
            }, 8)

            put(section("Help"), 26)
            put(kit.item("The TV isn\u2019t reacting") { help() }, 8)
            put(kit.item("About Biscuit Remote") { about() }, 8)
        }, app::home) { now ->
            puck.text = when {
                now.problem != null -> now.problem.title
                now.ready -> "Connected"
                now.busy -> "Connecting"
                else -> "Not connected"
            }
            blink.visibility = if (now.hasPuck) View.VISIBLE else View.GONE
            another.visibility = blink.visibility
            fix.text = now.problem?.button
            fix.visibility = if (now.problem == null) View.GONE else View.VISIBLE
            note.text = when {
                now.problem != null -> now.problem.help
                now.battery != null -> "Battery ${now.battery}%" + if (now.batteryLow) ", change it soon" else ""
                else -> "It connects when you press a button"
            }
        })
    }

    private fun section(name: String) = kit.label(name, 14f, look.dim, true).apply { isAccessibilityHeading = true }

    private fun card() = kit.column().apply {
        background = kit.shape(look.key, 18, look.edge)
        setPadding(kit.dp(16), kit.dp(12), kit.dp(16), kit.dp(12))
    }

    /** A look, shown in its own colours. */
    private fun swatch(it: Look) = kit.column().apply {
        val own = Kit(kit.context, it) { app.store.buzz }
        gravity = Gravity.CENTER
        background = kit.ripple(own.shape(it.ground, 18, if (it === look) look.accent else it.edge), null, it.accent)
        setPadding(kit.dp(4), kit.dp(14), kit.dp(4), kit.dp(10))
        // A tick, because a coloured edge alone is easy to miss.
        addView((if (it === look) own.picture(R.drawable.ic_check, it.onAccent) else View(kit.context)).apply {
            background = own.shape(it.accent, 15)
            setPadding(kit.dp(5), kit.dp(5), kit.dp(5), kit.dp(5))
        }, kit.dp(30), kit.dp(30))
        put(own.label(it.name, 13f, bold = it === look).apply { gravity = Gravity.CENTER }, 8)
        contentDescription = it.name + if (it === look) ", in use" else ""
        kit.press(this) {
            app.useLook(it)
            Pages(app).settings()
        }
    }

    private fun toggle(title: String, note: String, on: Boolean, change: (Boolean) -> Unit) = card().apply {
        val switch = Switch(kit.context).apply {
            isChecked = on
            isClickable = false
            isFocusable = false
            background = null
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            val states = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
            thumbTintList = ColorStateList(states, intArrayOf(look.accent, look.dim))
            trackTintList = ColorStateList(states, intArrayOf(look.accent, look.dim))
        }
        fun speak() { stateDescription = if (switch.isChecked) "On" else "Off" }
        speak()
        put(kit.row().apply {
            addView(kit.column().apply {
                put(kit.label(title, 17f, bold = true))
                put(kit.label(note, 14f, look.dim))
            }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            addView(switch)
        })
        kit.press(this) {
            switch.isChecked = !switch.isChecked
            speak()
            change(switch.isChecked)
        }
    }

    private fun help(): Unit = app.show(Page(kit.page("The TV isn\u2019t reacting", ::settings,
        app.store.tv?.let { tv -> kit.primary("Try other codes") { others(tv, ::help) } }) {
        put(kit.label("Check these first. If only some buttons work, try other codes.", 16f, look.dim))
        Setup(app).tips(this)
        app.store.tv?.let { put(reportItem(it), 24) }
    }, ::settings))

    private fun about() = app.show(Page(kit.page("About Biscuit Remote", ::settings) {
        addView(BiscuitView(kit), LinearLayout.LayoutParams(kit.dp(120), kit.dp(120)).apply { gravity = Gravity.CENTER_HORIZONTAL })
        val version = kit.context.packageManager.getPackageInfo(kit.context.packageName, 0).versionName
        put(kit.label("Version $version" + (app.status.firmware?.let { ", puck firmware $it" } ?: ""), 15f, look.dim).apply { gravity = Gravity.CENTER }, 4)
        put(kit.label("Biscuit Remote is an independent remote for the PUCK 2 infrared puck. It isn\u2019t made or supported by SmashToast, the company behind PUCK.", 16f), 20)
        put(kit.label("It works without internet, has no account, and collects nothing.", 16f), 12)
        put(kit.label("Codes: collected by the people of Flipper-IRDB. Icons: Google Material (Apache 2.0). Brand names belong to their owners and only say what a code is for.", 14f, look.dim), 12)
        put(kit.item("Technical log", "For finding out why something fails") { log() }, 20)
    }, ::settings))

    private fun log() = app.show(Page(kit.page("Technical log", ::about, kit.primary("Copy") { copyLog() }) {
        put(kit.label(app.log.joinToString("\n").ifEmpty { "Nothing yet." }, 12f, look.dim).apply {
            typeface = Typeface.MONOSPACE
            setTextIsSelectable(true)
        })
    }, ::about))

    private fun copyLog() {
        kit.context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Biscuit log", app.log.joinToString("\n")))
        // Newer versions of Android show that by themselves.
        if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.S_V2) Toast.makeText(kit.context, "Copied", Toast.LENGTH_SHORT).show()
    }
}
