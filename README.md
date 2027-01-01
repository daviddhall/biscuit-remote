# Biscuit Remote: an unofficial Android app for the PUCK 2

Biscuit Remote is a free Android app for the SmashToast PUCK 2 (getpuck.com), the little gadget that takes button presses from your phone over Bluetooth and sends them to your TV as infrared.

The old PUCK app is gone from Google Play. If you still have your puck, Biscuit Remote makes it work again.

<img src="docs/remote.png" width="270" alt="The Biscuit remote: power, volume, arrows, channels and a row of streaming buttons">

## What it does

- Has codes for 114 TV brands and 7 hotel TV systems.
- Remembers several TVs.
- Changes the volume with your phone's volume buttons while the app is open.
- Can send volume and mute to a soundbar or receiver instead of the TV. This part is new and hasn't been tried on a real soundbar, so I'd love to hear how yours does.
- Works without internet. There is no account and it collects nothing. The app doesn't even ask Android for internet access. The only way I hear from you is if you fill in the form below.

## What you need

- **A PUCK 2.** PUCKmed and PUCKpro are closely related and should work too. The first PUCK from 2014 may not.
- **A phone with Android 12 or newer.**

There is no iPhone version, but the old PUCK app for iPhone was still in the App Store in December 2026.

## Install it

Biscuit Remote isn't on Google Play, so you download it here.

1. On your phone, open the [latest release](../../releases/latest).
2. Under **Assets**, tap the file that ends in `.apk`. You don't need the source code files.
3. Open the downloaded file. Android asks whether your browser may install apps. Allow it, then go back and tap **Install**.
4. Android may warn that it doesn't know this app. That's because it doesn't come from Google Play.

The app can't update itself. New versions appear on the same page.

## Set up your TV

1. Close the old PUCK app if you still have it. Only one app can use the puck at a time.
2. Open Biscuit Remote and let it find nearby devices when Android asks. A small green light on top of the puck shows which one it found.
3. Pick your TV's brand and test one button. If the TV doesn't react, tap **No** and the app tries the next set of codes.

If the volume works but other buttons don't, tap **Try other codes** at the bottom of the remote. You can flip through the sets and keep the best one.

## Tell me how it went

Did it work with your TV, soundbar or hotel room? Did it not? Both help the next person, and I can only try the TVs I own.

Tap **Tell me if it works** in the app, or [fill in the short form](https://docs.google.com/forms/d/e/1FAIpQLSdUG6JFYND1_R8pE3B5C-l_50KJAn7zCyjD5JuUr6JByuRSKA/viewform). You don't need an account, and I don't ask for your name or email.

If you use GitHub and would like an answer, [report it here](../../issues/new?template=device-report.yml) instead. Those reports are public.

## Good to know

Biscuit Remote is an unofficial hobby project. It isn't made or supported by SmashToast, the company behind PUCK. Brand names belong to their owners and only say which TVs a code is for.

It was written with a lot of help from AI (Claude), and tested on a real puck and a real TV. It comes without any warranty.

## For developers: build it yourself

You need the Android SDK and Java 17 or 21. Then run `./gradlew testDebugUnitTest assembleDebug`.

To use the app without a puck, install that debug build on an emulator and run
`adb shell am start -n io.github.daviddhall.biscuit/.MainActivity --es puck near`. That gives you a pretend puck. Others are slow to answer, have a low
battery or belong to the neighbour: see `app/src/debug/java/io/github/daviddhall/biscuit/PickRadio.kt`.

`python tools/journey.py emulator-5554 out` walks through the app with those pucks and writes down every step.

## Credits and license

- The app's code is under the [MIT license](LICENSE).
- The TV codes come from [Flipper-IRDB](https://github.com/Lucaslhm/Flipper-IRDB) and are not covered by that license. See [TV-CODES.md](TV-CODES.md).
- The button icons are Google's [Material icons](https://github.com/google/material-design-icons), under the [Apache 2.0 license](docs/apache-2.0.txt).
