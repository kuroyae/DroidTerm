# DroidTerm

DroidTerm is an Android terminal and Linux environment based on [Termux](https://github.com/termux/termux-app). It supports session tabs and [custom wallpapers](#terminal-background) and bundles [Termux:API](termux-api) with its command-line tools.

## Session tabs

A 36 dp tab bar replaces the left session drawer. The active tab joins the terminal background and shows a purple prompt icon. Long titles scroll horizontally. A brighter dot marks new output in a background session. Switching sessions no longer shows a toast.

| Action | Gesture |
| --- | --- |
| Open Settings | Hold the up arrow at the right end of the tab bar. |
| Hide or show tabs | Tap the up arrow to hide. Swipe up with two fingers to hide or down to show. |
| Zoom the terminal | Pinch or spread two fingers. |
| Create a session | Tap **+**. Hold **+** to name a session or start a failsafe shell. |
| Switch sessions | Tap a tab. Swipe across the row to switch when all tabs fit, or scroll the row when they overflow. |
| Manage a session | Hold its tab to rename it, pin it, or open a new shell in the same directory. |
| Close a session | Tap **×** and confirm once to stop a running shell. Finished sessions close immediately. |

The terminal menu includes controls for the keyboard, extra keys toolbar, and session tabs. Existing `DRAWER` extra keys now toggle the tab bar.

With hardware shortcuts enabled, use **Ctrl+Alt+Right** to show tabs, **Ctrl+Alt+Left** to hide them, and **Ctrl+Alt+N** or **Ctrl+Alt+P** to switch sessions. Pinning changes only the visual order.

## Terminal background

Hold the up arrow on the tab bar to open Settings, then go to **Termux → Terminal View → Background image**. Tap **Choose image** and use the live preview to adjust two sliders.

- **Darkness** ranges from 0% to 100% and starts at 60%. Increase it if bright parts of the image make text hard to read.
- **Blur** ranges from 0 to 30 dp. Leave it at 0 for a sharp wallpaper.

All sessions share the same wallpaper. It stays fixed behind the terminal and tab bar when you open the keyboard or hide the tabs. Programs that set their own background colors still draw over the image.

### Extra keys

The row with **CTRL**, **ALT**, and the arrow keys shows a blurred strip of the wallpaper beneath it. To keep the labels readable, the toolbar uses at least 14 dp of blur and 45% darkness, even when the terminal sliders are lower. Without a wallpaper, the toolbar follows the terminal background color.

Tap **Remove image** in the background settings to restore the plain terminal color. DroidTerm deletes its private copy (up to 2048 pixels on the longest side) and leaves the original untouched.

## Install or update

Choose the APK for your device architecture. Most recent Android phones use `arm64-v8a`.

DroidTerm uses the `com.termux` package name. To update in place, use an APK signed with the same key as your installed app. Back up your files before uninstalling or switching builds. Uninstalling clears the app's private storage.

The bundled API client is available on Android 7 and later. Try `termux-battery-status` in a new session.

## Build

The ARM64 debug build has been tested with JDK 21, Gradle 8.14.3, Android SDK 36, and NDK 29.0.14206865. Set `ANDROID_HOME` to your SDK directory. The first build needs network access for dependencies and bootstrap archives.

```sh
gradle :app:assembleDebug
```

APKs are written to `app/build/outputs/apk/debug/`. Debug builds use the public test key in this repository. Use a private signing key for releases.

## Credits and license

DroidTerm builds on [Termux](https://github.com/termux/termux-app) and [Termux:API](https://github.com/termux/termux-api). See [LICENSE.md](LICENSE.md) for GPL-3.0-only terms and exceptions.
