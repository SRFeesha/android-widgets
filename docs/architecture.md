# Architecture

Both Android apps use the same widget drawing and setup theme. The [Robo spec](spec.md) defines the vacuum’s behavior.

Kotlin, Compose for the app screen, Glance for the widget, WorkManager for sends, DataStore for settings.

| Module | What it holds |
|---|---|
| `robo/` | Robo Widget: Roborock's login and protocol, routines, Play/Pause, every send guard, the logo key |
| `widgetkit/` | What any key widget needs: key drawing and wallpaper colors, the card and its tap zones, how long a state shows, repainting, encrypted storage, the app theme and Inter |
| `hue/` | Hue Widget: Bridge pairing, room and scene setup, timer, light commands and room reads |

Something goes in the kit only if both widgets use it, and the kit has no vacuum or light words. An app describes its keys as a `CardSpec` (rows of `KeySpec`), and `KeyCard` draws it and runs the app's action on a tap. `KeyArtwork.draw` is the only drawing path: the card with its rings and lower edges, and one stack of bitmaps for each key. Each stack sits in that key's Glance tap zone, where the launcher presses it along with the zone. The app's `Application` is a `KeyWidgetApp`, which redraws the widget when text size or density change.

## Build variants

Both app modules have `real` and `demo` flavors. The demo has its own application ID suffix, `.demo`, and uses a fake backend without Internet permission. Each module builds and tests independently. See the [README](../README.md#build-and-install) for Gradle tasks and APK paths. Both release builds use R8. Glance creates tap callbacks by class name, so preserve the keep rule for their constructors in each app's `proguard-rules.pro`.

## Robo Widget

### Source sets

| Folder under `robo/src/` | What it holds |
|---|---|
| `main/…/core/` | The rules and the protocol: no screens, no storage, easy to unit test |
| `main/…/` | Widget, app screen, storage, the send job |
| `real/` | Backend that talks to Roborock. The only flavor with network permission |
| `demo/` | Fake backend, "Robo Demo", for trying every state on an emulator |
| `realDebug/` | A receiver that takes a login over USB, for tests. Not in release or demo builds |
| `testReal/`, `testRealDebug/` | Unit tests, on the JVM with Robolectric |
| `test/resources/` | MQTT test vectors |

`FlavorModule` exists once per flavor and creates that flavor's `FlavorBackend`. `Graph` wires everything by hand, once per process.

### A tap, step by step

```
key on the widget
  → TapWidgetAction → tapWidget        ticks and clicks, records the tap, queues one job
  → SendWorker                         drops reruns and cooldowns, shows "Sending"
  → AppRepo.send → SendPlanner         marker on disk, 20 s limit, connection check
  → Gateway                            real or demo
      routine      → RoborockCloud     HTTP, signed with Hawk
      Play/Pause,
      Dock         → MqttTransport     one TLS session: at most a status read and one command
  → PublishGuard                       last check, right before the command leaves
  → Outcome                            Accepted, Confirmed, Refused or Unconfirmed
  → WidgetState → repaint              result on the key, then a clean-up repaint
```

The tap is noted in memory before anything waits, so a command that is just leaving can still see it. The guards run at the last moment for the same reason: checking only at the start would leave a gap.

### Where to look

| To change | Start in |
|---|---|
| When something may be sent | `core/SendPlanner.kt`, `WidgetWork.kt`, the guards in `DataStoreSettings.kt` |
| What Play/Pause decides | `core/PlayPause.kt` |
| Login, devices, routines | `core/RoborockCloud.kt`, `AppRepo.kt` |
| MQTT messages | `core/MqttTransport.kt`, `core/MqttFrames.kt`, `core/RpcCodec.kt` |
| Which keys there are at which size | `WidgetGrid.kt`, `RoboKeys.kt` |
| The key size, and how many rows fit | `widgetkit`: `KeyGrid.kt` |
| Where keys sit and what is tappable | `widgetkit`: `CardLayout.kt`, `KeyCard.kt` |
| How keys are drawn | `widgetkit`: `KeyArtwork.kt` |
| How a key goes down under a finger | `widgetkit`: `KeyCard.kt`, `res/layout/key_press.xml`, `res/animator/key_press.xml` (movement), `res/layout/key_shade.xml` and `res/animator/key_shade.xml` (darker face) |
| What a key says and does | `widgetKeys` in `RoboWidget.kt` |
| How long a state shows | `widgetkit`: `ButtonSnapshot.kt` |
| The tick and click a key makes | `widgetkit`: `KeyClick.kt` |
| Default names and emoji | `core/Labels.kt` |
| App screen | `MainActivity.kt`, colors in `widgetkit`: `AppTheme.kt` |

### Storage

| What | Where |
|---|---|
| Login secrets | `SecretsBox`, on the kit's `SecretsFile`: one AES-GCM file in `noBackupFilesDir`, key in Android Keystore |
| Routines, key states, rate limits, last action | DataStore `settings` |
| Attempt markers | DataStore `send_attempts` |
| Recent taps and sends | DataStore `send_taps` |

The three DataStores are separate so that a damaged one doesn't take the others with it. A damaged file is replaced with an empty one, or it would block every send for good.

### Rules the tests protect

| Rule | Tests |
|---|---|
| One request per tap, no retries, no redirects | `CloudTest`, `MqttExchangeTest` |
| Nothing sent late, or by a rerun that shouldn't | `SendSafetyTest`, `WidgetWorkerTest` |
| Play/Pause resumes only when certain | `PlayPauseTest` |
| Signatures and frames match the Python library | `ProtocolTest` |
| MQTT over a real TLS socket | `PahoLoopbackTest` |
| Login and refresh keep the user's choices | `LoginRefreshTest`, `RoutinesTest` |
| Failing storage doesn't block Pause or Dock | `WidgetWorkerTest` |
| Damaged storage files recover | `ReliabilityTest` |
| Key positions, tap zones, wording | `WidgetGridTest`, `NamingTest`, `widgetkit`'s `KeyGridTest` and `KeyCardTest` |

## Hue Widget

### Source sets and entry points

| Where | What it holds |
|---|---|
| `hue/src/main/` | Compose setup screen, Glance widget, jobs, persistence and device rules |
| `hue/src/real/` | Wi-Fi discovery and the HTTPS Bridge gateway. This flavor declares Internet permission |
| `hue/src/demo/` | Simulated pairing and light commands, with a 30-second timer |
| `hue/src/test/`, `testReal/`, `testDemo/` | Shared and flavor-specific JVM tests |

`HueActivity`, `HueScreen` and `HueViewModel` handle pairing and setup. A scene key's widget link opens its editor in the existing activity. Opening a key editor cancels an active reconnect flow. Room names and emoji are editable. By default a room called Upstairs gets the up arrow, and one without an emoji of its own 💡. A restored editor reads the Bridge again. The scene picker numbers duplicate names and disables Save if the selected scene has disappeared.

`HueGraph` wires the flavor's `Connector` and `HueGateway`. Real discovery uses mDNS on Wi-Fi, with manual address entry as an option. Pairing requires the Bridge's physical button. The app remembers the Bridge's identity and certificate for subsequent HTTPS calls. If the first attempt fails before sending, the real gateway can look up the same Bridge by ID and send at its new address with the same pinned certificate. If the certificate changes, the user must connect again.

`hueCard` takes the widget's size. It picks the rows that fit, puts them in columns when the widget is wide, and returns only the keys to be drawn, so a hidden key has no tap zone. A tap's URI names the key and target, not a position, so resizing doesn't change what an older tap means.

### A tap, step by step

```
HueWidget → HueCard → KeyCard
  Connect or unassigned scene → HueActivity
  device key → HueWidgetReceiver → tapHue → TapJob
      → HueActions → HueGateway (real or demo)
      → TapResult → HueStore → repaint
```

Each device key sends an explicit broadcast to the app's private receiver. The receiver notes the time of the tap, then ticks and clicks (`keyClick` in `widgetkit`, on its own thread, so sending never waits for it); keys that open the app don't reach it and are silent. Its URI identifies the rendered key, session and target by their fingerprints. A stale tap cannot take on the meaning of a replacement scene or an expired countdown. The old Glance callback only repaints.

`TapJob` uses unique work per key and skips taps while that key is sending. All off and timer jobs share a lock until the local countdown reflects the result. Restarted work reports “Check lights” without replaying the command. The worker checks the 20-second deadline before a change. The real client checks again after connecting, before writing request headers.

Room keys read fresh state before sending the opposite. If any light is on, the tap turns the room off. Scene keys recall the assigned scene. The dim key beside the second room reads that room's lights and sets each lit one, scaled by the same factor, so the brightest lands on the next of 25, 50 and 75%. All off turns every light off and then attempts to cancel the app's timer after a confirmed off. A timer tap starts or cancels an off schedule on the Bridge itself. The real timer lasts five minutes. Disconnecting the app cancels a running timer first, asking once, for at most 10 seconds after any timer tap in progress. It then disconnects whatever the answer, and says so if the timer may still be running. A timer start is stored as “may be running” before it is sent, until the latest time it could end. A clear refusal, a confirmed start or a confirmed cancel clears that. The widget never shows it as a countdown; only Disconnect uses it. Connecting to the same Bridge again while a timer tap or All off is being sent keeps what happened to the timer. A schedule list with an entry without a readable name can’t confirm a cancel, so no new timer is started on top. Unclear replies after a possible change show “Check lights,” as does a job restarted by the system, which sends nothing.

`RoomReadJob` reads state on app open, after taps that may have changed lights, shortly after the timer expires and roughly every 30 minutes on unmetered connections. The real gateway uses Wi-Fi. Failed reads leave the previous state in place. A read that started before a newer change cannot overwrite that change's room state. Hue's background reads are separate from Robo's tap-only device access and explicit login and refresh.

### Storage and tests

`SessionStore` uses the kit's `SecretsFile` for the encrypted Bridge session. `HueStore` uses the `hue` DataStore for room and scene setup, cached room state, key feedback and the timer's display time. If saving a new pairing fails, the app restores the previous setup.

Start with `TapJobTest` and `HueActionsTest` for send behavior, `BridgeClientTest` and `RealGatewayTest` for Bridge communications, `HueViewModelTest` for setup, and `HueCardTest` and `HueWidgetTest` for the widget. Use **Hue Demo** for interface checks without a Bridge.
