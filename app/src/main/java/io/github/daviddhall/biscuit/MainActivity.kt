package io.github.daviddhall.biscuit

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.bluetooth.BluetoothAdapter
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.view.KeyEvent
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.widget.FrameLayout
import android.widget.Toast
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import kotlin.concurrent.thread

/** Ties the screens to the puck: which screen shows, what a key sends, and what to do when something is in the way. */
class MainActivity : Activity(), App, PuckLink.Listener, RemoteScreen.Actions {

    override lateinit var kit: Kit
    override lateinit var store: Store
    override val library by lazy { Library.load(this) }
    override var status = Status()
        private set(value) {
            field = value
            page?.onStatus?.invoke(value)
        }
    override val log get() = lines.toList()

    private lateinit var link: PuckLink
    private lateinit var frame: FrameLayout
    private var page: Page? = null
    private var remote: RemoteScreen? = null
    /** The TV the remote on the screen works, which may have codes that are only being tried. */
    private var shown: Tv? = null
    private val lines = ArrayDeque<String>()
    private var afterPermission: (() -> Unit)? = null
    private var afterRefusal: (() -> Unit)? = null
    private var refused = false
    private var asking = false
    private var askedAt = 0L
    private var couldAskAgain = false
    private var nextRepeatAt = 0L
    /** The toggle of the last code that went out; see [TvCode.signal]. */
    private var toggle = false
    private var toast: Toast? = null

    private val letScreenSleep = Runnable { window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }

