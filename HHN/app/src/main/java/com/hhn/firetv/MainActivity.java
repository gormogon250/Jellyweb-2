package com.hhn.firetv;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.os.Bundle;
import android.os.Build;
import android.util.Log;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.webkit.CookieManager;
import android.webkit.JavascriptInterface;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.SslErrorHandler;
import android.net.http.SslError;
import android.webkit.ValueCallback;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Toast;

public class MainActivity extends Activity {

    // ====================================================================
    //  CONFIG  — the only things you should normally need to touch
    // ====================================================================

    /** Your Jellyfin web client. */
    private static final String SERVER_URL = "http://192.168.1.222:8096/";

    /**
     * Force Jellyfin's TV layout (focus / D-pad spatial navigation), locked to
     * this device. Works by appending a TV token to the user agent so the web
     * client auto-detects a TV at load — no need to reach the in-app Display
     * Mode setting with the remote, and it never touches your other devices.
     *
     * Flip to false and rebuild if TV layout ever fights your CSS or plugin;
     * that's your safe off-switch (you change it here on the PC, not in the UI).
     *
     * NOTE: this also makes Jellyfin treat the client as a TV for playback
     * (different device profile, e.g. MPEG-TS direct play), so keep half an eye
     * on live-TV transcode behaviour after enabling it.
     */
    private static final boolean FORCE_TV_MODE = true;

    /**
     * Force the *desktop* layout instead (mouse-oriented). Ignored when
     * FORCE_TV_MODE is true. Set this true (and TV mode false) if you'd rather
     * have the full desktop client than the TV one.
     */
    private static final boolean FORCE_DESKTOP_LAYOUT = false;

    /**
     * Extra CSS injected on top of whatever the server's Custom CSS field
     * already serves. Leave "" if you only use Dashboard -> General -> Custom CSS.
     * Handy for TV-only overrides (e.g. hide a cursor, bump font sizes).
     */
    private static final String EXTRA_CSS = "";

    /**
     * Initial zoom, as a percentage. Fire TV's high display density makes
     * Jellyfin render oversized ("too zoomed in"); lower this to shrink the
     * whole UI. 0 = leave WebView default. Start ~60 and nudge 45–100 to taste.
     */
    private static final int INITIAL_SCALE = 60;

    /**
     * Key-reader. When true, every button press shows its keycode on screen,
     * so you can see which TV-remote buttons actually reach the app (vs. ones
     * the TV keeps for itself over CEC). Set false once you've mapped them.
     */
    private static final boolean DEBUG_KEYS = false;

    /**
     * CSS selector for the Live TV details-page Play button, used by the
     * bridge's playNow() to jump a tuned channel straight into video. Your
     * plugin can pass its own selector to playNow(...) to override this.
     */
    private static final String DEFAULT_PLAY_SELECTOR = ".btnPlay";

    // ====================================================================

    private WebView web;
    private long lastBackPress = 0L;

    @SuppressLint("SetJavaScriptEnabled")
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        // Keep the screen awake the whole time live TV is on.
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        // Black behind the WebView so there's no white flash on launch.
        getWindow().getDecorView().setBackgroundColor(0xFF000000);

