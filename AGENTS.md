# Android widgets: guide for coding agents

**Both Android widgets control real devices.** Robo Widget starts Roborock routines and pauses, resumes or docks the vacuum. Hue Widget switches rooms, recalls scenes and schedules lights off on a Philips Hue Bridge.

## Read what the task needs

| Task | Read |
|---|---|
| Robo behavior | [docs/spec.md](docs/spec.md). It wins over every other Robo document |
| Hue behavior | [Hue Widget in docs/architecture.md](docs/architecture.md#hue-widget) and the sending rules below |
| Finding your way in the code | [docs/architecture.md](docs/architecture.md) |
| Roborock network or protocol | [docs/roborock-api.md](docs/roborock-api.md) |
| Anything visual | [DESIGN.md](DESIGN.md). For Robo, also read "Look" in the spec |
| What Robo Widget is for | [PRODUCT.md](PRODUCT.md) |
| Picking up open work | [docs/next-steps.md](docs/next-steps.md). Claim a task there before starting |

## Robo sending rules

1. **Nothing sends twice.** No retries at any layer: OkHttp, MQTT, WorkManager.
2. **Nothing sends late.** 20 seconds after the tap, the answer is no.
3. **Never claim success without a clear reply.** No reply, or one we can't read, is "Check vacuum".
4. **When in doubt, Play/Pause pauses.** It must never start a new clean.
5. **Pause and Dock stay available,** also when storage is damaged.
6. **No network except on log in, Refresh and a tap.** No polling.
7. **No secrets in logs, errors, tests or commits:** email, tokens, device ids, keys, raw server replies.

The exact rules and their exceptions are in the spec, "Sending rules".

## Hue sending rules

- Never repeat a change that may have reached the Bridge or replay a restarted job. Rediscovery is allowed only if the first attempt could not send. Keep the 20-second tap deadline and check it before sending.
- Read a room's current state before toggling it. A partly lit room counts as on.
- Show success only after a clear Bridge reply. Use “Check lights” when a change may have reached the Bridge and the reply is unclear.
- All off only switches lights off. After a confirmed off, it can also cancel the app's timer. The Bridge runs the countdown.
- Hue can refresh room state in the background. These jobs only read. Keep Bridge traffic on local Wi-Fi and require the paired Bridge identity and certificate.
- Keep Bridge keys, addresses, IDs, certificates and raw replies out of logs, errors, tests and commits that could expose real device data. Use synthetic fixtures.

## Build and test

JDK 17 and Android SDK 36; see the [README](README.md).

```sh
./gradlew :robo:testRealDebugUnitTest :robo:assembleRealDebug :robo:assembleDemoDebug :robo:assembleRealRelease :robo:lintRealDebug
./gradlew :hue:testRealDebugUnitTest :hue:testDemoDebugUnitTest :hue:assembleRealDebug :hue:assembleDemoDebug :hue:assembleRealRelease :hue:lintRealDebug
./gradlew :widgetkit:testDebugUnitTest
```

The apps are in `robo/` and `hue/`. Keep device logic in its app module. The shared library in `widgetkit/` draws the cards and provides theme, repaint and storage helpers.

Release builds remove unused code and resources, so keep both `assembleRealRelease` tasks in the check. They only prove that the apps build: after changing how taps or workers start, also tap the keys in a demo release build on an emulator. Keep the Glance `ActionCallback` constructor rule in each app's ProGuard file. Glance creates the tap callback by class name.

- Try interface changes in the appropriate demo app on an emulator. Both demos omit Internet permission.
- Never run the real Robo app's keys, or the scripts in `phase1/`, without the owner's permission: they move a real vacuum.
- Get the owner's permission before real Hue discovery, pairing, or any real light command. Real discovery on an emulator can still reach the local network.
- Pass `-s SERIAL` to `adb`, so an install never lands on the wrong device. Quote it: a phone on Wi-Fi can have a space in its serial.
- Known lint warnings: newer library versions exist, AES-ECB (the vacuum's protocol needs it), and a few KTX suggestions.

## This repo is public

Everything committed here can be read and copied by anyone, for good.

- `main` is the only long-lived branch. Work on a branch, and merge or push only with the owner's OK.
- Commit with a GitHub noreply address, never a personal or work email. Check with `git config user.email`. Leave signing off if the key carries a personal address.
- Before a push, scan with `gitleaks git .`. Four known hits are fake: two in `DemoBackend.kt`, one in `ProtocolTest.kt`, one in `mqtt_vectors.json`.
- gitleaks doesn't know private names. Also look for local paths, real room names, screenshots of a real account, and private package servers in lockfiles.

## Working here

- Behavior changed? Update the spec in the same commit, and add a test that fails without the change.
- Colors, type, sizes or key states changed? Update `DESIGN.md`, and the screenshots in `docs/screenshots/` if they no longer match.
- Decisions marked "(Ben)" or "Chosen by Ben" belong to the owner. Ask before changing them.
- Match the existing style: small files, comments that say why, plain words in the interface.
- `docs/explorations/` holds earlier design directions. Only `app-icon.svg`, `widget-dynamic-color.html` (option 2, color in light), `widget-graphite.html` with `gen_graphite.py` (keys), `widget-tiles.html` and `gen_tiles.py` describe the current Robo widget. For Hue, use `HueCard.kt` for current values.
