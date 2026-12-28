<img src="docs/images/hero.png" alt="DroidTerm on three phones, showing the session overview, floating windows and the backup screen">

DroidTerm is a [Termux](https://github.com/termux/termux-app) fork for people who keep more than one shell open on their phone. It runs the same packages, and [Termux:API](termux-api) is built in.

**[Download the APK](https://github.com/kuroyae/DroidTerm/releases/latest)** &nbsp;·&nbsp; [User guide](docs/guide.md) &nbsp;·&nbsp; [Report a bug](https://github.com/kuroyae/DroidTerm/issues)

## Getting around

| Do this | To |
| :-- | :-- |
| Swipe sideways with two fingers | Move to the next shell |
| Swipe down with two fingers | Show the tabs, then zoom out to every session |
| Double-tap a tab | Float it over your other apps |
| Drag a window to the left or right edge | Fill that half of the screen |
| Double-tap a window’s title bar | Turn it back into a tab |
| Hold the up arrow in the tab bar | Open Settings |

A dot on a tab means there is new output. Sessions sit side by side on one strip, an idea borrowed from [niri](https://github.com/YaLTeR/niri).

## Themes and backups

There are more than 1,000 [color themes](docs/guide.md#color-themes) to download, and you can edit any of them. Install a [Nerd Font](docs/guide.md#fonts) from the same settings, or put [your wallpaper](docs/guide.md#terminal-background) behind the text.

On Android 8 and up, [backups](docs/guide.md#backup-and-restore) save your home directory and installed packages to a single file.

## Install

Most phones need the [latest APK](https://github.com/kuroyae/DroidTerm/releases/latest) with `apt-android-7` and `arm64-v8a` in its name.

> [!WARNING]
> **Back up your files before you uninstall Termux.** Both apps are called `com.termux`, so you can only have one, and Android deletes its files when you uninstall it. You can install one over the other only if their signing keys match.

APKs on the releases page are debug builds signed with Termux’s public test key. Anyone can sign an update with that key, so only install APKs from a source you trust.

## Build

You need JDK 21, Gradle 8.14.3, Android SDK 36 and NDK 29.0.14206865. Point `ANDROID_HOME` at the SDK, then run:

```sh
gradle :app:assembleDebug
```

The APKs end up in `app/build/outputs/apk/debug/`. The first build also downloads the Termux bootstrap archives. Use your own private key if you publish a build.

## License

[GPL-3.0-only, with exceptions](LICENSE.md). DroidTerm is built on the work of the [Termux](https://github.com/termux/termux-app) and [Termux:API](https://github.com/termux/termux-api) contributors.
