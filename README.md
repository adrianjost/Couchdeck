# LightBar

A small Android TV / Google TV overlay for dimming a handful of Home Assistant lights, flipping switches (e.g. soundbar night mode) and pressing buttons with the D-Pad of your remote, without leaving what you are watching.

![LightBar overlay on a Google TV Streamer](docs/overlay.png)

LightBar is a heavily reduced fork of [QuickBars for Home Assistant](https://github.com/Trooped/QuickBars) by Trooped. It keeps the idea (an accessibility-service overlay talking to Home Assistant over WebSocket) and drops everything else: most other entity types, multiple bars, camera PiP, notifications, backups, in-app purchases. It uses its own application ID (`dev.adrianjost.lightbar`), so it installs next to QuickBars.

## Controls

Press your trigger button to open the overlay.

Supported entities:

| Tile | Domains | OK does |
| --- | --- | --- |
| Light (slider) | `light` | Opens adjust mode |
| Switch | `switch`, `input_boolean` | Turns it on or off |
| Button | `button`, `input_button`, `script`, `scene` | Presses / runs / activates it, the tile flashes ✓ |
| Select | `select`, `input_select` | Opens the option picker: Left/Right steps through the options, OK applies, Back cancels |

| Mode | Key | Action |
| --- | --- | --- |
| Browse | D-Pad | Move between the tiles |
| Browse | OK | Adjust the selected light, toggle a switch, press a button |
| Browse | Left/Right on a switch (with 1 card per row) | Off / On |
| Browse | Left/Right (with 1 card per row) | Change brightness right away, same steps as in adjust mode. You stay in browse mode, so one Back closes the overlay |
| Adjust | Left/Right | Tap: 1 % steps. Hold: keeps going, slow at the low end and fast higher up, stops at 1 % |
| Adjust | Up/Down | Switch between brightness and warmth (if the light supports color temperature) |
| Adjust | OK or Back | Done, back to choosing a light |
| Both | Hold OK | Turn the light or switch on or off (tapping Left at 1 % also turns a light off) |
| Browse | Back or trigger button | Close |

The overlay closes by itself after 10 seconds without input (configurable under Appearance: 5 s, 10 s, 30 s or never).

## Setup

1. Install the APK (`adb install app/build/outputs/apk/release/app-release.apk`) and open **LightBar**.
2. **Set up with your phone**: scan the QR code, enter your Home Assistant address and a long-lived access token (Home Assistant → your profile → Security). The same page lets you give the chosen tiles short names later.
3. **Accessibility service**: enable LightBar. If your TV hides that settings page, use
   `adb shell settings put secure enabled_accessibility_services dev.adrianjost.lightbar/dev.adrianjost.lightbar.LightBarService`
   followed by `adb shell settings put secure accessibility_enabled 1`.
4. **Trigger buttons** and **gesture**: add one or more remote buttons that open the overlay (useful with several remotes). With *Single press* the button is taken over completely; with *Double press* and *Long press* the app underneath still sees the key.
5. Under **Appearance** pick the **position** (any corner or edge centre), the **card style** (wide rows or compact square cards), the **cards per row** (1, 2, 3 or all; for example Wide with 1 is a stacked list, Square with 2 a two-column grid, Square with All a single strip) and the gap from the screen edge. **Switches per row** (Like lights, 2, 3 or 4) controls switches and buttons: *Like lights* mixes them into the light grid, a number gives them their own block of compact cards below the lights, as wide as the light tiles. Settings are split into pages along a navigation rail (Items, Add items, Look, Remote, Connection, Backup, Help). Under **Add items** filter by type and Home Assistant area, OK adds an item and OK again removes it. The **Items** page lists what is shown, in overlay order. Each shown tile has its own icon buttons (the focused one shows its label): **Move** (OK to pick it up, Up/Down to carry it, OK to drop), **Updates** (lights only; Live sends while you slide; After 0.5 s / 1 s / 3 s waits until the value has rested that long, or until you confirm with OK or close the overlay; two commands to a light are never closer together than that time, the last one is delayed if needed) **Rename** (edit the name with the TV keyboard: Done saves, Back cancels, an empty name restores the Home Assistant name) and **Remove**.

## Backup

**Backup → Back up or restore with your phone** opens the phone page. There you can download your settings as a JSON file (connection, items with names, layout, remote buttons), optionally with the access token, and restore such a file. A backup without token keeps the token that is already set on the TV.

## Triggering from other apps

Instead of (or in addition to) LightBar's own trigger buttons, a button-mapping app such as Button Mapper can show or hide the overlay. The accessibility service must be enabled either way.

- **Broadcast** (preferred, does not disturb the app in the foreground): action `dev.adrianjost.lightbar.TOGGLE`. From a shell: `adb shell am broadcast -a dev.adrianjost.lightbar.TOGGLE`
- **Shortcut** (easiest in Button Mapper): pick the action type *Shortcuts* and choose **Toggle LightBar**. Nothing to type.
- **Activity**: launch `dev.adrianjost.lightbar/.ToggleActivity` ("Toggle LightBar") directly.

The shortcut and the activity are invisible and close at once, but starting an activity can briefly interrupt the foreground app; the broadcast does not.

## Build

Needs JDK 17 and the Android SDK (platform 36).

```
./gradlew assembleRelease
```

## Code map

Everything lives in `app/src/main/java/dev/adrianjost/lightbar`:

- `LightBarService.kt`: accessibility service: trigger button, D-Pad handling, overlay window, commands
- `OverlayUi.kt`: the overlay (Jetpack Compose)
- `HaClient.kt`: Home Assistant WebSocket client (calls services in the entity's own domain)
- `SettingsActivity.kt`: the single settings screen
- `PhoneSetupServer.kt`: local web page + QR code for entering URL and token on a phone
- `Model.kt`: tile model (`Kind`: light, toggle, action) and stored settings

## License

GPL-3.0, like the project it is forked from. See [LICENSE](LICENSE).
