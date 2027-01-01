"""Walk through Biscuit on an emulator with a pretend puck, and write down what a user would see and what really happened.

  python tools/journey.py <emulator serial> <out folder> [journey ...]      (no journeys: all of them)

Needs the debug build installed. `list` as the journey shows their names. For each journey it writes <out>/<journey>/story.md:
every tap, how long the user waited, all words on the screen, what the pretend puck did in the room, and which puck the app has
saved, plus a screenshot per step. steps/ has the same story in one file per step, without the checks; `split` as the journey
makes those again from the stories already there.
The pretend pucks are in app/src/debug: near, slow, weak, low, two, neighbour,
neighbour-only, late (heard at the last moment), wrong (something that isn't a puck), cut (breaks halfway through a code), none, off.
"""
import re
import subprocess
import sys
import threading
import time
from pathlib import Path

APP = "io.github.daviddhall.biscuit"
SERIAL = sys.argv[1]
OUT = Path(sys.argv[2])
assert SERIAL.startswith("emulator-"), "only on an emulator, never on someone's phone"


def adb(*args, raw=False, tries=1):
    """adb sometimes hangs for a while. Give more [tries] only to commands that change nothing."""
    try:
        done = subprocess.run(["adb", "-s", SERIAL, *args], capture_output=True, timeout=20 if tries == 1 else 8)
    except subprocess.TimeoutExpired:
        if tries == 1:
            raise
        return adb(*args, raw=raw, tries=tries - 1)
    return done.stdout if raw else done.stdout.decode("utf-8", "replace")


def shell(command):
    return adb("shell", command)


def split(folder):
    """One file per step, without the checks, for a reviewer who may not see what comes next (/product-test)."""
    parts = re.split(r"(?m)^(?=## \d+\. )", (folder / "story.md").read_text(encoding="utf-8"))
    (folder / "steps").mkdir(exist_ok=True)
    for n, part in enumerate(parts):
        keep = [x for x in part.splitlines() if not re.match(r"Check: |!\[|# |\*\(In the room", x)]
        (folder / "steps" / f"{n:02}.md").write_text(re.sub(r"\n{3,}", "\n\n", "\n".join(keep)).strip() + "\n", encoding="utf-8")


class Watcher(threading.Thread):
    """Follows the app's own reports: what the screen says (as it changes) and what the pretend puck does."""

    def __init__(self):
        super().__init__(daemon=True)
        self.screens, self.room, self.parts = [], [], []
        self.log = subprocess.Popen(["adb", "-s", SERIAL, "logcat", "-v", "raw", "-s", "Screen:I", "Room:I"], stdout=subprocess.PIPE)
        self.start()

    def run(self):
        for line in self.log.stdout:
            line = line.decode("utf-8", "replace").rstrip("\r\n")
            part = re.match(r"(\d+)/(\d+)\|(.*)", line)
            if not part:
                if line and not line.startswith("---"):
                    self.room.append(line)
                continue
            self.parts = (self.parts if part[1] != "1" else []) + [part[3]]
            if part[1] == part[2]:
                items = [i.split(",", 2) for i in "".join(self.parts).split("\x1f")]
                self.screens.append((time.time(), [(w, int(x), int(y)) for x, y, w in (i for i in items if len(i) == 3)]))


