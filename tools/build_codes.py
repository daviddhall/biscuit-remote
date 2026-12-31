"""Write the app's codes (assets/tv-codes.json and audio-codes.json, for soundbars and receivers) from Flipper-IRDB
(https://github.com/Lucaslhm/Flipper-IRDB). License: TV-CODES.md.

  python tools/build_codes.py <Flipper-IRDB checkout>

Remotes of one brand that share a volume-up code are the same family, so they become one entry: setup then needs one
try per family instead of one per file. Families are sorted by how many remotes back them, most common first.

A code is "PROTOCOL:address:command" (hex, as Flipper writes them) or "raw:kHz:flash gap flash ..." in microseconds.
TvCode.kt turns both into timings.
"""
import collections
import json
import re
import sys
from pathlib import Path

ROOT = Path(sys.argv[1])
OUT = Path(__file__).resolve().parent.parent / "app/src/main/assets"

# Our button -> the library's spellings, best first (lower case, everything but letters, digits and + - removed).
BUTTONS = {
    "power": ["power", "onoff", "pwr", "powertoggle", "standby", "poweron/off", "powerbutton", "tvpower", "anaus"],
    "input": ["source", "input", "sources", "inputs", "inputselect", "tv/av", "tvav", "tv/video", "av/tv", "av", "src", "inputtv"],
    "mute": ["mute", "muting", "volmute"],
    "volup": ["volup", "vol+", "volumeup", "v+", "volume+", "volu", "volplus"],
    "voldown": ["voldn", "voldown", "vol-", "volumedown", "voldwn", "v-", "volume-", "vold", "volminus", "vol"],
    "chup": ["chnext", "chup", "ch+", "channelup", "chanup", "p+", "programup", "chn", "channel+", "pageup"],
    "chdown": ["chprev", "chdown", "ch-", "channeldown", "chandown", "p-", "programdown", "chdn", "chp", "channel-", "pagedown"],
    "up": ["up", "uparrow", "arrowup", "navup", "cursorup", "dpadup"],
    "down": ["down", "dn", "downarrow", "arrowdown", "navdown", "cursordown", "dwn", "dpaddown"],
    "left": ["left", "leftarrow", "arrowleft", "navleft", "cursorleft", "dpadleft"],
    "right": ["right", "rightarrow", "arrowright", "navright", "cursorright", "dpadright"],
    "ok": ["ok", "enter", "select", "okenter", "ent", "center", "enterok", "ok/enter", "enter/ok", "navok", "confirm", "ctr"],
    "back": ["back", "return", "exit", "back/exit", "returnexit"],
    "home": ["home", "smarthub", "smart", "apps", "hub", "portal"],
    "menu": ["menu", "settings", "setup", "options", "option", "tools", "qmenu", "quickmenu"],
    "info": ["info", "display", "i"],
    "guide": ["guide", "epg", "tvguide"],
    "playpause": ["playpause", "play/pause", "playpa", "playpaus", "play"],
    "rewind": ["rewind", "rew", "fastba", "rwd", "reverse", "rev", "fastback"],
    "forward": ["fastforward", "fastfo", "ff", "fwd", "forward", "fastfwd", "fforward"],
    "netflix": ["netflix"],
    "prime": ["primevideo", "prime", "amazon", "amazonprime", "amazonprimevideo", "amazonvideo"],
    "youtube": ["youtube"],
    "disney": ["disney+", "disneyplus", "disney"],
    "hulu": ["hulu"],
    "dash": ["dash", "dot", "."],
    **{f"digit{n}": [str(n), f"digit{n}", f"num{n}", f"number{n}", f"key{n}"] for n in range(10)},
}
# The same for soundbars and receivers. A lone plus or minus comes last: on some it is the volume, on others the bass.
AUDIO_BUTTONS = {
    "power": ["power", "onoff", "on/off", "pwr", "powertoggle", "standby"],
    "volup": ["volup", "vol+", "volumeup", "volume+", "v+", "vup", "mainup", "plus", "+"],
    "voldown": ["voldn", "voldown", "vol-", "volumedown", "volume-", "voldwn", "v-", "vdwn", "vdown", "volmin", "maindown", "minus", "-"],
    "mute": ["mute", "muting", "volmute", "volumemute", "pausemute"],
    "input": ["input", "source", "function", "func", "changeinput", "inputsrc", "inputselect"],
    "mode": ["soundmode", "soundeffect", "mode", "sound", "surround", "eq", "effect", "soundcontrol"],
    "bassup": ["bassup", "bass+", "wooferup", "sub+", "subup", "subwooferup"],
    "bassdown": ["bassdn", "bassdown", "bass-", "bassdwn", "basdown", "wooferdn", "wooferdown", "sub-", "subdown", "subdn"],
    "bluetooth": ["bluetooth", "bt"],
}


