package tr.radyo.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.graphics.drawable.Icon;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;

/** Ekran kapanınca radyonun çalmaya devam etmesi için ön plan servisi + bildirimde oynat/durdur. */
public class KeepAliveService extends Service {
    public static final String ACTION_TOGGLE = "tr.radyo.app.TOGGLE";
    private PowerManager.WakeLock wl;
    private String name = "";
    private boolean playing = false;
    private boolean started = false;

    @Override public IBinder onBind(Intent i) { return null; }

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
         .setContentText(playing ? "Çalıyor" : "Duraklatıldı")
         .setSmallIcon(android.R.drawable.ic_media_play)
         .setContentIntent(pi).setOngoing(true).addAction(act);
        return b.build();
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && intent.hasExtra("playing")) {
            name = intent.getStringExtra("name") == null ? "" : intent.getStringExtra("name");
            playing = intent.getBooleanExtra("playing", false);
        }
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(new NotificationChannel("radyo", "Radyo", NotificationManager.IMPORTANCE_LOW));
        }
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
        if (wl != null && wl.isHeld()) wl.release();
        super.onDestroy();
    }
}
