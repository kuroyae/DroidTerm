# DroidTerm

DroidTerm is a [Termux](https://github.com/termux/termux-app) fork with tabs for shell sessions and a [wallpaper](#terminal-background) shared across tabs. [Termux:API](termux-api) and its command-line tools are built in.

## Install or update

For most recent Android phones, grab the `arm64-v8a` APK.

**Already using Termux?** Both apps use `com.termux`, so you can only install one at a time. An in-place update requires matching signing keys. If you need to uninstall first, back up your files. Android deletes the app’s private storage when you uninstall it.

On Android 7 and up, open a shell and try `termux-battery-status` to check that the bundled API works.

## Session tabs

Each tab is a shell session. A bright dot marks new output in a background tab.

- Tap **+** for a new shell next to the current one. Hold it to name the session or start a failsafe shell.
- Hold a tab to pin it, rename it, or open another shell in the same directory.
- Tap **×** to close a session. If the shell is still running, DroidTerm asks first.

Swipe across the tab bar to switch sessions. Once the tabs overflow, swiping scrolls the bar so you can find the tab you want.

Inside the terminal, swipe sideways with two fingers to drag the sessions themselves. They sit next to each other on one strip, like windows in the [niri](https://github.com/YaLTeR/niri) compositor, and spring into place when you let go.

**Hold the up arrow for Settings.** A short tap hides the bar. To bring it back, swipe down with two fingers anywhere in the terminal. Swipe up with two fingers to hide it again, or pinch to change the font size.

### Overview

With the tabs showing, swipe down with two fingers again to zoom out and see your sessions side by side, still running. You can also press **Ctrl+Alt+O** or pick **Session overview** from the terminal menu.

Drag with one finger to move along the strip and tap a session to open it. Swipe one up to close it. If the shell is still running, DroidTerm asks first. Hold one and drag to change the order, or let go without dragging to rename, pin, or close it.

The arrow keys move between sessions and Enter opens the one in the middle. Back, a two-finger swipe up, or typing also leaves the overview.

Turning off system animations on Android 8 and later makes sessions switch instantly.

### Menu and keyboard shortcuts

You can also toggle the tabs, keyboard, and extra keys from the terminal menu. If you have a `DRAWER` key in your extra keys layout, it now toggles the tabs.

With hardware keyboard shortcuts enabled, **Ctrl+Alt+N** and **Ctrl+Alt+P** cycle through sessions in the order on screen, and **Ctrl+Alt+1** to **9** pick them in the order they were opened. **Ctrl+Alt+Left** hides the bar and **Ctrl+Alt+Right** brings it back.

## Restored sessions

If Android kills DroidTerm or you install an update, the next launch opens your tabs again with their names, directories, order, and pins. Each one gets a fresh shell below its earlier output, with colors and up to 1,000 rows of scrollback. Images are left out.

Some programs start again when you first open their tab:

- Claude Code returns to the conversation that was open in that tab, with the same model and permission mode. It waits for your next message, so work that was cut off does not continue by itself.
- `vi`, `vim`, `nvim`, `nano`, `micro`, `hx`, `less`, `man`, `top`, `htop`, `btop`, and `ssh` run with the same files or host, unless they were started with options. Unsaved changes in editors are lost.

Everything else stays stopped, as running it twice could do harm. Turn off **Settings → Termux → Terminal View → Resume programs** to get shells only.

The output is stored unencrypted in the app’s private storage, outside the folders that backups include. It can contain passwords or tokens that were on screen. Turn off **Settings → Termux → Terminal View → Restore terminal output** to delete it and keep only the tabs. Closing a tab deletes its output too.

Tapping **Exit** in the notification or closing every tab starts you over with a single shell. Commands started by other apps are not run again.

## Backup and restore

On Android 8+, open **Settings → Backup & restore**. Choose `home`, `usr`, or both, and leave out folders in `home` that you do not need. Caches and `usr/tmp` are skipped by default. Save the unencrypted `.tar.zst` or `.tar.gz` file somewhere private outside DroidTerm.

Restore only trusted archives for your CPU architecture. Restart DroidTerm afterward. Previous files stay in `$HOME/../previous-*`.

## Cursor trail

When the cursor jumps at least two columns or two rows, a short trail in the cursor’s color fades behind it. Try typing a long command, then press **Ctrl+A** and **Ctrl+E** in Bash to jump between the start and end of the line.

The trail works with block, bar, and underline cursors. It disappears when you switch tabs, scroll through earlier output, or select text. On Android 8 and later, turning off system animations also disables the trail.

## Terminal background

Open **Settings → Termux → Terminal View → Background image** and tap **Choose image**. The preview updates as you adjust **Darkness** (0–100%, default 60%) and **Blur** (0–30 dp, default 0).

The wallpaper stays put when the keyboard opens or the tab bar disappears. You’ll see it wherever the terminal uses its default background. Programs that paint their own backgrounds can cover it up.

Even at zero blur, the extra keys row keeps 14 dp of blur behind the labels. It also stays at least 45% dimmed so you can read the keys over a bright photo. With no wallpaper, the row picks up the terminal’s background color.

DroidTerm keeps a private copy of the image, scaled down to 2048 pixels on the longest side if needed. **Remove image** deletes only that copy.

## Build

The ARM64 debug build has been tested with JDK 21, Gradle 8.14.3, Android SDK 36, and NDK 29.0.14206865.

Set `ANDROID_HOME` to your Android SDK directory, then run the debug build from the repo root.

```sh
gradle :app:assembleDebug
```

The first build downloads the dependencies and Termux bootstrap archives. You’ll find the APKs in `app/build/outputs/apk/debug/`.

Debug builds use the public test key in this repo. Sign releases with your own private key.

## Credits and license

DroidTerm is based on [Termux](https://github.com/termux/termux-app) and [Termux:API](https://github.com/termux/termux-api). See [LICENSE.md](LICENSE.md) for the GPL-3.0-only terms and exceptions.
