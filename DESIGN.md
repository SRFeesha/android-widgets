---
name: Robo Widget and Hue Widget
description: Home screen panels of squared keycaps for a robot vacuum and lights, Graphite at night
colors:
  key-top: "#F1F0EE"
  key-bottom: "#FFFFFF"
  key-pressed: "#DAD8D3"
  key-edge: "#CCCAC5"
  key-ring: "#BCBAB5"
  key-ring-dark: "#0F0D0C"
  card: "#E9E7E4"
  card-dark: "#242529"
  ink: "#292524"
  on-ink: "#FAF9F7"
  just-happened: "#F26A2A"
  burnt-orange: "#9A3A0C"
  soft-orange: "#FDA574"
  roborock-red: "#E90027"
  roborock-red-deep: "#C90022"
  page: "#FAF9F7"
  page-dark: "#1C1917"
  row: "#F0EDE9"
  row-dark: "#282320"
  muted-ink: "#57534E"
  muted-ink-dark: "#CFC5BB"
  error: "#9A2E1A"
  error-dark: "#FFB49D"
typography:
  headline:
    fontFamily: "Inter"
    fontSize: "28sp"
    fontWeight: 400
    lineHeight: "36sp"
  title:
    fontFamily: "Inter"
    fontSize: "16sp"
    fontWeight: 500
    lineHeight: "24sp"
  body:
    fontFamily: "Inter"
    fontSize: "16sp"
    fontWeight: 400
    lineHeight: "24sp"
  key-label:
    fontFamily: "Inter"
    fontSize: "10dp"
    fontWeight: 500
rounded:
  key: "8dp"
  row: "20dp"
  card: "18dp"
spacing:
  key-gap: "5dp"
  key-height: "72.5dp"
  row-gap: "9dp"
  card-margin: "11dp"
  icon: "26dp"
  screen-margin: "24dp"
  screen-gap: "14dp"
components:
  key:
    backgroundColor: "{colors.key-bottom}"
    textColor: "{colors.ink}"
    typography: "{typography.key-label}"
    rounded: "{rounded.key}"
  key-sending:
    backgroundColor: "{colors.key-pressed}"
    textColor: "{colors.ink}"
  key-success:
    backgroundColor: "{colors.key-bottom}"
    textColor: "{colors.burnt-orange}"
  key-failure:
    backgroundColor: "{colors.ink}"
    textColor: "{colors.on-ink}"
  key-roborock:
    backgroundColor: "{colors.roborock-red}"
    textColor: "{colors.key-bottom}"
  routine-row:
    backgroundColor: "{colors.row}"
    textColor: "{colors.ink}"
    rounded: "{rounded.row}"
---

# Design System