def spellings(buttons):
    found = {}
    for button, names in buttons.items():
        for rank, name in enumerate(names):
            found.setdefault(name, (button, rank))
    return found


SPLIT = {  # folder name -> how people write it
    "ContinentalEdison": "Continental Edison", "AmazonBasics": "Amazon Basics", "Amazon": "Amazon Fire TV",
    "MontgomeryWard": "Montgomery Ward", "FINLUX": "Finlux", "Sunbrite": "SunBrite", "Onn": "onn.",
    "Harman_Kardon": "Harman Kardon", "PolkAudio": "Polk Audio", "CambridgeAudio": "Cambridge Audio", "DutchOriginals": "Dutch Originals",
    "Fossi Audio": "Fosi Audio", "MCM_Custom_Audio": "MCM Custom Audio",
}
NOT_TVS = {"Android", "Roku", "Sweex", "Telecontrole"}   # boxes and monitors
ROKU = "NECext:C7EA:"   # Roku TVs of every brand share this address, and people call them by that name
# Files that belong to a hotel's own system rather than to a TV brand.
HOTELS = {
    "TVs/Hotels/Marriott-BONVoY_Remote.ir": "Marriott (Bonvoy)",
    "TVs/GuestTek/GuestTek_Marriot_Hotel.ir": "Marriott (GuestTek)",
    "TVs/Hotels/Hilton_Connected_Room_Remote.ir": "Hilton (Connected Room)",
    "TVs/Enseo/Enseo.ir": "Enseo", "TVs/Enseo/Enseo_full.ir": "Enseo",
    "TVs/LG/LG_Hotel_TV_Home2.ir": "LG hotel TV", "TVs/LG/LG_Hotel_tv.ir": "LG hotel TV",
    "TVs/Samsung/Samsung_Broadband_Hospitality.ir": "Samsung hotel TV",
    "TVs/LodgeNet/lodgenet_lrc3220.ir": "LodgeNet",
}
# Mistakes in the library. This remote's second "Arrowup" is Down and its OK is missing; it shares all its other arrow
# codes with the GuestTek one, which has both.
CORRECTIONS = {"Marriott-BONVoY_Remote": {"down": "NEC:4:41", "ok": "NEC:4:44"}}
# The PUCK 2 drops messages over 500 bytes: 40 of header, then 2 per flash or gap.
MOST_TIMINGS = 230
PROTOCOLS = {"NEC", "NECext", "NEC42", "Samsung32", "RC5", "RC5X", "RC6", "SIRC", "SIRC15", "SIRC20", "Kaseikyo", "RCA", "Pioneer"}


def number(text):
    """Flipper writes four bytes, lowest first."""
    return int.from_bytes(bytes.fromhex(text.replace(" ", "")), "little")


def near(value, wanted):
    return abs(value - wanted) <= wanted * 0.25


