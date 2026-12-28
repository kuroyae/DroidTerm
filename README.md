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
- Tap **×** to close a session. This also ends whatever is running in it.

Swipe across the tab bar to switch sessions. Once the tabs overflow, swiping scrolls the bar so you can find the tab you want.

Inside the terminal, swipe sideways with two fingers to drag the sessions themselves. They sit next to each other on one strip, like windows in the [niri](https://github.com/YaLTeR/niri) compositor, and spring into place when you let go.

**Hold the up arrow for Settings.** A short tap hides the bar. To bring it back, swipe down with two fingers anywhere in the terminal. Swipe up with two fingers to hide it again, or pinch to change the font size.

### Overview

With the tabs showing, swipe down with two fingers again to zoom out and see your sessions side by side, still running. You can also press **Ctrl+Alt+O** or pick **Session overview** from the terminal menu.

Drag with one finger to move along the strip and tap a session to open it. Swipe one up to close it. Hold one and drag to change the order, or let go without dragging to rename, pin, or close it.

The arrow keys move between sessions and Enter opens the one in the middle. Back, a two-finger swipe up, or typing also leaves the overview.

Turning off system animations on Android 8 and later makes sessions switch instantly.

### Floating windows

Double-tap a tab to move its session into a window over your other apps, with a title bar like on a desktop. **Open in floating window** in the terminal menu does the same. Android first asks for permission to display over other apps. The windows stay open when you leave DroidTerm.

- Drag the title bar to move the window and any edge or corner to resize it.
- Double-tap the title bar to move the session back to a tab.
- Drag the title bar to the top of the screen to maximize, or to the left or right to fill that half.
- Minimize turns the window into a bubble that you can drag anywhere. Tap it to get the window back.
- Tap **+** to open another window in the same directory.
- Swipe the extra keys to the left for the text field. Unsent text moves along between window and tab.
- Pinch to change the font size. Hold text to select it, then use the buttons in the title bar.

Windows show your own wallpaper image too, but not the device wallpaper.

The highlighted window gets the keys. Tap outside it or press Back to return to the app below.

### Menu and keyboard shortcuts

You can also toggle the tabs, keyboard, and extra keys from the terminal menu. If you have a `DRAWER` key in your extra keys layout, it now toggles the tabs.

With hardware keyboard shortcuts enabled, **Ctrl+Alt+N** and **Ctrl+Alt+P** cycle through sessions in the order on screen, and **Ctrl+Alt+1** to **9** pick them in the order they were opened. **Ctrl+Alt+Left** hides the bar and **Ctrl+Alt+Right** brings it back.

## Backup and restore

On Android 8+, open **Settings → Backup & restore**. Choose `home`, `usr`, or both, and leave out folders in `home` that you do not need. Caches and `usr/tmp` are skipped by default. Save the unencrypted `.tar.zst` or `.tar.gz` file somewhere private outside DroidTerm.

Restore only trusted archives for your CPU architecture. Restart DroidTerm afterward. Previous files stay in `$HOME/../previous-*`.

## Cursor trail

When the cursor jumps at least two columns or two rows, a short trail in the cursor’s color fades behind it. Try typing a long command, then press **Ctrl+A** and **Ctrl+E** in Bash to jump between the start and end of the line.

The trail works with block, bar, and underline cursors. It disappears when you switch tabs, scroll through earlier output, or select text. On Android 8 and later, turning off system animations also disables the trail.

## Color themes

Open **Settings → Termux → Terminal View → Color theme** and tap a theme. It applies to every open session.

**Online** offers more than 1,000 themes from [iTerm2-Color-Schemes](https://github.com/mbadolato/iTerm2-Color-Schemes) in one download of about 200 KB. They then work offline.

**Edit colors** changes single colors with sliders or a hex code. **Save** keeps the result in `~/.termux/themes`, next to any `.properties` themes you put there yourself. Hold one of your own themes to delete it. If you switch themes without saving, your colors are kept there as `custom`.

The colors in use are always in `~/.termux/colors.properties`, so scripts that change this file still work.

## Fonts

**Settings → Termux → Terminal View → Font** changes the font and its size. **Online** lists programming fonts from [Nerd Fonts](https://github.com/ryanoasis/nerd-fonts), which include icons. Tap one to download and use it, and tap again to cancel. **Add file** imports a TTF or OTF file from your device.

Fonts are kept in `~/.termux/fonts`, and the one in use is copied to `~/.termux/font.ttf`. The list points out fonts that lack Vietnamese letters once they are installed.

DroidTerm contacts GitHub only when you tap **Download**, **Update** or a font.

## Terminal background

Open **Settings → Termux → Terminal View → Background image** and tap **Choose image**. The preview updates as you adjust **Darkness** (0–100%, default 60%) and **Blur** (0–30 dp, default 0).

**Use device wallpaper** shows your home screen wallpaper behind the terminal instead, including live wallpapers. It needs no permission, and is on by default for new installs. **Darkness** then sets how strongly the terminal’s background color covers it (default 70%). Blur only works with your own image. Choosing an image turns the device wallpaper off.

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