Both widgets use raised keys on a wallpaper-tinted card. Their setup screens use the shared Material 3 theme with Inter, warm neutrals and an orange accent. The shared drawing and color values live in `KeyArtwork.kt`, `AppTheme.kt` and `res/color*/graphite_*.xml` in `widgetkit/`. The neutral swatches above are the original palette. The [Robo spec’s “Widget color” section](docs/spec.md#widget-color) describes the launcher tint layers.

## Overview

**Creative North Star: "A small panel of real keys"**

Both widgets use squared keycaps with a thin highlight and a deep lower edge. A key goes down under the finger and comes up on release. The key you press shows the result.

The app is the quiet back room: one screen, the same materials, standard Material components.

**Key Characteristics:**
- Big keys, few of them, one job each
- Wallpaper tints in light mode, Graphite in dark mode
- Every result is a word, never only a color
- The same key shapes in both modes; wallpaper colors by day, Graphite at night

## Colors

The widget's card and keys follow the wallpaper; the app uses fixed warm neutrals. Both work in black and white, plus one orange.

### Primary
- **Just-happened orange** (#F26A2A): the dot on a key after a success. Marks only what just happened.
- **Burnt orange** (#9A3A0C): success words on a key, and the app's buttons and switches in light mode.
- **Soft orange** (#FDA574): the app's buttons and switches in dark mode.

### Neutral
- **Keys** use pale wallpaper colors by day. At night controls, routines and scenes share #505154.
- **Card** (`system_accent2_100` at 88%, dark solid #242529) sits behind the keys. By day the wallpaper shows through it; it has no blur.
- **Ink** inverts on failure. Graphite uses warm white ink and an ivory failure key with dark text.

By day, contrast is kept soft so the widget sits in the wallpaper rather than on it. The system colors, where `L` overrides the tone:

| Part | Light color |
|---|---|
| Card | `system_accent2_100`, 88% opaque |
| Key face | `system_accent2_50` |
| Lower edge | `system_accent2_200`, L 82 |
| Ring | `system_accent2_200`, L 77 |
| Sending face | `system_accent2_200`, L 85 |
| Ink | `system_accent2_900` |
| Failed face | `system_accent2_800` |

Only the card is see-through. Text sits on solid faces and stays at 4.5:1 or better.
- **Warm ink** (#292524): text in the app.
- **Page** (#FAF9F7, dark #1C1917) and **row** (#F0EDE9, dark #282320): the app screen.

### Not ours
- **Roborock red** (#E90027 to #C90022): only the logo key, which opens Roborock's app.

### Robo app icon
One white key with Play/Pause and the orange dot, on stone (#E9E7E4). Fixed colors, except when the phone uses themed icons. The one place where the dot doesn't mean something just happened.

### Named Rules
**The Just Happened Rule.** Orange on the widget means "this just happened". It never decorates, and always comes with a word.

**The Wallpaper Rule.** The launcher tints the light palette, card opacity included, from the wallpaper and uses fixed Graphite colors at night. Keep system colors out of bitmaps. The orange dot, red Robo logo and yellow room face stay fixed. Success text uses #9A3A0C by day and #FFAB73 at night.

## Typography

**One family:** Inter, regular and medium. Both widgets use Outline (option 01 in `docs/explorations/graphite-icons.html`). A room or routine called Upstairs gets a straight up arrow. Draw 2-unit rounded strokes on a 24-unit grid using the current key ink. Keep emoji in the editors and as a fallback for symbols without a drawing.

The app uses Material 3's type scale with Inter, so it follows the system text size.

Text on keys is drawn, not laid out: 10dp medium, in both widgets at every size. It grows with the system setting up to 1.15x, then stops, because a key can't grow. Text that doesn't fit shrinks to 80%, then ends in "…". With large text, a long name beside its icon wraps to two lines instead of shrinking. Under a label of two lines the icon gets smaller, so both stay on the face. The full name and state are always in the content description.

## Layout

Both widgets share one key size, in `widgetkit`'s `KeyGrid.kt`: keys 72.5dp high, 11dp card margin, 5dp between keys, 9dp between rows, 8dp key corners, 26dp icons and 10dp text. A widget of another size shows more or fewer keys, or wider ones. The card is as high as its rows and is centred in the space it gets. It scales down only when not even one row fits, and never up. Only the card’s key regions respond to taps.

| Rows | Card height | Fits from |
|---|---|---|
| 1 | 94.5dp | (scaled down below it) |
| 2 | 176dp | 176dp |
| 3 | 257.5dp | 257.5dp |
| 4 | 339dp | 339dp |

| Space | Card width |
|---|---|
| Under 200dp wide (narrow) | The space, between 116 and 146dp |
| 200 to 299dp | The space, at most 226dp |
| 300dp and up (wide) | The space, at most 356dp |

### Robo Widget

Robo’s layouts are defined in `WidgetGrid.kt` and `RoboKeys.kt`.

| Space | Two rows or more | One row |
|---|---|---|
| Narrow | Play/Pause on top; logo and Dock below | Play/Pause and Dock, equally wide |
| Default | Routines above the logo, Play/Pause (two columns) and Dock. Icons and emoji only | The logo, Play/Pause and Dock |
| Wide | The same, with names | The logo, Play/Pause and Dock, with names |

One to four routines share the top row evenly. Tap zones split the gaps between keys, so there is no dead space between two keys.

The Robo app is one scrolling column with 24dp margins and 14dp between items, at most 600dp wide on large screens.

### Hue Widget

Hue’s rows come from `HueCard.kt`. In one column, the full card is 226 × 339dp:

| Row | Keys in the demo |
|---|---|
| 1 | Chill, Gaming, Film, Productivity |
| 2 | Bedroom takes three columns, Low takes one |
| 3 | Upstairs takes three columns, Dim takes one |
| 4 | 5 min, All off |

When not all rows fit, they go in this order: the scene row, then 5 min and All off, then the second room. With room for one row only and two rooms, both room keys share it, without Low and Dim.

Where one column can’t hold every row and the widget is wide enough, rows go side by side, two from 347dp and more on wider screens: each column is at least 160dp. Rows beside each other share the width equally, and a row left alone takes all of it.

A narrow widget (under 200dp) has no key beside a room and two scenes to a row.

Room keys, the timer and All off have their words beside the icon where all of them fit, and under it where they would be cut, as in a narrow widget or in two columns. A room key keeps its name over On or Off at every size; under about 130dp wide a long name may end in **…**. The scheduled time is never cut, and wraps to two lines if it must.

A thin highlight follows the top edge of each key. While sending, the key stays up with a slightly darker face. Light mode takes its colors from the wallpaper. In Graphite, the card is #242529, controls and scenes are #505154 and a sending key is #434447. Text and line icons are warm white. A failed key switches to ivory with dark ink. Keep lit rooms yellow so On remains distinct from failure.

The dim key shows a line-drawn sun and the new level after a tap.

Visible keys share the available row width. An empty scene row disappears and the card gets shorter. A key that isn’t drawn can’t be tapped. **Connect Bridge** opens setup when unpaired. A paired widget waiting for setup shows **Open Hue Widget**. Once the whole-home group is known, the timer and All off remain available even with no rooms selected.

Rooms pair an icon and a name with an On or Off label during idle. An on room uses a fixed warm yellow face (#FFE3A3 to #FFF3D2) with dark ink (#292524). The label is the last known state. An assigned scene shows its icon at rest, with its full name in the content description. An unassigned or missing scene says **Choose scene** and opens that key’s editor. Timer and All off use line icons. While the timer runs, the key shows **Off at** with the scheduled time. Transient send results use the shared sending, success and failure states.

The Hue app uses the shared theme for Bridge setup and the room and scene editors. A scene key keeps its own name, emoji and position when reassigned.

## Elevation & Depth

A thin highlight catches the top of each key, above a 4dp lower edge. A touched key drops all 4dp onto it and gets darker; the card, the ring and the edge stay put.

## Shapes

Keys have an 8dp radius, the card 18dp and app rows 20dp. Icons use rounded strokes of 2 to 2.5 on a 20 unit grid.

## Components

### Keys
The signature component. A touched key goes down 4dp at once, flush with its lower edge, under a 16% black shade over the whole face. There is no ripple. On release it waits 90 ms, then comes up and lightens over 80 ms, so a quick tap still shows. At night the shaded face is the sending face, so a press runs into sending without a flash. Down and shaded means only "a finger is on it": a key that is sending is up.

The launcher runs this, not the app. It takes over at the touch and hold delay (400 ms by default), lifting the key and picking up the widget.

A press also gives one light vibration tick, on every ringer setting, and clicks: 30 ms, soft, like a quiet mechanical key (`KeyClick.kt` in `widgetkit`). No click on silent or vibrate, or on Android 17 and later, which mutes it. Keys that only open an app do neither. The tick needs Android 13.

| State | Look | Lasts |
|---|---|---|
| Idle | Icon or emoji | |
| Sending | Up, a slightly darker face, "Sending" or the action under the icon | Until the answer |
| Success | Orange dot top right, orange result text | About 4 s |
| Failure | Inverted: contrasting face and text and the reason, up to two lines | About 60 s |

- **Logo key:** white mark on Roborock red, always there, never changes state.
- **Wide key:** "Log in" or "Choose routines" takes the place of the routines and opens the app.

### Routine rows in the Robo app
Emoji and name (tap to edit), move up, move down, and a switch for showing it on the widget. Every target is at least 48dp high. From 1.5x text size the controls move to their own line, so names don't break mid-word.

### Buttons, fields and dialogs
Material 3 as it comes, with the colors above. One filled button per screen; the rest are text buttons.

### Notices
Plain text right under the buttons that caused it, in the error color when something failed. Screen readers announce it.

## Do's and Don'ts

### Do:
- **Do** put the result on the key that was pressed.
- **Do** say what happened in a word or two: "Paused", "Check vacuum", "No internet".
- **Do** check every change in light, dark, on a few wallpaper colors and at the largest text size.
- **Do** keep the spans defined by each app’s layout.

### Don't:
- **Don't** use color alone to say something.
- **Don't** use Roborock red for anything but the logo key.
- **Don't** use ivory for idle keys in Graphite, or a dark failure face. Ivory with dark ink means failure.
- **Don't** add glow, glass or heavy shadows.
- **Don't** show status the app doesn't know, such as Robo battery or "cleaning". Hue room labels use the last known Bridge state.
