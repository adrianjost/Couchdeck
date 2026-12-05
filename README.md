# Couchdeck

An Android TV / Google TV overlay for Home Assistant: dim lights, flip switches (e.g. soundbar night mode), press buttons and pick options like a sound profile or TV input, all with the D-Pad of your remote and without leaving what you are watching.

![Couchdeck overlay on a Google TV Streamer](docs/overlay.png)

Couchdeck started as LightBar, a heavily reduced fork of [QuickBars for Home Assistant](https://github.com/Trooped/QuickBars) by Trooped. It keeps the idea (an accessibility-service overlay talking to Home Assistant over WebSocket) and leaves out multiple bars, camera PiP, notifications and in-app purchases. It uses its own application ID, so it installs next to QuickBars. The ID is still `dev.adrianjost.lightbar` from the LightBar days, so existing installs update in place and keep their settings.

## Tiles

| Tile | Domains | OK does |
| --- | --- | --- |
| Light (slider) | `light` | Opens adjust mode |
| Switch | `switch`, `input_boolean` | Turns it on or off |
| Button | `button`, `input_button`, `script`, `scene` | Presses / runs / activates it, the tile flashes ✓ |
| Select | `select`, `input_select` | Opens the option picker |
| Sound mode | `media_player` (with a sound mode list) | Opens the option picker; the media player must be on when you add it |

On every tile the solid white fill means *on* (for lights: the brightness). The tile you are on has a white ring around it.

## Controls

Press your trigger button to open the overlay.

| Mode | Key | Action |
| --- | --- | --- |
| Browse | D-Pad | Move between the tiles |
| Browse | OK | Adjust a light, toggle a switch, press a button, open a select |
| Browse | Left/Right on a light (with 1 light per row) | Change brightness right away, same steps as in adjust mode. You stay in browse mode, so one Back closes the overlay |
| Browse | Left/Right on a switch (with 1 tile per row) | Off / On |
| Adjust | Left/Right | Tap: 1 % steps. Hold: keeps going, slow at the low end and fast higher up, stops at 1 % |
| Adjust | Up/Down | Switch between brightness and warmth (if the light supports color temperature) |
| Adjust | OK or Back | Done, back to browsing |
| Select | Left/Right | Step through the options (wraps around) |
| Select | OK / Back | Apply the option / cancel |
| Both | Hold OK | Turn the light or switch on or off (tapping Left at 1 % also turns a light off) |
| Browse | Back or trigger button | Close |

The overlay closes by itself after 10 seconds without input (configurable under Remote: 5 s, 10 s, 30 s or never).

## Setup

1. Install the APK (`adb install app/build/outputs/apk/release/app-release.apk`) and open **Couchdeck**.
2. **Connection → Set up with your phone**: scan the QR code, enter your Home Assistant address and a long-lived access token (Home Assistant → your profile → Security).
3. **Remote → Accessibility service**: enable Couchdeck. If your TV hides that settings page, use
   `adb shell settings put secure enabled_accessibility_services dev.adrianjost.lightbar/dev.adrianjost.lightbar.LightBarService`
   followed by `adb shell settings put secure accessibility_enabled 1`.
4. **Remote → Trigger buttons** and **gesture**: add one or more remote buttons that open the overlay (useful with several remotes). With *Single press* the button is taken over completely; with *Double press* and *Long press* the app underneath still sees the key.
5. **Add items**: filter by type (lights, switches, buttons, selects) and by Home Assistant area, then press OK on what you want in the overlay. OK again removes it.
6. **Items**: everything shown in the overlay, in overlay order. Each item has icon buttons (the focused one shows its label): **Move** (OK to pick it up, Up/Down to carry it, OK to drop), **Updates** (lights only; Live sends while you slide; After 0.5 s / 1 s / 3 s waits until the value has rested that long, or until you confirm with OK or close the overlay; two commands to a light are never closer together than that time), **Rename** (TV keyboard: Done saves, Back cancels, an empty name restores the Home Assistant name) and **Remove**.
7. **Look**: the **position** (any corner or edge centre) and the **layout**: *Rows* or *Grid* (see below). For rows: the **card style** (wide rows or compact square cards), **lights per row** (1, 2, 3 or all), **small tiles per row** (*Like lights* mixes switches, buttons and selects into the light grid; 2, 3 or 4 gives them their own block of compact cards below the lights, as wide as the light tiles) and the gap from the screen edge. **Size** scales the whole overlay (75 % to 150 %).

## Grid layout

With **Look → Layout → Grid** the overlay works like the control centers on phones: a grid of 3 to 6 columns, and every item gets a size with the size button on the Items page:

| Size | Cells | Good for |
| --- | --- | --- |
| S | 1 × 1 | Switches and buttons (icon and name; a select shows its option) |
| M | 2 × 1 | Switches and buttons with a longer name (like S, the fill shows the state), selects with name and option (default for everything but lights) |
| L | 2 × 2 | A light as a big card |
| Wide | whole row | Light sliders (default for lights) |

Tiles are placed in your order, each at the first free spot that fits, so small tiles move up into gaps a bigger tile left. The D-Pad moves to the nearest tile in that direction. On a Wide tile Left/Right adjusts right away, like in a one-per-row list. Warmth and select options open right below the tile (above it if there is no room), on top of the tiles there, so the grid never reflows. On the selected tile, names and values that do not fit scroll. **Preview** on the Look page shows the overlay without taking over the remote, so you can watch size and layout changes live.

## Backup

**Backup → Back up or restore with your phone** opens the phone page. There you can download your settings as `couchdeck-backup.json` (connection, items with names and sizes, layout, remote buttons), optionally with the access token, and restore such a file. A backup without token keeps the token that is already set on the TV.

## Triggering from other apps

Instead of (or in addition to) Couchdeck's own trigger buttons, a button-mapping app such as Button Mapper can show or hide the overlay. The accessibility service must be enabled either way.

- **Broadcast** (preferred, does not disturb the app in the foreground): action `dev.adrianjost.lightbar.TOGGLE`. From a shell: `adb shell am broadcast -a dev.adrianjost.lightbar.TOGGLE`
- **Shortcut** (easiest in Button Mapper): pick the action type *Shortcuts* and choose **Toggle Couchdeck**. Nothing to type.
- **Activity**: launch `dev.adrianjost.lightbar/.ToggleActivity` ("Toggle Couchdeck") directly.

The shortcut and the activity are invisible and close at once, but starting an activity can briefly interrupt the foreground app; the broadcast does not.

## Build

Needs JDK 17 and the Android SDK (platform 36).

```
./gradlew assembleRelease
```

## Code map

Everything lives in `app/src/main/java/dev/adrianjost/lightbar` (package and class names still carry the old name, because the accessibility service is registered under them):

- `LightBarService.kt`: accessibility service: trigger button, D-Pad handling, overlay window, commands
- `OverlayUi.kt`: the overlay (Jetpack Compose)
- `HaClient.kt`: Home Assistant WebSocket client (calls services in the entity's own domain, loads areas for the settings)
- `SettingsActivity.kt`: the settings screen, a navigation rail with one page per topic
- `PhoneSetupServer.kt`: local web page + QR code for URL, token, names and backups on a phone
- `Model.kt`: tile model (`Kind`: light, toggle, action, select), stored settings and backup format

## License

GPL-3.0, like the project it is forked from. See [LICENSE](LICENSE).
