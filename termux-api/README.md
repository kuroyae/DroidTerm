# Embedded Termux:API

DroidTerm builds the Android API receiver and the command-line tools into the main
`com.termux` APK. The default Android 7+ bootstrap includes the shell and
`am` required by the tools. No standalone plugin APK or `pkg install termux-api`
is needed. Grant runtime permissions to the host app when prompted.

* Android sources and notification icons come from [termux/termux-api at 7d907a4](https://github.com/termux/termux-api/tree/7d907a41dc4812a0177c0afa1afe2263c7bd165c) (0.54.1).
  The host handles initialization and logging. The plugin launcher and settings
  activities are omitted. The receiver stays private to the shared UID.
* The CLI comes from [termux/termux-api-package at 24e3583](https://github.com/termux/termux-api-package/tree/24e3583e6da0eab596a072f384630f58a9ea2278) (0.60.1, [MIT](client/LICENSE)).
  The helper targets the embedded socket and falls back to
  `com.termux/.api.TermuxApiReceiver`. Android 14+ uses the broadcast directly.
* The app installs its own commands in `/data/data/com.termux/files/api/bin`
  on first launch and upgrade. Normal Android 7+ shell sessions prepend that
  directory to PATH. Scripts that hardcode `$PREFIX/bin/termux-*` still use
  the package manager's copy. Use the command name instead.

Build with `./gradlew :app:assembleDebug`. Run `python3 termux-api/check-client.py path/to/app.apk`
with a C compiler and Bash to exercise the broadcast transport against a mock
and verify the bundled scripts and helpers. On device, start a new shell and
check `command -v termux-battery-status`, `termux-api --version` and
`termux-battery-status`. The embedded API requires Android 7 or later.
