# DroidTerm

A [Termux](https://github.com/termux/termux-app) fork for Android with session tabs, a scrollable overview, and floating terminal windows.

[Download APK](https://github.com/kuroyae/DroidTerm/releases) · [User guide](docs/guide.md) · [Build from source](#build) · [License](LICENSE.md)

## Sessions

Run a build in one tab and edit code in another. A dot on the build tab marks new output.

Swipe sideways with two fingers to move between shells. With the tab bar visible, swipe down with two fingers to see all your sessions side by side. Hold and drag a session to reorder it, or tap one to jump back in.

The layout takes inspiration from [niri](https://github.com/YaLTeR/niri).

## Floating windows

Double-tap a tab to keep a shell open over another app. You can read documentation in your browser and try commands without switching back and forth.

Drag the title bar to the left or right edge to snap the window to half the screen. Minimize it to a bubble when you need the space. Double-tap the title bar to return the shell to its tab.

## Appearance

Under **Settings → Termux → Terminal View**, you can browse [color themes](docs/guide.md#color-themes), install a [Nerd Font](docs/guide.md#fonts), or use your home screen wallpaper. Pick a [custom image](docs/guide.md#terminal-background) to adjust both blur and dimming.

## Install or update

This README describes `master`. Some features may be newer than the [published APKs](https://github.com/kuroyae/DroidTerm/releases). For most recent Android phones, choose `arm64-v8a`.

> [!WARNING]
> DroidTerm and Termux share the package name `com.termux`. You can only install one at a time, and an in-place update requires matching signing keys. **Back up your files before uninstalling.** Android deletes the app’s private storage when you uninstall it.

On Android 8 and up, DroidTerm can [back up and restore](docs/guide.md#backup-and-restore) your home directory and installed packages.

[Termux:API](termux-api) and its command-line tools are built in. On Android 7 and up, you can check your battery status from the shell.

```sh
termux-battery-status
```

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
