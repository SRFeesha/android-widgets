# Next steps

Open work, for people and agents working at the same time. Last checked 2026-12-30.

**This repo is public.** Keep names, addresses, room setups, device ids and keys out of this file.

## How to share the work

1. Run `git fetch`, then `git branch -a`. A branch named `task/<id>` means someone has that task.
2. Claim a task by creating its branch, such as `task/hue-doc`, in its own worktree. One task per branch.
3. Check "Waits for" first. Don't start a task whose blocker is still open.
4. When it's done, tick it here in the same commit and add how it was checked. Add new work you find.
5. Ask the owner before any push to GitHub, and before changing the repo's name or the apps' scope.

One phone and one vacuum are shared. Before installing, check which build is on the phone and tell the other sessions. Only one agent may test on the vacuum at a time.

## Where things stand

- **Both widgets are here:** Robo Widget in `robo/`, Hue Widget in `hue/`, and what they share in `widgetkit/`.

## Finish the move

Each of these waits for the one above it.

- [x] **`screenshots`:** retake the screenshots in `docs/screenshots/` and both apps' widget previews from the demos, where they no longer match (2026-12-30: retaken or edited from demo renders, all images checked by eye)
- [x] **`checks`:** all tests, debug and release builds and lint for every module (see the [README](../README.md#build-and-install)), and both demos on an emulator. Never run the real Hue app's Bridge search on an emulator: it reaches the real network (2026-12-30: all tests, builds and lint pass; every key tapped in both demo release builds on an emulator, before the review's Hue fixes)
- [x] **`review`:** adversarial review, by a model that wrote none of the part it reviews. Fix what is real, and list what was rejected and why (2026-12-30: Codex reviewed Claude's lines and every fix, Claude reviewed Codex's lines. 17 findings, 12 fixed, 5 rejected:
  - Another app naming its schedule `hue-widget-off` would have it deleted: the name is specific to this app
  - A new room shows "Off" before its first read: listed below
  - The tap broadcast isn't marked as foreground: not reproduced
  - A list with an unnamed schedule can raise a stray timer warning: a Bridge names its schedules
  - A tap job restarted after switching Bridge can write "Check lights" on the new one: rare, and nothing is sent)
- [x] **`vacuum-test`:** run it once on the new build. Needs the owner's permission. See below (2026-12-30: passed on the move's real build)
- [x] **`release`:** push, then install the new builds on the phone. Each needs the owner's OK (2026-12-30: installed for the vacuum test, then pushed with the owner's OK)

## Then

- [ ] **`spinner`:** show a spinner while sending, instead of the word "Sending"
- [ ] **`hue-timer`:** set the length of the off timer in the Hue Widget app
- [ ] **`hue-brightness`:** a brightness panel for Hue
- [ ] **`hue-doc`:** a public page about the Hue widget, `docs/hue.md`: what the keys do, the sending rules, the parts of the Hue API it uses, without details of the owner's home
- [ ] **`install-script`: one safe way to install on the shared phone**, such as `scripts/install-phone.sh`. Worktrees keep files apart, but every build of an app has the same app id, so each install replaces the last one.
  - [ ] Takes the APK and the device serial, and refuses to guess between devices
  - [ ] Keeps a note on the phone for each app: the build's sha256, commit, branch and time. It holds no names or account details
  - [ ] Before installing, compares the app on the phone with that note and with the caller's last install. If someone else installed a build since, or there is no note, it stops and shows what is there. Only an explicit option replaces it
  - [ ] Checks again before every retry, so a dropped cable can't hide someone else's install
  - [ ] Installs with `install -r` so the login and settings stay, never uninstalls, and checks the sha256 afterwards
  - [ ] Works for both widgets. Tested with two different builds on an emulator, then named in `AGENTS.md` as the only way to install on the phone

## Known and accepted

- [ ] **`double-tap-gap`:** if Android kills the app right after a double tap on Play/Pause, before the second job starts, the clean just paused could resume (`robo/src/main/java/design/youcancallmeben/robowidget/WidgetWork.kt`). Rare, and accepted for now. A fix needs `vacuum-test` afterwards

- [ ] **`reconnect-check-lights`:** if the same Bridge is connected again while a room, scene, dim or All off tap is unanswered, the key drops "Sending" without saying "Check lights"
- [ ] **`room-before-first-read`:** a newly chosen room shows "Off" until its first read. A tap reads the real state first

## The vacuum test

Needs the owner's permission. Start with the vacuum docked, watch its real status, and end with it docked. Read each key's position from the screen first: the widget can move.

| Tap | Expected | Then wait |
|---|---|---|
| A routine | It starts cleaning | until it cleans |
| Play/Pause | Paused | 20 s |
| Play/Pause | Resumed | 5 s |
| Play/Pause | Paused | 20 s |
| Dock | Heads home | 3 s |
| Play/Pause | Paused. Must not start cleaning | 20 s |
| Dock | Goes home and charges | |

Last passed on 2026-12-30, on the build with both widgets in this repo.

## Decided, don't reopen

- The Hue key for lights that are on stays a fixed yellow in version one.
- Tapping the empty space under a routine's name at large text sizes does nothing.
- A routine named only with an emoji is read out twice by a screen reader.
