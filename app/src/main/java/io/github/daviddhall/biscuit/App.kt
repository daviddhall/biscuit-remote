package io.github.daviddhall.biscuit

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

    /** The remote with a strip to flip through [options], the same TV with other codes. Nothing changes until one is kept. */
    fun tryCodes(options: List<Tv>, bar: Boolean)

    /** Sends one press of a button. Connects first if it must. [done] hears whether it went out. */
    fun send(spoken: String, code: String, done: (Boolean) -> Unit = {})
    fun blink()

    /** Asks for whatever is missing (permission, Bluetooth) and connects. */
    fun connect()

    /** Does what the button on a problem says. */
    fun fix()

    /** Looks for a puck, or for another one. The one in use stays until [keepPuck]. */
    fun findPuck()
    fun keepPuck()
    fun rejectPuck()
    fun stopFinding()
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
    /** See [PuckLink.finding]: when [ready] too, this puck isn't the user's until they say so. */
    val finding: Boolean = false,
    val hasPuck: Boolean = false,
) {
    val ready get() = state == PuckLink.State.READY
    val busy get() = state == PuckLink.State.SCANNING || state == PuckLink.State.CONNECTING
    /** The puck keeps quiet. Maybe it's another puck now. */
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
    NO_PUCK("No puck yet", "Biscuit needs your puck to send button presses.", "Find my puck"),
    NOT_FOUND("Can\u2019t find a puck",
        "Is it in the same room, with a good battery? If the old PUCK app is open, close it: a puck that\u2019s in use keeps silent.",
        "Look again"),
    NO_OTHER("No other puck found", "Is it in the same room, with a good battery? A puck that\u2019s in use by another phone keeps silent.", "Look again"),
    WONT_CONNECT("It won\u2019t connect", "Your phone can hear the puck, but it isn\u2019t answering. Another try often works. Holding your phone closer can help.", "Try again"),
    NO_ANSWER("Your puck isn\u2019t answering",
        "Another try often works. If not: is it in the same room, with a good battery? If you have the old PUCK app, close it, because only one app can use the puck at a time.",
        "Try again"),
    NOT_A_PUCK("That wasn\u2019t a puck", "Something else nearby is using the same name.", "Look again"),
}
