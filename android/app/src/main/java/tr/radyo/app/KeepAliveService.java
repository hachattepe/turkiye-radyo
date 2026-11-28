package tr.radyo.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.graphics.drawable.Icon;
import android.media.MediaDescription;
import android.media.MediaMetadata;
import android.media.browse.MediaBrowser;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Bundle;
import android.os.PowerManager;
import android.service.media.MediaBrowserService;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** Arka planda çalma, medya bildirimi, Bluetooth/Android Auto kontrolü ve araç ekranı listeleri. */
public class KeepAliveService extends MediaBrowserService {
    public static final String ACTION_TOGGLE = "tr.radyo.app.TOGGLE";
    static volatile KeepAliveService instance;

    private PowerManager.WakeLock wl;
    private WifiManager.WifiLock wifiLock;
    private MediaSession session;
    private String name = "";
    private String title = "";
    private String curId = "";
    private boolean playing = false;
    private boolean started = false;

    private final BroadcastReceiver toggleRx = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) { toggle(); }
    };

    // ---------- yaşam döngüsü ----------
    @Override public void onCreate() {
        super.onCreate();
        instance = this;
        session = new MediaSession(this, "TurkiyeRadyo");
        session.setCallback(new MediaSession.Callback() {
            @Override public void onPlay() { if (!playing) toggle(); }
            @Override public void onPause() { if (playing) toggle(); }
            @Override public void onStop() { if (playing) toggle(); }
            @Override public void onSkipToNext() { skip(1); }
            @Override public void onSkipToPrevious() { skip(-1); }
            @Override public void onPlayFromMediaId(String id, Bundle extras) {
                JSONObject s = findStation(id);
                if (s != null) startStation(s);
            }
        });
        session.setActive(true);
        setSessionToken(session.getSessionToken());
        IntentFilter f = new IntentFilter(ACTION_TOGGLE);
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(toggleRx, f, Context.RECEIVER_NOT_EXPORTED);
        else registerReceiver(toggleRx, f);
        RadioPlayer.serviceListener = (ev, msg) -> {
            if ("playing".equals(ev)) playing = true;
            else if ("paused".equals(ev) || "error".equals(ev)) playing = false;
            else if ("title".equals(ev)) title = msg == null ? "" : msg;
            refresh();
        };
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && intent.hasExtra("playing")) {
            name = intent.getStringExtra("name") == null ? "" : intent.getStringExtra("name");
            playing = intent.getBooleanExtra("playing", false);
        }
        if (intent != null && intent.hasExtra("title")) {
            title = intent.getStringExtra("title") == null ? "" : intent.getStringExtra("title");
        }
        if (intent != null && intent.hasExtra("stationId")) {
            curId = intent.getStringExtra("stationId") == null ? "" : intent.getStringExtra("stationId");
            if (!curId.isEmpty()) prefs().edit().putString("last", curId).apply();
        }
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(new NotificationChannel("radyo", "Radyo", NotificationManager.IMPORTANCE_LOW));
        }
        setWifiLock(playing);
        updateSession();
        Notification n = build();
        if (!started) {
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
            } else {
                startForeground(1, n);
            }
            started = true;
        } else {
            nm.notify(1, n);
        }
        if (wl == null) {
            PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
            wl = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "radyo:wl");
            wl.acquire();
        }
        return START_STICKY;
    }

    @Override public void onDestroy() {
        instance = null;
        RadioPlayer.serviceListener = null;
        try { unregisterReceiver(toggleRx); } catch (Exception ignored) { }
        setWifiLock(false);
        if (wl != null && wl.isHeld()) wl.release();
        if (session != null) { session.setActive(false); session.release(); }
        super.onDestroy();
    }

    // ---------- kontrol ----------
    private SharedPreferences prefs() { return getSharedPreferences("lib", MODE_PRIVATE); }

    private void toggle() {
        if (playing) {
            RadioPlayer.pause();
        } else if (RadioPlayer.hasMedia()) {
            RadioPlayer.resume();
        } else {
            JSONObject s = findStation(prefs().getString("last", ""));
            if (s != null) startStation(s);
        }
    }

    private JSONArray lib(String key) {
        try {
            JSONObject o = new JSONObject(prefs().getString("json", "{}"));
            JSONArray a = o.optJSONArray(key);
            return a == null ? new JSONArray() : a;
        } catch (Exception e) { return new JSONArray(); }
    }

    private JSONObject findStation(String id) {
        if (id == null || id.isEmpty()) return null;
        String[] keys = {"fav", "pop", "recent"};
        for (String k : keys) {
            JSONArray a = lib(k);
            for (int i = 0; i < a.length(); i++) {
                JSONObject s = a.optJSONObject(i);
                if (s != null && id.equals(s.optString("id"))) return s;
            }
        }
        return null;
    }

    private void startStation(JSONObject s) {
        name = s.optString("name");
        curId = s.optString("id");
        title = "";
        playing = true;
        prefs().edit().putString("last", curId).apply();
        try {
            Intent i = new Intent(this, KeepAliveService.class);
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(i); else startService(i);
        } catch (Exception ignored) { }
        RadioPlayer.play(this, s.optString("url"), s.optBoolean("hls"));
        RadioPlayer.emit("station", curId);
        refresh();
    }

    private void skip(int d) {
        String key = "fav";
        boolean inFav = false, inPop = false;
        JSONArray fav = lib("fav"), pop = lib("pop");
        for (int i = 0; i < fav.length(); i++) if (curId.equals(fav.optJSONObject(i).optString("id"))) inFav = true;
        for (int i = 0; i < pop.length(); i++) if (curId.equals(pop.optJSONObject(i).optString("id"))) inPop = true;
        if (inFav) key = "fav";
        else if (inPop) key = "pop";
        else key = fav.length() > 0 ? "fav" : "pop";
        JSONArray a = key.equals("fav") ? fav : pop;
        int n = a.length();
        if (n == 0) return;
        int idx = -1;
        for (int i = 0; i < n; i++) if (curId.equals(a.optJSONObject(i).optString("id"))) idx = i;
        if (idx < 0) idx = d > 0 ? -1 : 0;
        int next = ((idx + d) % n + n) % n;
        JSONObject s = a.optJSONObject(next);
        if (s != null) startStation(s);
    }

    // ---------- bildirim / oturum ----------
    private void refresh() {
        try {
            updateSession();
            if (started) {
                NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
                nm.notify(1, build());
            }
        } catch (Exception ignored) { }
    }

    private void updateSession() {
        session.setMetadata(new MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, name.isEmpty() ? "Türkiye Radyo" : name)
                .putString(MediaMetadata.METADATA_KEY_ARTIST, title.isEmpty() ? "Türkiye Radyo" : title)
                .build());
        long actions = PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE | PlaybackState.ACTION_PLAY_PAUSE
                | PlaybackState.ACTION_STOP | PlaybackState.ACTION_SKIP_TO_NEXT | PlaybackState.ACTION_SKIP_TO_PREVIOUS
                | PlaybackState.ACTION_PLAY_FROM_MEDIA_ID;
        session.setPlaybackState(new PlaybackState.Builder()
                .setActions(actions)
                .setState(playing ? PlaybackState.STATE_PLAYING : PlaybackState.STATE_PAUSED,
                        PlaybackState.PLAYBACK_POSITION_UNKNOWN, 1f)
                .build());
    }

    private Notification build() {
        String ch = "radyo";
        Intent open = new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent pi = PendingIntent.getActivity(this, 0, open, PendingIntent.FLAG_IMMUTABLE);
        Intent t = new Intent(ACTION_TOGGLE).setPackage(getPackageName());
        PendingIntent tp = PendingIntent.getBroadcast(this, 1, t, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        Notification.Builder b = Build.VERSION.SDK_INT >= 26 ? new Notification.Builder(this, ch) : new Notification.Builder(this);
        int icon = playing ? android.R.drawable.ic_media_pause : android.R.drawable.ic_media_play;
        Notification.Action act = new Notification.Action.Builder(
                Icon.createWithResource(this, icon), playing ? "Durdur" : "Oynat", tp).build();
        b.setContentTitle(name.isEmpty() ? "Türkiye Radyo" : name)
         .setContentText(playing ? (title.isEmpty() ? "Çalıyor" : title) : "Duraklatıldı")
         .setSmallIcon(android.R.drawable.ic_media_play)
         .setContentIntent(pi).setOngoing(true).addAction(act)
         .setCategory(Notification.CATEGORY_TRANSPORT)
         .setVisibility(Notification.VISIBILITY_PUBLIC)
         .setStyle(new Notification.MediaStyle()
                 .setMediaSession(session.getSessionToken())
                 .setShowActionsInCompactView(0));
        // Android 16+ canlı bildirim (durum çubuğu / ada) isteği; eski sürümlerde yok sayılır.
        Bundle ex = new Bundle();
        ex.putBoolean("android.requestPromotedOngoing", true);
        b.addExtras(ex);
        return b.build();
    }

    /** Çalarken Wi-Fi'nin güç tasarrufuna girip yayını kesmesini önler. */
    private void setWifiLock(boolean on) {
        try {
            if (wifiLock == null) {
                WifiManager wm = (WifiManager) getApplicationContext().getSystemService(WIFI_SERVICE);
                if (wm == null) return;
                int mode = Build.VERSION.SDK_INT >= 29 ? WifiManager.WIFI_MODE_FULL_LOW_LATENCY : WifiManager.WIFI_MODE_FULL_HIGH_PERF;
                wifiLock = wm.createWifiLock(mode, "radyo:wifi");
                wifiLock.setReferenceCounted(false);
            }
            if (on && !wifiLock.isHeld()) wifiLock.acquire();
            else if (!on && wifiLock.isHeld()) wifiLock.release();
        } catch (Exception ignored) { }
    }

    // ---------- Android Auto / araç ekranı ----------
    @Override public BrowserRoot onGetRoot(String clientPackageName, int clientUid, Bundle rootHints) {
        return new BrowserRoot("root", null);
    }

    @Override public void onLoadChildren(String parentId, Result<List<MediaBrowser.MediaItem>> result) {
        List<MediaBrowser.MediaItem> out = new ArrayList<>();
        if ("root".equals(parentId)) {
            out.add(folder("fav", "Favoriler"));
            out.add(folder("pop", "Popüler"));
            out.add(folder("recent", "Son dinlenenler"));
        } else {
            JSONArray a = lib(parentId);
            for (int i = 0; i < a.length(); i++) {
                JSONObject s = a.optJSONObject(i);
                if (s == null) continue;
                MediaDescription d = new MediaDescription.Builder()
                        .setMediaId(s.optString("id"))
                        .setTitle(s.optString("name"))
                        .setSubtitle(s.optString("sub"))
                        .build();
                out.add(new MediaBrowser.MediaItem(d, MediaBrowser.MediaItem.FLAG_PLAYABLE));
            }
        }
        result.sendResult(out);
    }

    private MediaBrowser.MediaItem folder(String id, String title) {
        MediaDescription d = new MediaDescription.Builder().setMediaId(id).setTitle(title).build();
        return new MediaBrowser.MediaItem(d, MediaBrowser.MediaItem.FLAG_BROWSABLE);
    }

    /** Web sayfası liste değiştirince araç ekranını günceller. */
    static void libraryChanged() {
        KeepAliveService s = instance;
        if (s == null) return;
        try {
            s.notifyChildrenChanged("fav");
            s.notifyChildrenChanged("pop");
            s.notifyChildrenChanged("recent");
        } catch (Exception ignored) { }
    }
}