def decode(t):
    """Recognise NEC and Samsung in a recording, so it can join the family it belongs to. None if it is something else."""
    if len(t) < 67:
        return None
    if near(t[0], 9000) and near(t[1], 4500):
        kind = "NEC"
    elif near(t[0], 4500) and near(t[1], 4500):
        kind = "Samsung"
    else:
        return None
    value = 0
    for i in range(32):
        flash, gap = t[2 + 2 * i], t[3 + 2 * i]
        if not near(flash, 560) and not 350 <= flash <= 800:
            return None
        if 1300 <= gap <= 2000:
            value |= 1 << i
        elif not 300 <= gap <= 850:
            return None
    if len(t) > 67 and t[67] < 10000:
        return None   # more bits follow
    a, b, c, d = value.to_bytes(4, "little")
    if kind == "Samsung":
        return f"Samsung32:{a:X}:{c:X}" if a == b and c ^ d == 0xFF else None
    if a ^ b == 0xFF and c ^ d == 0xFF:
        return f"NEC:{a:X}:{c:X}"
    return f"NECext:{value & 0xFFFF:X}:{value >> 16:X}"


def code(d):
    if d.get("type") == "parsed":
        if d["protocol"] not in PROTOCOLS:
            return None
        address, command = number(d["address"]), number(d["command"])
        # The same signal has two spellings.
        if d["protocol"] == "NECext" and (address ^ address >> 8) & 0xFF == 0xFF and (command ^ command >> 8) & 0xFF == 0xFF:
            return f"NEC:{address & 0xFF:X}:{command & 0xFF:X}"
        return f"{d['protocol']}:{address:X}:{command:X}"
    t = [int(x) for x in d.get("data", "").split()]
    known = decode(t)
    if known:
        return known
    if len(t) > MOST_TIMINGS:   # keep the first whole frames
        ends = [i for i, x in enumerate(t[:MOST_TIMINGS]) if i % 2 and x > 15000]
        if not ends:
            return None
        t = t[:ends[-1]]
    if len(t) < 10 or max(t) > 65535:
        return None
    if len(t) % 2 == 0:
        t = t[:-1]
    return f"raw:{round(int(d.get('frequency', 38000)) / 1000)}:{' '.join(map(str, t))}"


def samsung36(c):
    """Samsung soundbars. The recordings differ in how often the code repeats, and once can be too little, so the app sends it itself."""
    if not c or not c.startswith("raw"):
        return c
    gaps = [int(x) for x in c.split(":")[2].split()][1::2]
    seen = "".join("S" if g > 3000 else "1" if g > 1000 else "0" for g in gaps)
    m = re.match(r"S([01]{16})S([01]{20})", seen)
    return f"Samsung36:{int(m[1][::-1], 2):X}:{int(m[2][::-1], 2):X}" if m else c


def read(path, button_of):
    """One remote: button -> code."""
    best = {}
    for block in re.split(r"(?m)^(?=name:)", path.read_text("utf-8", "replace")):
        d = dict(re.findall(r"(?m)^(\w+):[ \t]*(.*?)[ \t\r]*$", block))
        if "name" not in d or "type" not in d:
            continue
        name = re.sub(r"[^a-z0-9+\-/.]", "", d["name"].lower())
        if name.endswith("-") is False:
            name = name.replace("-", "")
        found = button_of.get(name)
        if not found:
            continue
        button, rank = found
        c = samsung36(code(d))
        if c and (button not in best or rank < best[button][0]):
            best[button] = (rank, c)
    return {b: c for b, (_, c) in best.items()}


def family(codes):
    """Remotes with the same key belong together. A recording is rounded, because no two are quite equal."""
    for button in ("volup", "mute", "power"):
        if button in codes:
            c = codes[button]
            if c.startswith("raw"):
                c = "raw" + " ".join(str(round(int(x) / 300)) for x in c.split(":")[2].split()[:60])
            return button, c
    return None


def merge(remotes, buttons):
    """remotes: list of (file name, codes). Returns families, most common first."""
    groups = collections.defaultdict(list)
    for name, codes in remotes:
        key = family(codes)
        if key and len(codes) >= 3:
            groups[key].append((name, codes))
    out = []
    for members in groups.values():
        merged = {}
        for button in buttons:
            votes = collections.Counter(c[button] for _, c in members if button in c)
            if votes:
                merged[button] = votes.most_common(1)[0][0]
        out.append({"from": len(members), "codes": merged})
    return sorted(out, key=lambda g: (-g["from"], -len(g["codes"])))


