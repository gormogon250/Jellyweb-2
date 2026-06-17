# HHN Fire TV APK ↔ Live Enhanced plugin bridge

Hand this to the Claude session that works on the Live Enhanced plugin. It
describes the native bridge the Fire TV WebView wrapper exposes, so the plugin
can drive things it can't do in pure page JS.

## How the plugin reaches the native side

When Live Enhanced runs inside the HHN Fire TV APK (not a normal browser), a
native object is injected as **`window.HHNBridgeNative`**. Always feature-detect
it so the plugin still runs fine in a desktop/mobile browser:

```js
const native = window.HHNBridgeNative || null;
```

### Methods on `window.HHNBridgeNative`

- **`playNow(selector?)`** — Clicks the Live TV details-page **Play** button,
  retrying for ~3 s so it survives the SPA's async render. Call it immediately
  after navigating to a channel's `/details?id=...` page to go straight into
  video instead of leaving the user on the details page. If your play button
  isn't `.btnPlay`, pass your known-good selector (the one `waitAndClickPlay()`
  uses), e.g. `native.playNow('.detailPagePrimaryContainer .btnPlay')`.
- **`navigate(path)`** — Loads a path under the Jellyfin server, e.g.
  `native.navigate('web/index.html#!/livetv.html')`.
- **`reload()`** — Reloads the page.
- **`log(msg)`** — Writes to Android logcat (tag `HHNBridge`) for debugging
  from a PC.

### Recommended "direct channel open" flow

Replace the current behaviour where tuning lands on the channel page:

```js
function tuneToChannel(channelId) {
  // however you currently navigate — keep using /details?id= since the
  // playback API isn't reachable from injected JS in 10.11.11
  location.assign(`#!/details?id=${channelId}`);     // or your existing nav
  if (window.HHNBridgeNative) {
    window.HHNBridgeNative.playNow(/* optional selector */);  // → direct video
  }
}
```

The retry loop lives natively, so you don't need an in-page `setTimeout` race
anymore for this path.

## Callbacks the native side calls on the plugin

Register these on `window` so physical remote buttons can drive the plugin.
The native side invokes them only if they exist:

- **`window.__hhnRemote.guide()`** — the remote's Guide button (if the TV
  forwards it; often it doesn't over CEC).
- **`window.__hhnRemote.red()` / `.green()` / `.yellow()` / `.blue()`** — the
  four coloured buttons. These use the standard Android colour keycodes
  (183–186), so they work on any compliant remote, not just one model.

### Recommended mapping (Harry's intent)

The `i` and Guide buttons on his TV remote are eaten by the TV over CEC, so the
coloured buttons stand in for them:

- **blue → open OUR guide** (the Live Enhanced guide, not the TV's EPG)
- **red → the "i"/info action**: while watching, open the Channel Browse Strip;
  while in the guide browser, show the **highlighted** programme's episode
  info (branch on whether the guide is open / what cell is `programCell-active`)
- green / yellow → free for you to assign (e.g. Channel Surfer, Guide Filter)

```js
window.__hhnRemote = {
  guide() { /* open Live Enhanced guide */ },
  blue()  { /* same as guide() */ },
  red() {
    if (/* guide browser is open */) {
      /* show info for the highlighted programCell-active cell */
    } else {
      /* open the Channel Browse Strip (same as the 'i' key) */
    }
  },
  green()  { /* unassigned for now */ },
  yellow() { /* unassigned for now */ },
};
```


## Buttons already bridged natively (no plugin change needed)

These physical keys are already turned into the web events your existing
handlers listen for, so your current numpad / strip code should just work:

- **Number keys 0–9** (and numpad) → `keydown`/`keyup` with `key`, `code`
  (`Digit{n}`), `keyCode` (48+n). Drives the Channel Tuner numpad.
- **Menu (☰) and Info (`i`) buttons** → `keydown`/`keyup` for the **`i`** key
  (`KeyI`, keyCode 73). Opens your Channel Browse Strip.

## Important caveat (why some buttons may never fire)

If the TV remote is talking to the Fire TV over HDMI-CEC, the TV keeps many of
its own buttons (numbers, guide, info) for its tuner/EPG and only forwards a
subset to the Fire TV. Any button the TV eats never reaches the app, so neither
the native bridge nor the plugin can see it. The APK's on-screen key-reader
(`DEBUG_KEYS`) shows which buttons actually arrive; map only those. A Bluetooth
remote/controller paired directly to the Fire TV bypasses the TV and delivers
everything.