class Journey:
    def __init__(self, name, why):
        self.folder = OUT / name
        self.folder.mkdir(parents=True, exist_ok=True)
        for old in self.folder.glob("*.png"):
            old.unlink()
        self.lines = [f"# {name}", "", why, ""]
        self.steps = self.shown = self.told = 0
        self.failed = []
        shell(f"am force-stop {APP}; pm clear {APP}; logcat -c")
        size = [int(n) for n in re.findall(r"\d+", shell("wm size").splitlines()[-1])]
        self.bottom = size[1] - 100
        self.watch = Watcher()
        for right in ("BLUETOOTH_SCAN", "BLUETOOTH_CONNECT"):
            shell(f"pm grant {APP} android.permission.{right}")

    # --- what the user does ---

    def room(self, scene):
        shell(f"run-as {APP} sh -c 'mkdir -p files; echo {scene} > files/puck'")
        self.lines += [f"*(In the room: {scene})*", ""]

    def open(self):
        shell(f"am start -W -n {APP}/.MainActivity")
        self.note("Opens the app")

    def kill(self):
        shell(f"am force-stop {APP}")
        self.lines += ["**Closes the app completely.**", ""]

    def tap(self, words, until=None, wait=45, note=None):
        """Taps the thing that says [words]; [until]: words to wait for, any of a list."""
        for turn in range(40):
            seen = [s for s in self.seen() if 80 < s[2] < self.bottom]
            hit = next((s for s in seen if s[0] == words), None) or next((s for s in seen if s[0].startswith(words)), None)
            if hit:
                break
            if turn > 5:
                shell("input swipe 500 1700 500 900 150")
            time.sleep(0.25)
        else:
            self.lines += [f"**Wanted to tap \u201c{words}\u201d, but it isn't there.**", ""]
            self.failed.append(f"no \u201c{words}\u201d; on screen: {[s[0] for s in seen]}")
            self.picture()
            raise StopIteration
        self.settle()
        hit = next((s for s in self.seen() if s[0] == hit[0]), hit)
        shell(f"input tap {hit[1]} {hit[2]}")
        self.note(f"Taps \u201c{hit[0]}\u201d", until, wait)

    def back(self):
        shell("input keyevent 4")
        self.note("Goes back")

    def wait(self, until, wait=45):
        self.note("Waits", until, wait)

    # --- what gets written down ---

    def seen(self):
        return self.watch.screens[-1][1] if self.watch.screens else []

    def settle(self):
        """Until the screen has stood still for a moment."""
        end = time.time() + 5
        while time.time() < end and (not self.watch.screens or time.time() - self.watch.screens[-1][0] < 0.5):
            time.sleep(0.05)

    def note(self, what, until=None, wait=45):
        start, before = time.time(), self.shown
        until = [until] if isinstance(until, str) else until
        came = not until
        # The app reports a new screen a moment after the tap.
        while not until and len(self.watch.screens) == before and time.time() - start < 2:
            time.sleep(0.05)
        while until and not came and time.time() - start < wait:
            came = any(u in s[0] for u in until for s in self.seen())
            time.sleep(0.05)
        took = time.time() - start
        self.settle()
        self.steps += 1
        self.lines += [f"## {self.steps}. {what}" + (f" (waited {took:.0f} s)" if until and took > 3 else ""), ""]
        if not came:
            self.lines += [f"Never saw {until}.", ""]
            self.failed.append(f"step {self.steps}: never saw {until}")
        # Everything that was on the screen since the last step, also what passed by.
        passed, last = [], None
        for at, words in self.watch.screens[before:]:
            text = " | ".join(w[0] for w in words)
            if text != last:
                passed.append((at, text))
                last = text
        self.shown = len(self.watch.screens)
        for at, text in passed[-7:-1]:
            self.lines += [f"- after {max(0, at - start):.1f} s: {text}"]
        self.lines += ["", "Screen now: " + (passed[-1][1] if passed else "no change"), ""]
        if self.watch.room[self.told:]:
            self.lines += ["Really happened: " + "; ".join(self.watch.room[self.told:]), ""]
        self.told = len(self.watch.room)
        self.lines += [f"Puck saved in the app: {self.saved() or 'none'}", ""]
        self.picture()

    def saved(self):
        found = re.search(r'name="address">([^<]*)', adb("shell", f"run-as {APP} cat shared_prefs/puck.xml", tries=4))
        return found and found.group(1)[-1]

    def picture(self):
        time.sleep(0.6)  # The words are there before the page has finished sliding in.
        (self.folder / f"{self.steps:02}.png").write_bytes(adb("exec-out", "screencap", "-p", raw=True, tries=4))
        self.lines += [f"![]({self.steps:02}.png)", ""]

    def expect(self, what, right):
        self.lines += [f"Check: {what}: {'yes' if right else '**NO**'}", ""]
        if not right:
            self.failed.append(f"step {self.steps}: {what}")

    def sees(self, *words):
        now = " | ".join(s[0] for s in self.seen())
        return all(w in now for w in words)

    def done(self):
        self.watch.log.kill()
        crash = shell(f"logcat -d -b crash | grep -c {APP}").strip()
        self.expect("no crash", crash in ("0", ""))
        (self.folder / "story.md").write_text("\n".join(self.lines), encoding="utf-8")
        split(self.folder)