    private val bluetoothSwitched = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, -1)) {
                BluetoothAdapter.STATE_ON -> if (permitted()) link.connect()
                BluetoothAdapter.STATE_TURNING_OFF -> if (permitted()) link.bluetoothOff()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = Store(this)
        thread { library }   // reading the codes takes a moment, so have them ready before anyone needs them
        link = PuckLink(applicationContext, pickRadio(this), this)
        frame = FrameLayout(this)
        frame.setOnApplyWindowInsetsListener { view, insets ->
            val taken = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.ime())
            view.setPadding(taken.left, taken.top, taken.right, taken.bottom)
            WindowInsets.CONSUMED
        }
        window.isNavigationBarContrastEnforced = false
        @Suppress("DEPRECATION")
        window.setDecorFitsSystemWindows(false)   // what Android 15 and later always do: our colours behind the bars
        setContentView(frame)
        useLook(Look.of(store.look))
        home()
    }

    override fun onStart() {
        super.onStart()
        registerReceiver(bluetoothSwitched, IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED))
        settingsChanged()
        // Connect now, so the first press doesn't have to wait for it. A new user is asked during setup instead.
        if (permitted()) connect() else if (store.tv != null) onProblem(noPermission())
    }

    override fun onStop() {
        super.onStop()
        unregisterReceiver(bluetoothSwitched)
        frame.removeCallbacks(letScreenSleep)
        // Free the puck for another app and let it sleep. Rotating the phone doesn't come through here.
        link.disconnect()
    }

    // --- App ---

    override fun useLook(look: Look) {
        store.look = look.id
        kit = Kit(this, look) { store.buzz }
        frame.background = kit.sky()
        val bars = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
        window.insetsController?.setSystemBarsAppearance(if (look.light) bars else 0, bars)
    }

    override fun show(page: Page) = show(page, fade = true)

    private fun show(page: Page, fade: Boolean) {
        getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(frame.windowToken, 0)
        // A press belongs to the screen it was made on. It must not reach the TV that is picked next.
        link.cancelWaiting()
        this.page = page
        remote = null
        frame.removeAllViews()
        frame.addView(page.view)
        if (fade) {
            page.view.alpha = 0f
            page.view.animate().alpha(1f).setDuration(160).start()
        }
        page.onStatus(status)
        listenForBack(page.onBack != null)
    }

    override fun home() {
        val tv = store.tv ?: return Setup(this).welcome()
        val screen = RemoteScreen(kit, tv, this, offer = !tv.settled)
        show(Page(screen.root, null, screen::flash, screen::showStatus))
        remote = screen
        shown = tv
    }

    override fun tryCodes(options: List<Tv>, bar: Boolean) = tryCode(options, options.indexOf(store.tvs.find { it.id == options[0].id }).coerceAtLeast(0), bar, null)

    /** [before] is the remote with the code before this one. Only its buttons should seem to change, so nothing fades and the same panel stays open. */
    private fun tryCode(options: List<Tv>, at: Int, bar: Boolean, before: RemoteScreen?) {
        val tv = options[at]
        val inUse = options.indexOfFirst { it in store.tvs }
        fun stop() {
            home()
            say(if (inUse < 0) "Nothing changed." else "Nothing changed. You\u2019re still on code ${inUse + 1}.")
        }
        val trying = RemoteScreen.Trying(at, options.size, at == inUse, bar, before?.panel, { tryCode(options, it, bar, remote) }, ::stop) {
            val kept = if (bar) tv.copy(bar = tv.bar?.copy(tested = true)) else tv.copy(tested = true, settled = true)
            store.save(kept)
            store.use(kept)
            home()
            say("Saved. ${if (bar) "Your soundbar" else tv.name} now uses code ${at + 1}.")
        }
        val screen = RemoteScreen(kit, tv, this, trying)
        show(Page(screen.root, ::stop, screen::flash, screen::showStatus), fade = before == null)
        remote = screen
        shown = tv
    }

    /** Android 13 and later: only listened for while there is a page to go back to, so Android can leave the app its own way. */
    private var back: Any? = null

    private fun listenForBack(listen: Boolean) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || listen == (back != null)) return
        if (listen) {
            back = OnBackInvokedCallback { page?.onBack?.invoke() }
                .also { onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, it) }
        } else {
            onBackInvokedDispatcher.unregisterOnBackInvokedCallback(back as OnBackInvokedCallback)
            back = null
        }
    }

    @Deprecated("Only Android 12 still calls this")
    @SuppressLint("GestureBackNavigation")
    override fun onBackPressed() {
        page?.onBack?.invoke() ?: finish()
    }

    override fun send(spoken: String, code: String, done: (Boolean) -> Unit) {
        val pressedAt = SystemClock.elapsedRealtime()
        withPermission(done) {
            // Someone may have read Android's question for a while. By then the press is too old, as it would be in PuckLink.
            if (SystemClock.elapsedRealtime() - pressedAt > 15_000) done(false) else sendNow(spoken, code, done)
        }
    }

    private fun sendNow(spoken: String, code: String, done: (Boolean) -> Unit) {
        // Flips only once the code is out: a TV that missed a press must not take the next one for the same press held.
        link.send(spoken, { wentOut ->
            if (wentOut) toggle = !toggle
            done(wentOut)
        }) { message(code, !toggle) }
    }

    override fun blink() = withPermission { link.blink() }

    override fun connect() = withPermission { link.connect() }

    override fun findPuck() = withPermission { link.find() }

    override fun keepPuck() = link.keep()

    override fun rejectPuck() = withPermission { link.reject() }

    override fun stopFinding() {
        if (permitted()) link.stopFinding()
    }

    @SuppressLint("MissingPermission")   // withPermission checks it
    override fun fix() = when (status.problem) {
        Problem.NO_PERMISSION_SETTINGS ->
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
        Problem.BLUETOOTH_OFF -> withPermission { startActivity(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)) }
        Problem.NO_PUCK, Problem.NOT_A_PUCK -> Setup(this).anotherPuck()
        else -> connect()
    }

    /** Starts the ten minutes again. A phone left on the couch may sleep, which also lets go of the puck. */
    override fun settingsChanged() {
        frame.removeCallbacks(letScreenSleep)
        if (store.stayOn) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            frame.postDelayed(letScreenSleep, STAY_ON_MS)
        } else {
            letScreenSleep.run()
        }
    }

    override fun onUserInteraction() = settingsChanged()

    // --- RemoteScreen.Actions ---

    override fun onKey(id: String, spoken: String) {
        shown?.code(id)?.let { send(spoken, it) }
    }

    override fun onHold(id: String, spoken: String): Long {
        val message = message(shown?.code(id) ?: return HOLD_MS, toggle)
        // Skip a turn while the last one is still going out, so nothing keeps running after the finger lifts.
        if (link.idle) link.send(spoken) { message }
        return maxOf(HOLD_MS, PuckMessage.millis(message) + 30)
    }

    override fun onMissing(id: String, spoken: String) {
        say("Biscuit has no \u201c$spoken\u201d code for this ${if (shown?.isBar(id) == true) "soundbar" else "TV"}${if (page?.onBack == null) "" else " in this code"}.")
    }

    private fun say(words: String) {
        toast?.cancel()
        toast = Toast.makeText(this, words, Toast.LENGTH_SHORT).also { it.show() }
    }

    override fun onTryCodes() {
        store.tv?.let { Pages(this).others(it, ::home) }
    }

    override fun onSettled() {
        store.tv?.let { store.save(it.copy(settled = true)) }
        home()
        say("OK. Other codes are in Settings if you need them.")
    }

    override fun onTvs() = Pages(this).tvs()

    override fun onSettings() = Pages(this).settings()

    override fun onFix() = fix()

    override fun onAnotherPuck() = Setup(this).anotherPuck()

    private fun message(code: String, toggle: Boolean) = PuckMessage.from(TvCode.signal(code, toggle))

    // --- the phone's side buttons work the volume ---

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        val (id, spoken) = volumeKey(keyCode) ?: return super.onKeyDown(keyCode, event)
        val now = SystemClock.uptimeMillis()
        if (event.repeatCount == 0) {
            kit.tap(frame)
            onKey(id, spoken)
        } else if (now >= nextRepeatAt) {
            // Android repeats a held button about 20 times a second, far faster than codes can go out.
            nextRepeatAt = now + onHold(id, spoken)
        }
        return true
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent) = volumeKey(keyCode) != null || super.onKeyUp(keyCode, event)

    /** Null when the button should do its normal job: another button or screen, switched off, or no volume codes. */
    private fun volumeKey(keyCode: Int) = when (keyCode) {
        KeyEvent.KEYCODE_VOLUME_UP -> "volup" to "Volume up"
        KeyEvent.KEYCODE_VOLUME_DOWN -> "voldown" to "Volume down"
        else -> null
    }?.takeIf { remote?.blocked == false && store.sideButtons && shown?.code(it.first) != null }

    // --- permission ---

    private fun permitted() = PERMISSIONS.all { checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }

    private fun noPermission() = if (refused) Problem.NO_PERMISSION_SETTINGS else Problem.NO_PERMISSION

    private fun withPermission(refused: (Boolean) -> Unit = {}, action: () -> Unit) {
        if (permitted()) return action()
        afterRefusal?.invoke()
        afterPermission = action
        afterRefusal = { refused(false) }
        // Asking twice at once makes Android answer "no" to the second before the first is answered.
        if (asking) return
        asking = true
        askedAt = SystemClock.elapsedRealtime()
        couldAskAgain = shouldShowRequestPermissionRationale(PERMISSIONS[0])
        requestPermissions(PERMISSIONS, 1)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<String>, grantResults: IntArray) {
        asking = false
        val action = afterPermission
        val otherwise = afterRefusal
        afterPermission = null
        afterRefusal = null
        if (permitted()) {
            action?.invoke()
            return
        }
        // After a second no, Android stops asking (it answers at once) and only its settings can help. Going back from the question
        // looks much the same, but then it can still be asked. No results at all means it was interrupted.
        val atOnce = SystemClock.elapsedRealtime() - askedAt < 500
        if (grantResults.isNotEmpty()) refused = !shouldShowRequestPermissionRationale(PERMISSIONS[0]) && (couldAskAgain || atOnce)
        otherwise?.invoke()
        onLog("No permission for nearby devices")
        onProblem(noPermission())
    }

    // --- PuckLink.Listener ---

    override fun onState(state: PuckLink.State) {
        val over = state == PuckLink.State.OFF || state == PuckLink.State.READY
        status = status.copy(state = state, problem = null, waiting = if (over) null else status.waiting,
            finding = link.finding, hasPuck = link.hasPuck)
    }

    override fun onProblem(problem: Problem) {
        status = status.copy(problem = problem)
    }

    override fun onWaiting(label: String?) {
        status = status.copy(waiting = label)
    }

    override fun onInfo(battery: Int?, firmware: String?) {
        status = status.copy(battery = battery, firmware = firmware)
        if (battery != null || firmware != null) onLog(listOfNotNull(battery?.let { "Battery $it%" }, firmware?.let { "Firmware $it" }).joinToString("   "))
    }

    override fun onSent() {
        page?.onSent?.invoke()
    }

    override fun onLog(line: String) {
        Log.i(TAG, line)
        lines.addFirst("${LocalTime.now().format(CLOCK)}  $line")
        while (lines.size > 60) lines.removeLast()
    }

    private companion object {
        const val TAG = "Biscuit"
        const val HOLD_MS = 250L
        const val STAY_ON_MS = 10 * 60_000L
        val CLOCK: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss")
        val PERMISSIONS = arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
    }
}