        web = new WebView(this);
        web.setLayoutParams(new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        web.setBackgroundColor(0xFF000000);
        // No blue overscroll glow or scrollbars on a TV.
        web.setOverScrollMode(View.OVER_SCROLL_NEVER);
        web.setVerticalScrollBarEnabled(false);
        web.setHorizontalScrollBarEnabled(false);
        setContentView(web);

        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);   // live TV autoplays
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_ALWAYS_ALLOW);
        s.setCacheMode(WebSettings.LOAD_DEFAULT);
        // Zoom out the oversized TV rendering. setInitialScale is the lever,
        // but overview-mode was overriding it (that's why 60 looked unchanged),
        // so it's off here and the scale value actually takes effect now.
        s.setUseWideViewPort(true);
        s.setLoadWithOverviewMode(false);
        if (INITIAL_SCALE > 0) {
            web.setInitialScale(INITIAL_SCALE);
        }
        s.setBuiltInZoomControls(false);
        s.setDisplayZoomControls(false);
        s.setSupportZoom(false);

        if (FORCE_TV_MODE) {
            // Append a TV token so Jellyfin's browser detection flips the web
            // client into TV layout (D-pad focus navigation). Strip "Mobile"
            // first so mobile detection can't win over TV detection.
            String ua = s.getUserAgentString().replace("Mobile", "").trim();
            if (!ua.toLowerCase().contains("tv")) {
                ua = ua + " SmartTV";
            }
            s.setUserAgentString(ua);
        } else if (FORCE_DESKTOP_LAYOUT) {
            // Strip the mobile tokens so Jellyfin hands us the desktop client.
            String ua = s.getUserAgentString()
                    .replace("Mobile", "")
                    .replace("Android", "Linux");
            s.setUserAgentString(ua);
        }

        // Persist the login token / cookies across restarts.
        CookieManager.getInstance().setAcceptCookie(true);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            CookieManager.getInstance().setAcceptThirdPartyCookies(web, true);
        }

        // Lets you debug the running page from your PC via chrome://inspect.
        WebView.setWebContentsDebuggingEnabled(true);

        // Pair the APK with your JS injector: exposes window.HHNBridgeNative
        // so the plugin can ask the native side to do things it can't do in
        // pure page JS (reliable play-click, navigation, logging).
        web.addJavascriptInterface(new HHNBridge(), "HHNBridgeNative");

        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                return false; // keep all navigation inside the app
            }

            @Override
            public void onPageFinished(WebView v, String url) {
                if (!EXTRA_CSS.isEmpty()) {
                    String css = EXTRA_CSS.replace("\\", "\\\\")
                                          .replace("`", "\\`");
                    v.evaluateJavascript(
                        "(function(){var s=document.getElementById('hhn-extra-css');" +
                        "if(!s){s=document.createElement('style');s.id='hhn-extra-css';" +
                        "document.head.appendChild(s);}s.textContent=`" + css + "`;})();",
                        null);
                }
            }

            // Self-signed cert on the LAN? Proceed. Remove this whole method
            // if you serve Jellyfin over real public HTTPS.
            @Override
            public void onReceivedSslError(WebView v, SslErrorHandler h, SslError e) {
                h.proceed();
            }

            // The stick has little RAM; under pressure Android can kill the
            // WebView's render process, which otherwise takes the whole app
            // down (your crash to the home screen). Catch it and rebuild the
            // activity instead, so it just reloads rather than dying.
            @Override
            public boolean onRenderProcessGone(WebView v, RenderProcessGoneDetail detail) {
                if (web != null) {
                    ViewGroup parent = (ViewGroup) web.getParent();
                    if (parent != null) parent.removeView(web);
                    web.destroy();
                    web = null;
                }
                recreate();
                return true; // we handled it; don't crash
            }
        });

        if (savedInstanceState == null) {
            web.loadUrl(SERVER_URL);
        }
    }

    // --- Number-key passthrough for external controllers / remotes --------
    //
    // Fire TV's own remote has no number keys, but Bluetooth/USB controllers,
    // CEC TV remotes and universal remotes send KEYCODE_0..9 (7-16) and the
    // numpad variants (144-153). The WebView on TV often swallows these, so we
    // grab them here and fire a synthetic keydown/keyup into the page. That's
    // what your Channel Tuner numpad listens for.

    @Override
    public boolean dispatchKeyEvent(KeyEvent e) {
        int code = e.getKeyCode();
        int digit = digitFor(code);

        // Key-reader: show what every button sends, so you can see which
        // TV-remote buttons reach the app and map a universal remote.
        if (DEBUG_KEYS && e.getAction() == KeyEvent.ACTION_DOWN) {
            Toast.makeText(this,
                    "key " + code + "  (" + KeyEvent.keyCodeToString(code) + ")",
                    Toast.LENGTH_SHORT).show();
        }

        if (digit >= 0) {
            if (e.getAction() == KeyEvent.ACTION_DOWN) {
                injectDigit(digit, "keydown");
                injectDigit(digit, "keyup");
            }
            return true; // consume so the page never sees it twice
        }

        // The Fire remote's Menu (☰) button has no useful job inside the
        // WebView, so map it to the "i" key that opens your Channel Browse
        // Strip. KEYCODE_INFO (165) is the dedicated "i"/info button on most
        // TV remotes, mapped to the same thing — IF the TV forwards it.
        if (code == KeyEvent.KEYCODE_MENU || code == KeyEvent.KEYCODE_INFO) {
            if (e.getAction() == KeyEvent.ACTION_DOWN) {
                injectKey("i", "KeyI", 73, "keydown");
                injectKey("i", "KeyI", 73, "keyup");
            }
            return true;
        }

        // Guide button (KEYCODE_GUIDE 172). Override whatever it would do and
        // hand off to your plugin's guide via a callback it registers. Only
        // fires if the TV forwards this key rather than eating it for its EPG.
        if (code == KeyEvent.KEYCODE_GUIDE) {
            if (e.getAction() == KeyEvent.ACTION_DOWN) fireRemote("guide");
            return true;
        }

        // Coloured buttons. 183–186 are the STANDARD Android colour-button
        // keycodes, so this maps by colour and works on any compliant remote,
        // not just this one. Each forwards to a plugin callback so you assign
        // behaviour plugin-side (e.g. blue → guide, red → info) with no rebuild.
        String colour = colourFor(code);
        if (colour != null) {
            if (e.getAction() == KeyEvent.ACTION_DOWN) fireRemote(colour);
            return true;
        }

        return super.dispatchKeyEvent(e);
    }

    private static String colourFor(int keyCode) {
        switch (keyCode) {
            case KeyEvent.KEYCODE_PROG_RED:    return "red";
            case KeyEvent.KEYCODE_PROG_GREEN:  return "green";
            case KeyEvent.KEYCODE_PROG_YELLOW: return "yellow";
            case KeyEvent.KEYCODE_PROG_BLUE:   return "blue";
            default: return null;
        }
    }

    /** Call window.__hhnRemote.<name>() if the plugin has registered it. */
    private void fireRemote(String name) {
        if (web == null) return;
        web.evaluateJavascript(
            "(window.__hhnRemote&&window.__hhnRemote." + name + ")"
          + "?window.__hhnRemote." + name + "():0;", null);
    }

    private static int digitFor(int keyCode) {
        if (keyCode >= KeyEvent.KEYCODE_0 && keyCode <= KeyEvent.KEYCODE_9) {
            return keyCode - KeyEvent.KEYCODE_0;
        }
        if (keyCode >= KeyEvent.KEYCODE_NUMPAD_0 && keyCode <= KeyEvent.KEYCODE_NUMPAD_9) {
            return keyCode - KeyEvent.KEYCODE_NUMPAD_0;
        }
        return -1;
    }

    private void injectDigit(int d, String type) {
        injectKey(String.valueOf(d), "Digit" + d, 48 + d, type);
    }

    private void injectKey(String key, String code, int keyCode, String type) {
        // Build a KeyboardEvent the page's listeners will accept: key, code,
        // keyCode and which all set, dispatched on the focused node with
        // bubbles:true so global keydown handlers (your plugin) catch it once.
        String js =
            "(function(){var k='" + key + "',c='" + code + "',kc=" + keyCode + ",t='" + type + "';" +
            "var e;try{e=new KeyboardEvent(t,{key:k,code:c," +
            "location:0,bubbles:true,cancelable:true,composed:true});}" +
            "catch(x){e=document.createEvent('Event');e.initEvent(t,true,true);}" +
            "try{Object.defineProperty(e,'keyCode',{get:function(){return kc;}});}catch(x){}" +
            "try{Object.defineProperty(e,'which',{get:function(){return kc;}});}catch(x){}" +
            "try{Object.defineProperty(e,'key',{get:function(){return k;}});}catch(x){}" +
            "var tgt=document.activeElement||document.body||document.documentElement||document;" +
            "tgt.dispatchEvent(e);})();";
        web.evaluateJavascript(js, null);
    }

    // --- Reliable "click the Play button" loop, anchored to UI-thread ticks
    // rather than fragile in-page timers. Retries for ~3s so it survives the
    // SPA's async render after a channel navigation. Used by the bridge's
    // playNow() to take a tuned channel straight into video.
    private void startPlayClickLoop(final String selector, final int attempt) {
        if (web == null || attempt > 20) return;
        final String sel = "'" + selector.replace("\\", "\\\\").replace("'", "\\'") + "'";
        String js =
            "(function(){try{var el=document.querySelector(" + sel + ");" +
            "if(el){el.click();return 'clicked';}return 'wait';}catch(e){return 'err';}})();";
        web.evaluateJavascript(js, new ValueCallback<String>() {
            @Override public void onReceiveValue(String value) {
                if (value != null && value.contains("clicked")) return; // done
                web.postDelayed(new Runnable() {
                    @Override public void run() { startPlayClickLoop(selector, attempt + 1); }
                }, 150);
            }
        });
    }

    // --- Bridge exposed to the page as window.HHNBridgeNative -------------
    // Your JS injector calls these. Web work is bounced to the UI thread
    // because @JavascriptInterface methods run on a separate bridge thread.
    private class HHNBridge {

        /** Take a freshly-tuned channel from its details page into video.
         *  Call right after your plugin navigates to /details?id=...  */
        @JavascriptInterface
        public void playNow(final String selector) {
            final String sel = (selector == null || selector.isEmpty())
                    ? DEFAULT_PLAY_SELECTOR : selector;
            runOnUiThread(new Runnable() {
                @Override public void run() { startPlayClickLoop(sel, 0); }
            });
        }

        @JavascriptInterface
        public void playNow() { playNow(null); }

        /** Navigate within your Jellyfin server (pass a path like
         *  "web/index.html#!/livetv.html"). */
        @JavascriptInterface
        public void navigate(final String path) {
            if (path == null) return;
            final String p = path.startsWith("/") ? path.substring(1) : path;
            runOnUiThread(new Runnable() {
                @Override public void run() {
                    if (web != null) web.loadUrl(SERVER_URL + p);
                }
            });
        }

        @JavascriptInterface
        public void reload() {
            runOnUiThread(new Runnable() {
                @Override public void run() { if (web != null) web.reload(); }
            });
        }

        /** Write to logcat so you can trace the plugin from your PC. */
        @JavascriptInterface
        public void log(String msg) { Log.d("HHNBridge", String.valueOf(msg)); }
    }


    @Override
    public void onBackPressed() {
        if (web.canGoBack()) {
            web.goBack();
            return;
        }
        long now = System.currentTimeMillis();
        if (now - lastBackPress < 2000) {
            super.onBackPressed();
        } else {
            lastBackPress = now;
            // (optional: a Toast here if you want a "press back again" hint)
        }
    }

    // --- Immersive fullscreen: no status/nav bars -------------------------
    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) goImmersive();
    }

    @SuppressWarnings("deprecation")
    private void goImmersive() {
        getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE
              | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
              | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
              | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
              | View.SYSTEM_UI_FLAG_FULLSCREEN
              | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
    }

    // --- Lifecycle: keep the WebView alive, don't reload on resume --------
    @Override protected void onPause()   { super.onPause();   web.onPause(); }
    @Override protected void onResume()  { super.onResume();  web.onResume(); goImmersive(); }
    @Override protected void onSaveInstanceState(Bundle b) { super.onSaveInstanceState(b); web.saveState(b); }
    @Override protected void onRestoreInstanceState(Bundle b) { super.onRestoreInstanceState(b); web.restoreState(b); }
    @Override protected void onDestroy() {
        if (web != null) {
            ((ViewGroup) web.getParent()).removeView(web);
            web.destroy();
            web = null;
        }
        super.onDestroy();
    }
}
