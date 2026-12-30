# Robo Widget: spec

Status: built, and in use on one phone. Decisions marked (Ben) were made by the owner, Ben Marini; ask before changing them. The rest are open to better ideas.
API calls, signatures, error codes and rate limits: [roborock-api.md](roborock-api.md). How the code is laid out: [architecture.md](architecture.md).

## Why
Start a Roborock routine, or pause, resume and dock the vacuum, with one tap from the home screen,
without opening the Roborock app. Made for personal use and tested with one vacuum (Qrevo Curv, model a135, protocol 1.0). Needs Android 12 or later.

**Anti-goals:** starting the vacuum when nobody meant to; claiming something worked when we don't know; draining battery.

## Decisions
- Routines plus Pause, Resume and Dock in version one (Ben). Pause and Resume share one Play/Pause key (Ben, 2026-12-24, replacing separate buttons): the widget doesn't poll, so the app reads the vacuum's status at the moment of the tap. Dock has its own key.
- Pause, Resume and Dock go through Roborock's cloud MQTT, not local Wi-Fi (Ben).
- Kotlin, Compose, Glance, WorkManager, DataStore, OkHttp, kotlinx.serialization. App module `robo/`, sharing `widgetkit/` with Hue Widget, package `design.youcancallmeben.robowidget`, minSdk 31, target/compile 36 (higher compile only if a library demands it).
- Eclipse Paho MQTT v5 client (the Python library speaks MQTT 5).
- Two product flavors: `real`, and `demo` (applicationIdSuffix `.demo`, label "Robo Demo") whose gateway is fake and never opens a network connection. Demo lets us test every state on an emulator.

### Approaches considered
| | For | Against |
|---|---|---|
| Native app talking to Roborock's cloud (picked) | works anywhere, no server | depends on an unofficial API |
| Home Assistant plus its widget | maintained by others | needs an always-on server |
| Local Wi-Fi control | faster | only at home, more code, routines need the cloud anyway |

## Sending rules (the important part)
One `Gateway` interface: `runRoutine(id)`, `playPause()`, `dock()`, plus login and refresh calls. Every send returns one of:

| Outcome | Meaning | Button text |
|---|---|---|
| Accepted | Routine: cloud replied `success == true` | Sent |
| Confirmed | Control: vacuum replied `ok` with our request id | Paused / Resumed / Docking |
| Refused(reason) | Clear refusal, or certainly never sent | Failed, or the reason if short: No internet / Log in / Nothing running |
| Unconfirmed | It may have arrived: timeout, connection lost after sending began, or a reply to a routine that we can't read | Check vacuum |

1. **Never send twice.** No automatic retry at any layer: OkHttp `retryOnConnectionFailure(false)`, no redirects followed for the execute call, MQTT QoS 0 and no auto-reconnect, worker never returns `Result.retry()`.
2. The worker commits an "attempted" marker for its work id to disk **before** any network call. If it starts and finds its own marker, the process died mid-send: report Unconfirmed, don't send.
3. **Never send late.** The tap time travels with the job. If the worker starts more than 20 s after the tap (Doze, reboot), don't send: Refused("Too late, tap again"). So no WorkManager network constraint: check connectivity at start and refuse with "No internet".
4. Jobs are expedited unique work (`RUN_AS_NON_EXPEDITED_WORK_REQUEST` fallback, policy KEEP).
   - All routines share one unique name, so a second routine tap while one is being sent is ignored. After Accepted, taps on that same routine are ignored for 10 s.
   - Play/Pause and Dock each have their own unique name. **Neither is ever blocked by anything except the same button already sending**, and for Play/Pause one more tap waits (see 6). No cooldown on them, apart from the double-tap rule in 6.
