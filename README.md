# Android widgets

Two Android home-screen widgets, each its own app: Robo Widget for a Roborock vacuum, in `robo/`, and Hue Widget for Philips Hue lights, in `hue/`. They share the key drawing and theme in `widgetkit/`.

## Robo Widget

<img src="docs/screenshots/widget-wide-dark.png" alt="Robo Widget in Graphite: four routine keys above the Roborock logo, Play/Pause and Dock" width="500">

An Android home-screen widget for starting Roborock routines and pausing, resuming, or docking a protocol 1.0 vacuum. Use the app to sign in, choose routines, and change their names, emoji and order. The app uses stone neutrals and an orange accent in light and dark mode; the widget follows the wallpaper in light mode and uses Graphite in dark mode.

“Sent” means Roborock’s cloud accepted a routine. Check the vacuum before trying again if a button says “Check vacuum.”

> **This can start a real vacuum.** A tap sends a real command. The app never retries and never sends late, but Roborock's API is unofficial and nothing here is guaranteed. Use it at your own risk, and try the demo first.

## Hue Widget

Control two rooms and recall scenes from a Philips Hue Bridge on your home Wi-Fi. Each room key shows the last known On or Off state. Tap **All off** to turn off every light on the Bridge, or **5 min** to start a timer on the Bridge. Tap the timer again to cancel it.

> **This can switch real lights.** Try Hue Demo first. If a key says “Check lights,” check what happened before tapping again. The room display can lag behind changes made from a wall switch or another app.

## Build and install

There is no ready-made download: you build it yourself. The phone needs Android 12 or later.

Use JDK 17 and Android SDK Platform 36 with Build Tools 36.0.0. Set `ANDROID_HOME` to your SDK directory or set `sdk.dir` in your local, untracked `local.properties`. The checked-in wrapper downloads Gradle 9.9.4 and verifies its checksum.

```sh
./gradlew :robo:testRealDebugUnitTest :robo:assembleRealDebug :robo:assembleDemoDebug :robo:assembleRealRelease :robo:lintRealDebug
./gradlew :hue:testRealDebugUnitTest :hue:testDemoDebugUnitTest :hue:assembleRealDebug :hue:assembleDemoDebug :hue:assembleRealRelease :hue:lintRealDebug
./gradlew :widgetkit:testDebugUnitTest
```

Both apps use the shared Android library in `widgetkit/`. The apps live in `robo/` and `hue/`, with separate real and demo variants. The release tasks check that the minified variants build.

Choose the APK for the app you want to install and substitute your target's serial for `SERIAL`.

```sh
adb -s SERIAL install -r robo/build/outputs/apk/real/debug/robo-real-debug.apk
adb -s SERIAL install -r hue/build/outputs/apk/real/debug/hue-real-debug.apk
```

Open **Robo Widget**, sign in using the code Roborock emails you, then choose **Add widget**. The launcher may also offer the widget in its widget picker.

For **Hue Widget**, join your home Wi-Fi, search for your Bridge or enter its address, then press the physical pairing button when prompted. Pick two rooms and assign scenes made in the Philips Hue app to your widget keys. Use **Add widget** to pin it. An unassigned scene key opens its setup in the app.

## Demos

Start an emulator such as `Pixel_7a` and install either demo. Both use simulated devices and omit Internet permission.

```sh
adb -s EMULATOR_SERIAL install -r robo/build/outputs/apk/demo/debug/robo-demo-debug.apk
adb -s EMULATOR_SERIAL install -r hue/build/outputs/apk/demo/debug/hue-demo-debug.apk
```

Open **Robo Demo**, enter dummy text in the email field and any digits for the code, then pin the widget. Corridor succeeds, Upstairs fails, Bathroom returns “Check vacuum,” and Kitchen takes six seconds before succeeding. The fake vacuum starts out cleaning, so Play/Pause alternates between Paused and Resumed (a second tap within 3 s of Paused stays Paused, and a tap within 10 s of Resumed pauses); after Dock it says “Nothing running.” The demo gateway uses fake data and has no network access.

Open **Hue Demo**, select a simulated Bridge and wait for pairing to finish. Use Bedroom and Upstairs as the two rooms, then pin the widget. Gaming simulates a refusal, Film returns “Check lights,” and Productivity is slow. The demo timer runs for 30 seconds.

## Documentation

- [Robo spec](docs/spec.md): what it does and why, including the rules that keep it from starting the vacuum by accident
- [Architecture](docs/architecture.md): both apps, the shared kit and what happens on a tap
- [Roborock's API](docs/roborock-api.md): the calls it makes, and what to check if Roborock changes them
- [Design system](DESIGN.md) and [product summary](PRODUCT.md)
- [Next steps](docs/next-steps.md): open work
- [Guide for coding agents](AGENTS.md)

## License

[Apache License 2.0](LICENSE). It does not cover Roborock's name or logo. Libraries, fonts and adapted code keep their own licenses; the adapted code and the font are listed under Credits.

## Unofficial device integrations

This personal project has no affiliation with Roborock or Philips Hue. Robo Widget uses Roborock's unofficial cloud API, which can change or stop working at any time. It supports protocol 1.0 vacuums and has only been used with a Qrevo Curv. Hue Widget talks directly to a Hue Bridge over local Wi-Fi.

## Credits

The HTTP login, home, scene and Hawk code and protocol 1.0 MQTT framing, topics and RPC handling were adapted from [python-roborock 7.41.0](https://github.com/python-roborock/python-roborock) under the [Apache License 2.0](third_party/python-roborock/LICENSE). The MQTT client is [Eclipse Paho Java 1.2.5](https://github.com/eclipse-paho/paho.mqtt.java), available under the Eclipse Public License 2.0 or Eclipse Distribution License 1.0.

The app and widget use [Inter](https://rsms.me/inter/) under the [SIL Open Font License 1.1](third_party/inter/OFL.txt).