JOURNEYS = {}


def journey(why):
    def add(run):
        JOURNEYS[run.__name__.replace("_", "-")] = (why, run)
    return add


def set_up(j, room="near"):
    """A user who already has a working remote."""
    j.room(room)
    j.open()
    j.tap("Get started")
    j.tap("Find my puck", "Look at your puck")
    j.tap("Light it up", "Did the green light come on?")
    j.tap("Yes, use this one")
    j.tap("LG")
    j.tap("Send Volume up", "Did the volume change?")
    j.tap("Yes")
    j.tap("Save")
    j.tap("Open the remote", "Ready")


MET = "Look at your puck"


@journey("Someone with one puck and a working remote tries \u201cSwitch to another puck\u201d, gives up, closes the app and opens it again.")
def switch_with_one_puck(j):
    set_up(j)
    j.tap("Settings")
    j.tap("Switch to another puck", "No other puck found", 30)
    j.expect("the working puck is still saved", j.saved() == "A")
    j.kill()
    j.open()
    j.wait("Ready", 30)


@journey("Someone with a puck in two rooms switches to the other one.")
def switch_between_two(j):
    set_up(j)
    j.room("two")
    j.tap("Settings")
    j.tap("Switch to another puck", MET, 40)
    j.expect("the old puck is still saved until they say yes", j.saved() == "A")
    j.tap("Light it up", "Did the green light come on?")
    j.tap("Yes, use this one")
    j.expect("the new puck is saved", j.saved() == "B")
    j.back()
    j.tap("Power")


@journey("They start looking for another puck, change their mind, and go back.")
def switch_and_cancel(j):
    set_up(j)
    j.room("two")
    j.tap("Settings")
    j.tap("Switch to another puck", MET, 40)
    j.back()
    j.expect("the old puck is still saved", j.saved() == "A")
    j.wait("Connected", 30)


@journey("First time, in an apartment: the neighbour's puck is heard first, but theirs is closer.")
def first_time_with_a_neighbour(j):
    j.room("neighbour")
    j.open()
    j.expect("no puck is taken before they ask", j.saved() is None)
    j.tap("Get started")
    j.tap("Find my puck", MET, 40)
    j.tap("Light it up", "Did the green light come on?")
    j.tap("Yes, use this one")
    j.expect("their own puck", j.saved() == "A")


@journey("First time, and the only puck in reach is the neighbour's. They say no.")
def only_the_neighbour(j):
    j.room("neighbour-only")
    j.open()
    j.tap("Get started")
    j.tap("Find my puck", MET, 40)
    j.tap("Light it up", "Did the green light come on?")
    j.tap("No, look for another", "No other puck found", 30)
    j.expect("nothing saved", j.saved() is None)
    j.kill()
    j.open()
    j.expect("still nothing saved", j.saved() is None)


@journey("First time, on a bad day: the puck is heard late and answers on the fourth try.")
def first_time_slow(j):
    j.room("slow")
    j.open()
    j.tap("Get started")
    j.tap("Find my puck", MET, 60)
    j.tap("Light it up", "Did the green light come on?")
    j.tap("Yes, use this one", "What does it say")


@journey("First time, and the puck is heard but never connects. They try again, and it works.")
def first_time_weak(j):
    j.room("weak")
    j.open()
    j.tap("Get started")
    j.tap("Find my puck", "It won", 60)
    j.room("near")
    j.tap("Try again", MET, 40)


@journey("First time without the puck at hand. They set up the TV anyway and look for the puck from the remote.")
def set_up_without_the_puck(j):
    j.room("none")
    j.open()
    j.tap("Get started")
    j.tap("I don\u2019t have my puck with me")
    j.tap("LG")
    j.tap("Save without testing")
    j.tap("Save", "not tested yet")
    j.tap("Open the remote")
    j.room("near")
    j.tap("Find my puck", MET, 40)
    j.tap("Light it up", "Did the green light come on?")
    j.tap("Yes, use this one", "Turn the TV on, then press this", 30)
    j.expect("the puck is saved", j.saved() == "A")
    j.tap("Send Volume up", "Did the volume change?")
    j.tap("No", "Now try this one")
    j.tap("Send Mute", "Did the TV go silent?")
    j.tap("Yes", "Ready")


