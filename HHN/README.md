# HHN Live TV — Fire TV WebView wrapper

A thin, optimised WebView shell that opens your Jellyfin web client on Fire TV,
so your server-side Custom CSS and the Live Enhanced plugin render exactly like
they do in a browser — and so number keys from external controllers reach the
Channel Tuner numpad.

## What's in here vs the old basic WebView
- **Number-key passthrough** — KEYCODE_0..9 and the numpad variants are caught
  at the Activity and re-fired into the page as real `keydown`/`keyup` events,
  so your Channel Tuner numpad works from BT/USB controllers, CEC and universal
  remotes. (The Fire remote itself still has no number keys — that's hardware.)
- **Forced TV layout** — `FORCE_TV_MODE` makes Jellyfin auto-detect a TV and
  switch to its D-pad / focus navigation, locked to this device only, on from
  first load (no need to reach the in-app Display Mode setting with the remote).
  Flip the flag off and rebuild if it ever fights your CSS/plugin.
- **No reloads** — `configChanges` + `saveState/restoreState` keep your session
  alive; the page doesn't reload when the activity blinks.
- **Live-TV friendly** — autoplay without gesture, screen kept awake, immersive
  fullscreen (no status/nav bars), black background (no white flash), overscroll
  glow and scrollbars removed.
- **Persistent login** — cookies + DOM storage retained across restarts.
- **Back button** — walks Jellyfin's history, double-tap to exit.
- **Remote debugging** — `chrome://inspect` from your PC works while it runs.
- **Proper Fire TV banner + icon** so it appears cleanly in the apps row.

## Configure
Everything you'd normally change is at the top of
`app/src/main/java/com/hhn/firetv/MainActivity.java`:
- `SERVER_URL` — already set to `http://192.168.1.222:8096/`
- `FORCE_TV_MODE` — true by default; the device-locked TV layout. Set false to
  drop back to desktop layout (or set `FORCE_DESKTOP_LAYOUT` true)
- `EXTRA_CSS` — optional TV-only CSS on top of your Dashboard Custom CSS

If the server isn't at `192.168.1.222`, also update the IP in
`app/src/main/res/xml/network_security_config.xml`.

## Build
1. Open this folder in Android Studio → let it Gradle-sync (it'll fetch the
   wrapper + AGP 8.2.2 automatically; needs JDK 17, which Studio bundles).
2. **Build → Build Bundle(s) / APK(s) → Build APK(s)**.
3. The APK lands in `app/build/outputs/apk/debug/app-debug.apk`.

## Sideload to the Fire TV
On the stick: Settings → My Fire TV → Developer Options → enable **ADB Debugging**
and **Apps from Unknown Sources**. Note its IP (Settings → My Fire TV → About →
Network). Then from your PC (ADB ships with Android Studio):

```
adb connect <firetv-ip>:5555
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

`-r` reinstalls over the old one without losing your login.
