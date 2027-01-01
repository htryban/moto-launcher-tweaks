# Moto Launcher Tweaks

An LSPosed module with changes to the Motorola launcher's home screen, Overview
(recent apps) and the dock inside apps.

- **App names in the drawer only.** With the launcher's own **App label**
  setting on **Don't show**, app names disappear from the home screen but stay
  in the app drawer, its folders and its search. Stock hides them everywhere.
  Names inside folders on the home screen stay hidden.
- **No status bar clock on the home screen.** Handy with a clock widget. The
  notification icons move over to the left edge. The clock is back in apps,
  the app drawer, recents and on the Google page left of the home screen, and
  the notification shade keeps its own clock.
- **Select text in Overview.** Like on Pixel phones: copy text from any app's
  card, also in apps that don't let you select it. On the large screen the lock
  button on each card becomes **Select text**, and **Lock**/**Unlock** moves into
  the card's menu. App pairs get the button too and show both apps at once. On
  the phone layout, **Select text** is in that menu. The
  card opens large and frozen; tap or hold a word, drag the handles, pinch to
  zoom. Apps that block screenshots can't be read. Latin script only.
- **Floating dock inside apps.** On the large screen, the dock is a frosted bar
  that floats above the screen edge, in the style of the OnePlus Open. It follows
  your finger when you swipe up slowly. It hides after about 3 seconds, when you
  tap beside it or when you pull it down. All apps and **Recent files** are on
  the left, then your pinned apps and the recent ones.
- **Recent files in the dock.** A panel with images, documents and other files
  (video, audio, apps) from the last 30 days. Tap a file to open it, or hold and
  drag it into the app behind. It needs **All files access**, see below.

## Install

1. Install `MotoLauncherTweaks-<version>.apk`.
2. In LSPosed, enable **Moto Launcher Tweaks**. Its scope is the Moto launcher
   (`com.motorola.launcher3`) and System UI (`com.android.systemui`). Keep both
   ticked: without System UI, the notification shade loses its clock when you
   open it from the home screen.
3. Reboot.
4. To hide the app names, open Home settings and set **App label** to
   **Don't show**.
5. For **Recent files**, tap its button in the dock, then **Turn on**, and allow
   **All files access** for Moto Launcher Tweaks. Everything else works without it.

Needs LSPosed with the modern Xposed API (libxposed API 102 or later).
Tested on a Motorola Razr Fold 2026 running Android 16. On the cover screen, the
app names and the clock haven't been tested. Folders in the floating dock haven't
been tested either. Other recent Motorola phones may work, but
haven't been tested. Launchers from other manufacturers are not supported.

There is no settings screen, so the floating dock can't be turned off on its own. The clock is hidden on every home screen page. With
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

- **Select text.** The module freezes the live card the way the launcher's
  screenshot button does, takes the card's snapshot and hands it to this app's
  own process, where ML Kit's bundled recognizer reads it. It works offline, the
  app has no internet permission, and nothing is stored. The result is shown in
  a window of the launcher.
- **Floating dock.** It is still the launcher's own dock (the transient taskbar).
  The module changes its sizes in `DeviceProfile`, lays out the icons, draws the
  background with a window blur and replaces the slide animation with springs.
- **Recent files.** The launcher can't read files, so this app's `FilesProvider`
  lists them from MediaStore and makes the thumbnails. It answers only the
  launcher. It never changes or stores files, and the app has no internet
  permission.

The log tag is `LauncherTweaks`.

## Uninstall

Disable the module in LSPosed (or uninstall the app) and reboot. App names in
the drawer then follow the **App label** setting again.

## Build

You need JDK 17+ and the Android SDK (platform 37). `gradle.properties` is set up
for building on an arm64 phone; its comments say what to drop on a PC.

```sh
./build.sh
```

`KEYSTORE` overrides the signing key. The output is `build/MotoLauncherTweaks.apk`.
`./build.sh debug` makes a second app that shows a test picture in the text view.

The libxposed API sources under `app/libxposed-api` are compile-only. LSPosed
provides them at runtime.

## License

Copyright (C) 2026 Henry Tryban

Moto Launcher Tweaks is free software: you can redistribute it and/or modify it under the terms of the
[GNU General Public License, version 3](LICENSE). Anyone who shares this module or a version of it
must share its full source under the same license.

`app/libxposed-api` is from [libxposed](https://github.com/libxposed/api), under Apache 2.0.

As an additional permission under section 7 of the GPL, you may combine this module with Google's
ML Kit and Google Play services libraries and distribute the result.

### Name

The license covers the code, not the Moto Launcher Tweaks name. Use it only to refer to this module
or to unmodified builds of it. If you publish a modified version, give it a different name and
application ID so it isn't mistaken for this module.

This project is not affiliated with Motorola.
