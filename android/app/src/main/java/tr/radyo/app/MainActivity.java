package tr.radyo.app;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.Bundle;
import android.webkit.JavascriptInterface;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

public class MainActivity extends Activity {
    private WebView web;

    /** Web sayfasından bildirimi güncelleme köprüsü. */
    private class Bridge {
        @JavascriptInterface public void state(String name, boolean playing) {
            Intent i = new Intent(MainActivity.this, KeepAliveService.class)
                    .putExtra("name", name).putExtra("playing", playing);
            try { startService(i); } catch (Exception ignored) { }
        }
        @JavascriptInterface public void play(String url, boolean hls) { RadioPlayer.play(MainActivity.this, url, hls); }
        @JavascriptInterface public void track(String title) {
            Intent i = new Intent(MainActivity.this, KeepAliveService.class).putExtra("title", title == null ? "" : title);
            try { startService(i); } catch (Exception ignored) { }
        }
        @JavascriptInterface public void station(String id) {
            Intent i = new Intent(MainActivity.this, KeepAliveService.class).putExtra("stationId", id == null ? "" : id);
            try { startService(i); } catch (Exception ignored) { }
        }
        @JavascriptInterface public void setLibrary(String json) {
            getSharedPreferences("lib", MODE_PRIVATE).edit().putString("json", json).apply();
            KeepAliveService.libraryChanged();
        }
        @JavascriptInterface public void pause() { RadioPlayer.pause(); }
        @JavascriptInterface public void resume() { RadioPlayer.resume(); }
        @JavascriptInterface public void stop() { RadioPlayer.stop(); }
        @JavascriptInterface public void setVolume(double v) { RadioPlayer.setVolume((float) v); }
        @JavascriptInterface public void setEq(boolean on, String csv) { RadioPlayer.setEq(on, csv); }
    }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        if (Build.VERSION.SDK_INT >= 33) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 1);
        }
        web = new WebView(this);
        setContentView(web);
        if (Build.VERSION.SDK_INT >= 26) web.setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, false);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setAllowFileAccess(true);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        web.addJavascriptInterface(new Bridge(), "AndroidRadio");
        web.setWebViewClient(new WebViewClient());
        if (b == null) web.loadUrl("file:///android_asset/index.html");
        else web.restoreState(b);
        RadioPlayer.listener = (ev, msg) -> runOnUiThread(() -> {
            if (web == null) return;
            String m = msg.replace("\\", " ").replace("'", " ").replace("\n", " ").replace("\r", " ");
            web.evaluateJavascript("window.nativeEvent&&window.nativeEvent('" + ev + "','" + m + "')", null);
        });
        startKeepAlive();
    }

    private void startKeepAlive() {
        Intent i = new Intent(this, KeepAliveService.class);
        try {
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(i); else startService(i);
        } catch (Exception ignored) { }
    }

    // Geri tuşu: uygulamayı kapatmadan arka plana alır, radyo çalmaya devam eder.
    @Override public void onBackPressed() { moveTaskToBack(true); }

    @Override protected void onSaveInstanceState(Bundle out) { super.onSaveInstanceState(out); web.saveState(out); }

    @Override protected void onDestroy() {
        RadioPlayer.listener = null;
        RadioPlayer.release();
        stopService(new Intent(this, KeepAliveService.class));
        if (web != null) web.destroy();
        super.onDestroy();
    }
}
