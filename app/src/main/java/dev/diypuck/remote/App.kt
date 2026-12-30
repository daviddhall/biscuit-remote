package dev.diypuck.remote

import android.view.View

/** What the screens can ask of the app. [MainActivity] is the only one. */
interface App {
    val kit: Kit
    val store: Store
    val library: Library
    val status: Status

    fun show(page: Page)

    /** The remote, or the welcome screen before there is a TV. */
    fun home()

    /** Sends one press of a button. Connects first if it must. [done] hears whether it went out. */
    fun send(spoken: String, code: String, done: (Boolean) -> Unit = {})
    fun blink()

    /** Asks for whatever is missing (permission, Bluetooth) and connects. */
    fun connect()

    /** Does what the button on a problem says. */
    fun fix()

    /** Forgets this puck and looks for another. */
    fun findAnotherPuck()
    fun useLook(look: Look)
    fun settingsChanged()
    val log: List<String>
}

/** One screen. The app tells it when something changes on the way to the puck. */
class Page(
    val view: View,
    val onBack: (() -> Unit)?,
    val onSent: () -> Unit = {},
    val onStatus: (Status) -> Unit = {},
)

/** How things stand with the puck. */
data class Status(
    val state: PuckLink.State = PuckLink.State.OFF,
    val problem: Problem? = null,
    /** The button press that goes out as soon as the puck answers. */
    val waiting: String? = null,
    val battery: Int? = null,
    val firmware: String? = null,
) {
    val ready get() = state == PuckLink.State.READY
    val busy get() = state == PuckLink.State.SCANNING || state == PuckLink.State.CONNECTING
    /** A puck was found before, but this one keeps quiet. Maybe it's another puck now. */
    val maybeAnotherPuck get() = problem == Problem.NO_ANSWER
    val batteryLow get() = battery != null && battery <= 15
}

/** Why the puck can't be used, in words for the user, and what the button that solves it says. */
enum class Problem(val title: String, val help: String, val button: String) {
    NO_PERMISSION("Biscuit needs permission",
        "Android calls it \u201cNearby devices\u201d. Without it, your phone won\u2019t let Biscuit talk to the puck.", "Allow it"),
    NO_PERMISSION_SETTINGS("Biscuit needs permission",
        "Tap the button, then Permissions, then Nearby devices, then Allow.", "Open settings"),
    BLUETOOTH_OFF("Bluetooth is off", "Your phone talks to the puck over Bluetooth.", "Turn on Bluetooth"),
    NOT_FOUND("Can\u2019t find your puck",
        "Is it in the same room, with a good battery? If you have the old PUCK app, close it: only one app can use the puck at a time.",
        "Try again"),
    NO_ANSWER("Your puck isn\u2019t answering",
        "Move closer to it. If you have the old PUCK app, close it: only one app can use the puck at a time.", "Try again"),
    NOT_A_PUCK("That wasn\u2019t a puck", "Something else nearby is using the same name. Move closer to your puck.", "Look again"),
}
