# Biscuit Remote: an unofficial Android app for the PUCK 2

A free Android remote app for the SmashToast PUCK 2 (getpuck.com), the little gadget that takes button presses from your phone over Bluetooth and sends them to your TV as infrared (IR).

The old PUCK app is gone from Google Play. If you still have the puck, Biscuit Remote makes it work again.

<img src="docs/remote.png" width="270" alt="The Biscuit remote: power, volume, arrows, channels and a row of streaming buttons">

## What you need

- **A PUCK 2.** That's the one Biscuit is made for and tested with. PUCKmed and PUCKpro should work too, but nobody has tried them yet. The first PUCK from 2014 is unknown.
- **A phone with Android 12 or newer.** It was tested on a Galaxy S25 Ultra. Nobody has tried it with a puck on Android 12 yet.

There is no iPhone version. The old PUCK app for iPhone was still in the App Store in December 2026. We haven't tried it.

## Install it

1. On your phone, open the [latest release](../../releases/latest) and download the `.apk` file.
2. Open the file. Android asks whether your browser may install apps. Allow it, then go back and tap Install.
3. Android may also warn that it doesn't know this app. That's because it doesn't come from Google Play.
4. Close the old PUCK app if you have it. Only one app can use the puck at a time.
5. Open Biscuit Remote. It finds your puck (a small green light on top shows which one), asks for your TV's brand, and has you test one button. If the TV doesn't react, tap No and it tries the next set of codes.

If the volume works but other buttons don't, go to Settings, "The TV isn't reacting", "Try other codes". You can flip through the code sets on the remote itself and keep the best one.

## What it does

- Works with 114 TV brands and seven hotel TV systems.
- Remembers several TVs.
- Can send volume and mute to a soundbar or receiver instead of the TV (68 brands). This is new and nobody has tried it on a real one yet. If you do, [tell us](../../issues/new) what works.
- Your phone's volume buttons change the volume while Biscuit is open.
- Works without internet. There is no account and it collects nothing. The app doesn't even ask Android for internet access.

## It doesn't work with my TV

[Open an issue](../../issues/new) and tell us:

- the brand and model of the TV
- which buttons work and which don't
- your phone and its Android version
- the technical log (Settings, About Biscuit Remote, Technical log)

## Good to know

Biscuit Remote is unofficial. It isn't made or supported by SmashToast, the company behind PUCK. Brand names belong to their owners and only say which TVs a code is for.

It was written with a lot of help from AI (Claude), and tested on a real puck and a real TV. It comes without any warranty.

## Build it yourself

You need the Android SDK and Java 17 or 21. Then run `./gradlew testDebugUnitTest assembleDebug`.

To use the app without a puck, install that debug build on an emulator and run
`adb shell am start -n io.github.daviddhall.biscuit/.MainActivity --es puck near`. That gives you a pretend puck. Others are slow to answer, have a low
battery or belong to the neighbour: see `app/src/debug/java/io/github/daviddhall/biscuit/PickRadio.kt`.

`python tools/journey.py emulator-5554 out` walks through the app with those pucks and writes down every step.

## Credits and license

- Our code is under the [MIT license](LICENSE).
- The TV codes come from [Flipper-IRDB](https://github.com/Lucaslhm/Flipper-IRDB) and are not covered by that license. See [TV-CODES.md](TV-CODES.md).
- The button icons are Google's [Material icons](https://github.com/google/material-design-icons), under the [Apache 2.0 license](docs/apache-2.0.txt).
