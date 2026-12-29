# Moto Launcher Tweaks

An LSPosed module with two small changes to the Motorola launcher's home
screen.

- **App names in the drawer only.** With the launcher's own **App label**
  setting on **Don't show**, app names disappear from the home screen but stay
  in the app drawer, its folders and its search. Stock hides them everywhere.
  Names inside folders on the home screen stay hidden.
- **No status bar clock on the home screen.** Handy with a clock widget. The
  notification icons move over to the left edge. The clock is back in apps,
  the app drawer, recents and on the Google page left of the home screen, and
  the notification shade keeps its own clock.

## Install

1. Install `MotoLauncherTweaks-<version>.apk`.
2. In LSPosed, enable **Moto Launcher Tweaks**. Its scope is the Moto launcher
   (`com.motorola.launcher3`) and System UI (`com.android.systemui`). Keep both
   ticked: without System UI, the notification shade loses its clock when you
   open it from the home screen.
3. Reboot.
4. To hide the app names, open Home settings and set **App label** to
   **Don't show**.

Needs LSPosed with the modern Xposed API (libxposed API 102 or later).
Tested on the inner screen of a Motorola Razr Fold 2026 running Android 16. The
cover screen has not been tested yet. Other recent Motorola phones may work, but
haven't been tested. Launchers from other manufacturers are not supported.

There is no settings screen. The clock is hidden on every home screen page. With
**App label** on one or two rows, app names look like stock.

## How it works

- **App names.** "Don't show" gives every icon label a horizontal text scale of
  0 in the `BubbleTextView` constructor. The module sets it back to 1 for the
  drawer's icons, suggestions and search results, for drawer folder names
  (`FolderIcon.bindAllAppsFolderIcon`) and for icons in drawer folders
  (`FolderPagedView.createNewView`).
- **Clock, in the launcher.** The launcher holds the `STATUS_BAR` permission, so
  the module calls `StatusBarManager.disable(DISABLE_CLOCK)` from it while the
  home screen is resumed in its normal state. System UI clears the flag by
  itself if the launcher dies.
- **Clock, in System UI.** Every clock view obeys that flag, including the ones
  in the notification shade, so `Clock.disable` is limited to clocks inside the
  status bar. System UI also keeps the hidden clock's space reserved while the
  shade is open. The module frees it right away, so the notification icons
  don't slide when the shade closes.

The log tag is `LauncherTweaks`.

## Uninstall

Disable the module in LSPosed (or uninstall the app) and reboot. App names in
the drawer then follow the **App label** setting again.

## Build

No Gradle. You need JDK 17+, `aapt2`, `d8`, `zipalign` and `apksigner`, plus a
platform `android.jar` (API 34+):

```sh
./build.sh
```

`ANDROID_JAR`, `AAPT_JAR`, `D8_JAR` and `KEYSTORE` override the defaults (see
the top of `build.sh`). The output is `build/MotoLauncherTweaks.apk`.

The libxposed API sources under `app/libxposed-api` are compile-only. LSPosed
provides them at runtime.

## License

Copyright (C) 2026 Henry Tryban

Moto Launcher Tweaks is free software: you can redistribute it and/or modify it under the terms of the
[GNU General Public License, version 3](LICENSE). Anyone who shares this module or a version of it
must share its full source under the same license.

`app/libxposed-api` is from [libxposed](https://github.com/libxposed/api), under Apache 2.0.

### Name

The license covers the code, not the Moto Launcher Tweaks name. Use it only to refer to this module
or to unmodified builds of it. If you publish a modified version, give it a different name and
application ID so it isn't mistaken for this module.

This project is not affiliated with Motorola.
