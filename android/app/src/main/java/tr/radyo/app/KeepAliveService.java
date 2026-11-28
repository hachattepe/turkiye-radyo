package tr.radyo.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.graphics.drawable.Icon;
import android.media.MediaMetadata;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.Build;
import android.os.Bundle;
import android.os.IBinder;
import android.net.wifi.WifiManager;
import android.os.PowerManager;

/** Arka planda çalma, medya bildirimi (kilit ekranı / ada) ve oynat-durdur kontrolü. */
public class KeepAliveService extends Service {
    public static final String ACTION_TOGGLE = "tr.radyo.app.TOGGLE";
    private PowerManager.WakeLock wl;
    private WifiManager.WifiLock wifiLock;
    private MediaSession session;
    private String name = "";
    private String title = "";
    private boolean playing = false;
    private boolean started = false;

    @Override public IBinder onBind(Intent i) { return null; }

    @Override public void onCreate() {
        super.onCreate();
        session = new MediaSession(this, "TurkiyeRadyo");
        session.setCallback(new MediaSession.Callback() {
            @Override public void onPlay() { if (!playing) toggle(); }
            @Override public void onPause() { if (playing) toggle(); }
        });
        session.setActive(true);
    }

    private void toggle() {
        sendBroadcast(new Intent(ACTION_TOGGLE).setPackage(getPackageName()));
    }

    private void updateSession() {
        session.setMetadata(new MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, name.isEmpty() ? "Türkiye Radyo" : name)
                .putString(MediaMetadata.METADATA_KEY_ARTIST, title.isEmpty() ? "Türkiye Radyo" : title)
                .build());
        session.setPlaybackState(new PlaybackState.Builder()
                .setActions(PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE | PlaybackState.ACTION_PLAY_PAUSE)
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

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && intent.hasExtra("playing")) {
            name = intent.getStringExtra("name") == null ? "" : intent.getStringExtra("name");
            playing = intent.getBooleanExtra("playing", false);
        }
        if (intent != null && intent.hasExtra("title")) {
            title = intent.getStringExtra("title") == null ? "" : intent.getStringExtra("title");
        }
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(new NotificationChannel("radyo", "Radyo", NotificationManager.IMPORTANCE_LOW));
        }
        updateSession();
        setWifiLock(playing);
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

    /** Çalarken Wi-Fi'nin güç tasarrufuna girip yayını kesmesini (cızırtı/kopma) önler. */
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

    @Override public void onDestroy() {
        setWifiLock(false);
        if (wl != null && wl.isHeld()) wl.release();
        if (session != null) { session.setActive(false); session.release(); }
        super.onDestroy();
    }
}