5. Overall limit 20 s per job (HTTP call timeout 15 s; MQTT connect 10 s, reply 10 s).
6. **Play/Pause** asks `get_status` once (up to 3 s), then sends at most one command. **When in doubt, it pauses.**
   - **Resume** only when a paused job is certain: `state` is 2, 3 or 10 (off the dock, idle, paused), and `in_returning == 1` → `app_charge`, else `in_cleaning` 1 → `app_start`, 2 → `resume_zoned_clean`, 3 → `resume_segment_clean`. It must never start a new clean.
   - **Nothing running**, and nothing sent, only when that is certain: `state` is 2, 3, 8, 10 or 100 and both `in_cleaning` and `in_returning` are 0.
   - **Pause** (`app_pause`) in every other case: cleaning, returning, unknown states or values, missing fields, an unreadable reply, or no status reply in time.
   - **Double tap:** for 3 s after a confirmed Pause, a tap may not resume; it shows "Paused" again. A tap right after a Resume pauses at once.
   - **Just sent:** the vacuum's status may lag behind whatever we just sent, so for a short while it can't be trusted to allow a resume. "Just sent" means from the moment a command leaves until 10 s after its answer or timeout. It covers anything sent or possibly sent; a clear refusal doesn't count. If the app dies while a command is open, that command counts for 30 s from when it left.
     - After a **routine or resume**: a tap only pauses, never resumes, never says "Nothing running".
     - After a **Dock**: a tap never resumes. It pauses, or says "Nothing running" when that is certain.
     - After a **routine**, `ok` to the pause only counts as "Paused" if the status just read showed the vacuum cleaning (`in_cleaning` 1 to 3 and `state` not 2, 3, 8, 10 or 100). Otherwise the routine may still begin: show "Check vacuum", and the routine still counts as just sent.
     - A Pause that counts as "Paused", or a confirmed Dock, ends an earlier start, but not a routine whose answer is still open.
   - **Tap while a Play/Pause is still being sent:** never lost. One such tap waits (further ones are ignored), runs when the first ends, only ever pauses, and keeps its own 20 s limit.
   - A job that Android runs again after it was cut off never resumes and never starts a routine. While it waits for that rerun it doesn't count as sending: a new tap on the same key (Dock too) replaces it. A Play/Pause tap that does so only pauses.
   - The resume branch keeps all of Resume's guards: a later Dock, Play/Pause or routine tap cancels it, checked at the last moment before sending. The pause branch keeps Pause's: only the 20 s limit applies.
   - Failing to write the tap or the attempt marker: the pause branch still sends, the resume branch doesn't.
   - A routine still waiting to be sent is cancelled by a later Play/Pause or Dock tap, as before.
   - (Tested on the real vacuum 2026-12-24: a paused room clean later reports state 2, not 10, and still resumes. Docking ends the job, so it can't be resumed.)
7. After `ok`, don't re-read status.

### Button states on the widget
Idle → Sending → result. Success shows for about 4 s, failures for about 60 s, then idle. State is stored with a timestamp and `Sending` older than 30 s renders as "Check vacuum", so a killed process can't leave it stuck. Before sending, enqueue one delayed clean-up job (about 35 s) that re-renders; one more after a failure. No periodic work, `updatePeriodMillis=0`.
Also re-render on app open and boot (Glance does this through `onUpdate`).

## Data
- **Secrets** (login token, rriot, device id `duid`, `local_key`, email, server URL): one JSON blob, AES-256-GCM, key in Android Keystore, fresh IV each write, file in `noBackupFilesDir`. Can't decrypt → delete and ask to log in again, never crash.
- **Settings** (routines: id, original name, label, icon, visible, order; button states; attempt markers; rate-limit timestamps): DataStore. Refresh keeps the user's names, emoji, order and visibility by routine id, appends new routines as visible, removes missing ones.
- `allowBackup=false`, plus data extraction rules excluding everything.
- No logging of replies, headers, URLs with query, email, ids or tokens. No HTTP logging interceptor. Exceptions shown to the user are mapped to our own text, never raw server messages.
- Follow the rate limits in roborock-api.md, stored on disk: login code and device list.
- Network calls only on: log in, Refresh, a button tap.

## Login and refresh
Port `auth.py` / `_base.py` / `homes.py` / `scenes.py` (v4 flow plus the v1 fallback when country is missing, and next region on 3030). `header_clientid`'s device identifier is generated once per install and stored with the secrets.
The API host comes from `rriot.r.a`, the MQTT host from `rriot.r.m`; require https and TLS, refuse otherwise.
After login: home id → devices (`/v3/user/homes/{id}`, own devices then received ones) → choose the vacuum with `pv == "1.0"` (if several, let the user pick) → its routines.
Mapped messages: the error codes in roborock-api.md. Unknown code: "Roborock refused this (code N)". A routine the cloud clearly refuses: "Failed. Refresh routines or log in again." A reply we can't read says neither yes nor no, so it is Unconfirmed: "Check vacuum" (Ben, 2026-12-25, replacing "Failed").

## Look
### Widget
Everything is a big key. Default and wide sizes show the routines with Outline icons on top (Ben). Log in or Choose routines takes that row when needed. The bottom row holds the logo, Play/Pause (two columns) and Dock. The door, up arrow, toilet and cutlery represent Corridor, Upstairs, WC and Kitchen. The up arrow also draws for 🔼, ⏫, 🔝 and ☝️ in any skin tone. Use the saved emoji when no matching drawing exists. Chosen by Ben on 2026-12-24, replacing the round control and the key pad. The picture is `docs/explorations/widget-tiles.html`; reverse its rows for default and wide sizes with the key shapes from option 01 in `widget-graphite.html` (Ben).

- **One key size** (Ben, 2026-12-26, replacing "Always landscape"): both widgets draw keys 72.5dp high with 11dp card margin, 5dp between keys, 9dp between rows, 26dp icons and 10dp text. A smaller widget shows fewer keys and a bigger one shows more; keys don't shrink. The card is as high as its rows, centred in the space the launcher gives, fully transparent and not tappable around it. It is scaled down only when not even one row fits (under 94.5dp high) or the widget is under 116dp wide.
- **Rows that fit:** one below 176dp high, two below 257.5dp, three below 339dp, then four. Robo has at most two.
- **Default** (space 200 to 299dp wide): card as wide as the space, at most 226dp. Icons and emoji only.
- **Wide** (300dp and up): card as wide as the space, at most 356dp, with a name under every icon and emoji. A name that doesn't fit gets smaller, then "…".
- **Narrow** (under 200dp): controls only, card 116 to 146dp: Play/Pause across the top, logo and Dock below.
- **Short** (one row): controls only, logo, Play/Pause and Dock. There is then no routine key and no "Log in" or "Choose routines" key. A short and narrow widget shows just Play/Pause and Dock, equally wide: three keys would be too narrow to hit, and the logo is the one that sends nothing.
- **Always there:** Play/Pause and Dock, at every size. A key that isn't drawn can't be tapped.
- **All sizes:** card radius 18dp, key radius 8dp. A thin top highlight and a 4dp lower edge give the keys depth.
- **Color:** the card and keys follow the wallpaper; see "Widget color" below.
- **Logo key:** white mark on red (`#E90027` to `#C90022`), first in its row. It opens `com.roborock.smart`; if it isn't installed, it opens ours. Needs a `<queries>` entry. Content description "Open the Roborock app". It works in every state and never sends anything. Our own app opens from the launcher and from the "Log in" and "Choose routines" keys.
- **Routines:** the first four visible ones, in the user's order, sharing the row evenly when there are fewer. With more than four visible, the app says that the widget shows the first four.
- **Text:** text on keys stops growing at 1.15x. The full name and state are always in the content description.
- **Rendering:** the card is drawn as stacked bitmaps (see "Widget color") in Inter (emoji in the system emoji font) with transparent tap zones and content descriptions on top. Zones never overlap and split the gaps between keys. A widget can't run code on finger-down, but the launcher can animate: each key's face, icon, words and highlight are bitmaps of their own inside its tap zone, over a card that holds the ring and lower edge.
- **Press:** a touched key goes down 4dp at once, all the way onto its lower edge, and its whole face gets 16% darker (Ben, 2026-12-26: a stronger visual press, because a widget can't vibrate on finger-down). On release both go back, after 90 ms and over 80 ms, so that a quick tap still shows. There is no ripple, and no app code runs. It says only that a finger is there, not that anything was sent. At the launcher's touch and hold delay (400 ms by default) the key comes up and the widget is picked up, which a widget can't change. In a scrolling launcher the press may start about 100 ms after the touch.

- **Click:** every key that reaches the app makes a soft click as the tap arrives, Play/Pause, Dock and routines alike, also when the tap is then ignored or refused. Silent when the ringer is on silent or vibrate. It is an interface sound, so music is neither paused nor turned down. Best effort: it plays on its own thread and can't delay, fail or repeat a command. The logo, "Log in" and "Choose routines" keys are opened by Android without running our code, so they stay silent. So does every key on Android 17 and later, which mutes sound from an app with no screen or foreground service. The samples are made in `widgetkit`'s `KeyClick.kt`, shared with Hue Widget.
- **Tick:** the same keys give one light vibration tick at the same moment (Ben, 2026-12-26). It also ticks when the ringer is on vibrate or silent. It counts as a physical button's vibration, because Android ignores touch vibrations from an app with no screen open. So it follows the phone's hardware feedback setting, not its touch vibration setting. Best effort, like the click. Android 12 has no such kind, so keys don't tick there.

| State | Every key, routine or control |
| --- | --- |
| Sending | The key stays up, its face slightly darker, with "Sending" under the icon; Play/Pause switches to "Pausing" or "Resuming" once it knows which, Dock says "Docking" |
| Success | Orange dot in the top right corner, and "Sent" / "Paused" / "Resumed" / "Docking" in `#9A3A0C` by day or `#FFAB73` at night |
| Failure | Inverted: dark face by day, ivory face at night, contrasting text and the reason, on up to two lines |

The state text takes the place of the name in the wide size, and appears under the icon in the others.

- Reasons: "Check vacuum" (unconfirmed), "No internet", "Log in again", "Nothing running" (Play/Pause only).
- How long each state shows: see "Button states on the widget". An old "Paused" would be false once the vacuum moves.
- Orange `#F26A2A` only marks what just happened, and always comes with a word.
- Logged out: one wide "Log in" key in place of the routines, opens the app. No visible routines: one wide "Choose routines" key, opens the app; the controls still work.

### Widget color
Light mode follows the wallpaper using system_accent2. To blend with it, the card is 88% opaque (Ben asked for this on 2026-12-26), so the wallpaper shows through; keys are solid, so the contrast of their text never depends on what is behind the widget. Dark mode uses Graphite (Ben, 2026-12-25). Android night mode selects the palette. The red logo and orange dot stay fixed.

Graphite uses a #242529 card, #505154 controls and matching routine keys. Failed keys invert to ivory with dark ink. Success words turn pale orange.

The launcher tints alpha masks using day and night resources, so color changes need no app launch or periodic updates. The card alone is tinted through its own view (`widget_card.xml`) with `src_in`: Glance tints with `setColorFilter`, which ignores the opacity of the color. The fixed bitmap holds the logo, emoji, highlights and status dot. Omit unused layers and keep the card within the ten children allowed by Glance.

The layers are `CardPart` in `widgetkit`'s `KeyArtwork.kt`, and the colors `res/color/graphite_*.xml` and `res/color-night/graphite_*.xml` there, shared with Hue Widget.
- **Size:** Android drops an update whose bitmaps take more than six bytes per screen pixel (15.5 MB at 1080x2400). Tests hold the largest layouts, both kinds of card, under that. Each layer is capped at 560,000 pixels, so denser screens draw slightly below their own sharpness. An update holds one card per size the launcher asks for (two on a phone); with more, as on foldables, `maxCardPixels` draws them softer so the update still fits.

### App
One screen, edge to edge, same materials as the widget: off-white, stone neutrals, Inter, rounded icons, one orange accent; light and dark. No dynamic color in the app; only the widget follows the wallpaper.
- Logged out: email → "Send code" → code → "Log in". Numeric keyboard, inline errors, busy state on the button, a way back to change the email. The code step survives leaving the app to read the mail.
- Logged in: vacuum name; an "Add widget" button (`requestPinAppWidget`); the routine list with, per row, emoji, name, visibility switch, move up / move down; tapping a row edits the name and the emoji (one emoji, typed on the keyboard). "Refresh routines" with its result. Last action with full sentence and time (e.g. "Kitchen: not confirmed. Check the vacuum before trying again."). Log out in the overflow menu, with confirmation.
- One line of help: "Sent means Roborock's cloud accepted it, not that the vacuum moved."
- The app does not start routines itself.

### App icon
Our own drawing: one white key from the widget, with Play/Pause and the orange dot, on stone `#E9E7E4`. Chosen by Ben on 2026-12-25, replacing Roborock's mark in neon on black, so that the app doesn't use their logo as its own. The picture is `docs/explorations/app-icon.svg`, drawn on the 108dp adaptive icon canvas; the options it was picked from are in `app-icon-options.html`. Its colors are fixed. Only when themed icons are on does Android color it to match the wallpaper, using a monochrome layer: the key with its symbol cut out. The red logo key on the widget stays: it opens Roborock's app, this icon opens ours.

### Default labels
Every routine has a name and an emoji, both editable in the app, and a refresh never overwrites an edited one.
- **Emoji:** ⬆️ for a routine whose Roborock name is "Upstairs" once "VM" and emoji are dropped (any case), whatever emoji that name has. Otherwise the first emoji in the Roborock name, exactly as written (whole grapheme, skin tone kept). Without one: 🚪 for "corridor", otherwise 🧹. An emoji chosen in the app always stays.
- **Name:** drop a leading "VM", then the emoji. If nothing is left, 🚽 becomes WC and 🧑‍🍳 Kitchen, ignoring skin tone. Any other emoji on its own: the emoji is the name. Use WC for Bathroom. Keep edited names. Capitalise the first letter. Two routines never silently share a default name: fall back to the full Roborock name. A saved name that the rules no longer give (an older version named a lone ⬆️) is kept until the routine is renamed in Roborock.
- If an edited name contains the routine's own emoji, the widget leaves it out of the label, because it is already on the key.

## Tests that must exist
Hawk vectors and `header_clientid` (roborock-api.md); MQTT credentials, request frames byte for byte, response decoding and bad checksum (`robo/src/test/resources/mqtt_vectors.json`); the resume table, including never sending when not paused; outcome mapping for HTTP (200 with `success:false`, non-JSON, 5xx, timeout after send, connect failure) with MockWebServer, asserting exactly one request; worker rules 2, 3 and 4; label parsing with names as Roborock sends them, stray spaces included ("VM corridor ", "VM ⬆️ upstairs", "VM 🚽 ", "VM 🧑‍🍳      "); refresh merging; expiry of button states.

## Out of scope
Vacuum status display, battery, maps, several vacuums at once, Play Store, polling.