@journey("They saved a TV without testing, found the puck, but leave the test alone.")
def skip_the_test_again(j):
    j.room("none")
    j.open()
    j.tap("Get started")
    j.tap("I don\u2019t have my puck with me")
    j.tap("LG")
    j.tap("Save without testing")
    j.tap("Save", "not tested yet")
    j.tap("Open the remote")
    j.room("near")
    j.tap("Find my puck", MET, 40)
    j.tap("Light it up", "Did the green light come on?")
    j.tap("Yes, use this one", "Turn the TV on, then press this", 30)
    j.back()
    j.wait("Ready", 30)
    j.tap("Settings")
    j.tap("The TV isn\u2019t reacting")
    j.tap("Try other codes", "What does it say")
    j.tap("LG", "Code 1 of 4")


@journey("A working remote, but today the puck is not in reach. They press a button anyway, then the puck is back.")
def puck_away_and_back(j):
    set_up(j)
    j.kill()
    j.room("none")
    j.open()
    j.wait("isn\u2019t answering", 60)
    j.expect("the puck is still saved", j.saved() == "A")
    j.room("near")
    j.tap("Try again", "Ready", 40)


@journey("First time, and the puck is only heard at the very end of the search.")
def first_time_late(j):
    j.room("late")
    j.open()
    j.tap("Get started")
    j.tap("Find my puck", MET, 40)


@journey("First time, with something else nearby that looks like a puck but isn't one.")
def first_time_wrong_device(j):
    j.room("wrong")
    j.open()
    j.tap("Get started")
    j.tap("Find my puck", "wasn\u2019t a puck", 40)
    j.tap("Look again", MET, 40)


@journey("Two pucks, and they keep saying no and looking again, quickly.")
def rejecting_quickly(j):
    j.room("two")
    j.open()
    j.tap("Get started")
    j.tap("Find my puck", MET, 40)
    j.tap("Look for another one", MET, 40)
    j.tap("Look for another one", "No other puck found", 60)
    j.tap("Look again", MET, 60)


@journey("The connection breaks halfway through Power. They close the app and open it again later.")
def cut_off_code(j):
    set_up(j)
    j.room("cut")
    j.tap("Power")
    j.kill()
    j.room("near")
    before = len(j.watch.room)
    j.open()
    j.wait("Ready", 30)
    j.expect("nothing is sent just for opening the app", not any("cleared" in r or "code" in r for r in j.watch.room[before:]))
    j.tap("Mute")
    j.expect("the puck is cleared before the next press", any("cleared" in r for r in j.watch.room[before:]))


def codes(j):
    return [r.split()[1] for r in j.watch.room if r.startswith("Code ")]


@journey("Volume works but some buttons don't, so they flip through the other codes on the remote, go back once, and then keep one.")
def flip_through_the_codes(j):
    set_up(j)
    j.tap("Power")
    first = codes(j)[-1]
    j.tap("Buttons wrong? Try other codes", "TV code 1 of 4")
    j.expect("it says which one is in use", j.sees("In use now"))
    for n in (2, 3):
        j.tap("Next code", f"TV code {n} of 4")
    j.tap("Power")
    other = codes(j)[-1]
    j.expect("the buttons send the code being tried", other != first)
    j.tap("Stop without changing anything", "Settings")
    j.tap("Power")
    j.expect("going back changes nothing", codes(j)[-1] == first)
    j.tap("Settings")
    j.tap("Some buttons don\u2019t work", "TV code 1 of 4")
    j.tap("Code before this one", "TV code 4 of 4")
    j.tap("Code before this one", "TV code 3 of 4")
    j.tap("Save", "Ready")
    j.expect("it stops offering other codes", not j.sees("Try other codes"))
    j.kill()
    j.open()
    j.wait("Ready", 30)
    j.tap("Power")
    j.expect("the kept one is remembered", codes(j)[-1] == other)