brands, hotels = collections.defaultdict(list), collections.defaultdict(list)
tv_buttons = spellings(BUTTONS)
for path in sorted((ROOT / "TVs").rglob("*.ir")):
    relative = path.relative_to(ROOT).as_posix()
    remote = (path.stem, read(path, tv_buttons) | CORRECTIONS.get(path.stem, {}))
    if relative in HOTELS:
        hotels[HOTELS[relative]].append(remote)
        continue
    folder = path.relative_to(ROOT).parts[1]
    if folder in NOT_TVS:
        continue
    brands[SPLIT.get(folder, folder.replace("_", " "))].append(remote)
    if sum(c.startswith(ROKU) for c in remote[1].values()) > 5:
        brands["Roku TV"].append(remote)


audio = collections.defaultdict(list)
audio_buttons = spellings(AUDIO_BUTTONS)
for top in ("SoundBars", "Audio_and_Video_Receivers"):
    for path in sorted((ROOT / top).rglob("*.ir")):
        codes = read(path, audio_buttons)
        # Without both of these it can't take over the volume, which is what it's for.
        if "volup" in codes and "voldown" in codes:
            folder = path.relative_to(ROOT).parts[1]
            audio[SPLIT.get(folder, folder.replace("_", " "))].append((path.stem, codes))
nameless = audio.pop("BrandUnknown", [])


def table(source, buttons=BUTTONS):
    rows = [{"name": name, "families": merge(remotes, buttons)} for name, remotes in source.items()]
    return sorted((r for r in rows if r["families"]), key=lambda r: r["name"].lower())


def common(rows):
    """For people who don't know the brand: the best-known families of all brands, most common volume code first."""
    everything = [{"brand": r["name"], **f} for r in rows if r["name"] != "Roku TV" for f in r["families"] if f["from"] > 1]
    backing = collections.Counter()
    for f in everything:
        backing[family(f["codes"])] += f["from"]
    return sorted(everything, key=lambda f: (-backing[family(f["codes"])], str(family(f["codes"])), -f["from"]))


rows = table(brands)
data = {"brands": rows, "hotels": table(hotels), "common": common(rows)}
sound = table(audio, AUDIO_BUTTONS)


def write(name, content):
    (OUT / name).write_text(json.dumps(content, separators=(",", ":"), ensure_ascii=True) + "\n", encoding="ascii", newline="\n")
    print(name, (OUT / name).stat().st_size // 1024, "KB")


write("tv-codes.json", data)
# The nameless ones are cheap soundbars sold under many brands, so they belong with the common codes.
write("audio-codes.json", {"brands": sound, "common": common(sound) + merge(nameless, AUDIO_BUTTONS)})
print("audio:", len(sound), "brands;", sum(len(b["families"]) for b in sound), "families;",
      [(b["name"], [(f["from"], *f["codes"]) for f in b["families"]]) for b in sound if b["name"] in ("Samsung", "Sonos", "Bose", "Yamaha")])
print( len(data["brands"]), "brands;", sum(len(b["families"]) for b in data["brands"]), "families")
print("dropped brands:", sorted(set(brands) - {b["name"] for b in data["brands"]}))
for b in data["brands"]:
    print(f"{b['name']}({len(b['families'])})", end=" ")
print("\nhotels:", [(h["name"], [len(f["codes"]) for f in h["families"]]) for h in data["hotels"]])
for name in ("Hisense", "Samsung", "LG", "Sony", "Roku TV"):
    b = next(b for b in data["brands"] if b["name"] == name)
    print(name, [(f["from"], len(f["codes"]), f["codes"].get("volup", "?")[:30]) for f in b["families"]])
print("common:", len(data["common"]), "with", len({family(f["codes"]) for f in data["common"]}), "different first codes")
