# Duo Dock

Controls the picture on a TV or monitor connected to a Retroid Pocket Duo. No computer needed.

![Screens tab: choose what the monitor and each Duo screen show](docs/screens.png)

Four presets, or choose the picture for each screen yourself. "Top" and "Touch" are the game's two screens:

![Mirror, Both on monitor, Monitor + touch screen and Monitor only](docs/layouts.svg)

- **Auto fix:** reads what the monitor asks for, compares it with what it is getting, and corrects sideways, stretched or low-resolution pictures. It also turns a dark bottom screen back on. If the monitor gets no picture at all, or one of the Duo's screens doesn't turn on, it resets all screens, which takes about 15 seconds. Duo Dock also repairs that by itself, usually in a quicker way.
- **What to show where:** the monitor shows the top screen, the bottom screen or both (side by side, stacked, or one in the corner). Each Duo screen can show its own picture, the other screen's picture or nothing. For a 3DS game that can be the top screen on the monitor, the touch screen on the Duo's upper screen, and the lower screen blank. Touch follows the picture.
- **3DS bottom screen:** Azahar and other Citra-based emulators move it to the monitor when one is connected. Duo Dock brings it back to the Duo.
- **Sound** on the monitor or on the Duo's speakers or headphones.
- **Rotation, resolution and refresh rate.** A new resolution is undone after 20 seconds unless you keep it.
- **Refresh rate of the Duo's screens:** 60 Hz while the monitor runs at 60 Hz, which can stop stutter in games. Your own setting comes back when you unplug.
- **Remembers each monitor** and restores its settings when you plug it in. Unplugging it returns the Duo's screens and sound to normal.
- **Notification** with the monitor's name and resolution when you plug it in. Tap it to open Duo Dock.
- **Lid:** with a monitor, the Duo stays awake when you close the lid, so you can keep playing. An option makes it sleep instead. Unplugging the monitor while the lid is closed puts it to sleep.
- **Turn on bottom screen**, for when it went dark, with or without a monitor. If an app only shows black there, this goes to its home screen.
- **Restore default display settings:** forgets everything and hands the monitor back to the device's own automatic choice.
- **Troubleshooting:** buttons to reconnect the monitor, reset all screens or restart Android's display service, and live readings from the display driver.

<details>
<summary>More screenshots</summary>

![Picture tab: resolution, refresh rate, rotation and fit](docs/picture.png)
![Sound tab](docs/sound.png)
![Options tab](docs/options.png)
![Troubleshooting tab: repair buttons and driver readings](docs/troubleshooting.png)

</details>

Changing the resolution makes the monitor dark for a few seconds, because the app disconnects and reconnects it in software. The hub can stay plugged in.

4K turns the Duo's bottom screen off. The device can't drive 4K and the bottom screen at the same time, so showing the bottom screen on the monitor switches to a lower resolution. Many hubs only carry 4K at 30 Hz. In that case Auto fix prefers 1080p at 60 Hz.

The Duo's own screens only change while an app or game is open. They are normal on the home screen and in Duo Dock.

## Games and emulators

| Game | With a monitor |
| --- | --- |
| One screen | All layouts work. In layouts that move the Duo's screens around, the buttons stay with the game, even after you touch the home screen or another app on the bottom display. With both Duo screens as usual, touch the game to give it the buttons back. |
| DS and 3DS, one screen on each Duo display | All layouts work, including touch. |
| Emulators that show the game on the monitor themselves | Duo Dock steps aside while they run. |

With a 60 Hz monitor and the Duo's screens at 120 Hz, 3DS games can drop to about 54 fps and the sound stutters. Duo Dock prevents that by running the Duo's screens at 60 Hz meanwhile. If a game still stutters, turn off V-Sync in the emulator's graphics settings.

## If a screen stays dark

With some adapters the Duo compresses the picture for the monitor, using hardware its own top screen needs too. Then the monitor or the top screen can stay dark, with some adapters every time you plug it in. Duo Dock notices this and connects the monitor again. The Duo's top screen goes dark for about 4 seconds meanwhile, because only it can free that hardware. If that isn't enough, Duo Dock resets all screens. If that doesn't help, try these in the Troubleshooting tab, in this order:

1. **Reconnect monitor** disconnects and connects it in software.
2. **Reset screens** puts the Duo to sleep for a few seconds, starts the monitor at 1080p, and then returns to your resolution.
3. **Restart display service** restarts Android without restarting the device. It closes all apps, so save your game first.

The readings below the buttons show what is really sent: resolution, bits per pixel (bpp), the speed of the connection, and which of the Duo's screens are on. The Duo chooses the bits per pixel itself.

## If "Handheld settings keeps stopping" appears

Retroid's settings app crashes when it starts while a monitor is connected, for example after starting the Duo with the monitor connected. Duo Dock notices this and briefly disconnects the monitor in software so that the app can start. The message can still appear once before that. You can close it.

## Install

Download the APK from [Releases](../../releases) and open it on the device.

## How it works

Android does not let normal apps change these settings. Retroid's firmware includes a system service (`PServerBinder`) that runs commands as root. Duo Dock uses it to start a small helper process, which:

- mirrors screens onto the monitor and the Duo's own screens through Android's display mirroring
- chooses the sound output
- sets rotation and resolution
- writes the values behind Retroid's "video output method" setting (`persist.vendor.dp.*`) and reconnects the monitor so they take effect

The helper accepts commands only from Duo Dock and exits when the app is uninstalled. The last output setting and rotation stay in place then, so restore the defaults first if you don't want to keep them. The app has no internet permission.

On devices without that service, the app shows an ADB command that starts the helper from a computer. This has to be repeated after every restart, and most resolution changes don't work that way.

## Build

Requires JDK 17 and the Android 36 SDK.

```
./gradlew testDebugUnitTest assembleDebug
```

The tests simulate plugging in and unplugging common TVs and monitors, from 720p to 4K and ultrawide.

Tested on a Retroid Pocket Duo with firmware 1.0.0.157.

Pushing a tag such as `v1.0.0` builds a signed APK and publishes it as a release. This needs the repository secrets `KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS` and `KEY_PASSWORD`.