@journey("Someone whose sound comes from a Samsung soundbar adds it, uses it, and takes it off again.")
def add_a_soundbar(j):
    set_up(j)
    j.tap("Volume up")
    j.tap("Power")
    tv_volume, tv_power = codes(j)[-2:]
    j.tap("Settings")
    j.tap("Add a soundbar or receiver", "Which brand is the soundbar")
    j.tap("Samsung", "Play something, then press this")
    j.tap("Send Volume up", "Did the sound get louder?")
    j.tap("Yes", "Your soundbar is ready")
    j.tap("Open the remote", "Ready")
    j.tap("Volume up")
    j.tap("Power")
    volume, power = codes(j)[-2:]
    j.expect("volume goes to the soundbar", volume != tv_volume)
    j.expect("power still goes to the TV", power == tv_power)
    j.tap("Soundbar buttons", "Samsung soundbar")
    j.tap("Soundbar power")
    j.expect("the soundbar has a power button of its own", codes(j)[-1] not in (tv_power, volume))
    j.kill()
    j.open()
    j.wait("Ready", 30)
    j.tap("Volume up")
    j.expect("it is remembered", codes(j)[-1] == volume)
    j.tap("Settings")
    j.tap("Soundbar", "Try other codes")
    j.tap("Try other codes", "soundbar code 1 of 2")
    j.tap("Next code", "soundbar code 2 of 2")
    j.tap("Soundbar power")
    j.back()
    j.wait("Ready")
    j.tap("Settings")
    j.tap("Soundbar", "Try other codes")
    j.tap("Remove the soundbar", "Ready")
    j.tap("Volume up")
    j.expect("volume goes to the TV again", codes(j)[-1] == tv_volume)


@journey("They add a soundbar while the puck is out of reach, save it without testing, and test it later.")
def soundbar_without_the_puck(j):
    j.room("none")
    j.open()
    j.tap("Get started")
    j.tap("I don\u2019t have my puck with me")
    j.tap("LG")
    j.tap("Save without testing")
    j.tap("Save", "not tested yet")
    j.tap("Open the remote")
    j.tap("Not now")
    j.tap("Settings")
    j.tap("Add a soundbar or receiver")
    j.tap("I don\u2019t have my puck with me", "Which brand is the soundbar")
    j.tap("Sony")
    j.tap("Save without testing", "Your soundbar is saved, but not tested yet")
    j.tap("Open the remote")
    j.tap("Not now")
    j.tap("Settings")
    j.tap("Soundbar", "Test it now")
    j.room("near")
    j.tap("Test it now")
    j.tap("Find my puck", MET, 40)
    j.tap("Light it up", "Did the green light come on?")
    j.tap("Yes, use this one", "Code 1 of 6")
    j.expect("it tests the soundbar they saved", j.sees("Sony soundbar"))
    j.tap("Send Volume up", "Did the sound get louder?")
    j.tap("Yes", "Your soundbar is ready")


@journey("It works, and they want to say so. They also copy the technical log.")
def tell_how_it_went(j):
    set_up(j)
    j.tap("Settings")
    j.tap("The TV isn\u2019t reacting", "Check these first")
    j.expect("help offers the form too", j.sees("Tell me if it works"))
    j.back()
    j.tap("About Biscuit Remote", "collects nothing")
    j.tap("Technical log", "Copy")
    j.tap("Copy")
    j.expect("the log stays on screen after copying", j.sees("Connected in"))
    j.back()
    j.back()
    j.back()
    j.tap("Living room", "Your TVs")
    j.tap("Change Living room", "Change this TV")
    j.tap("Tell me if it works")
    time.sleep(3)
    j.expect("the form opens outside the app", APP not in shell("dumpsys window | grep mCurrentFocus"))


def main():
    if sys.argv[3:] == ["list"]:
        return print(*JOURNEYS)
    if sys.argv[3:] == ["split"]:
        return [split(f.parent) for f in OUT.glob("*/story.md")]
    for name in sys.argv[3:] or JOURNEYS:
        why, run = JOURNEYS[name]
        j = Journey(name, why)
        start = time.time()
        try:
            run(j)
        except StopIteration:
            pass
        j.done()
        print(f"{'FAIL' if j.failed else 'ok  '} {name} ({time.time() - start:.0f} s)", flush=True)
        for f in j.failed:
            print("     ", f, flush=True)


main()
