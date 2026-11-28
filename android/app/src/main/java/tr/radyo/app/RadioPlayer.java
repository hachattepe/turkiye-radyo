package tr.radyo.app;

import android.content.Context;
import android.media.audiofx.Equalizer;
import android.os.Handler;
import android.os.Looper;

import androidx.media3.common.AudioAttributes;
import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MimeTypes;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.exoplayer.DefaultLoadControl;
import androidx.media3.exoplayer.ExoPlayer;

/** Radyoyu Android'in kendi oynatıcısıyla (ExoPlayer) çalar: arka planda kararlı, geniş tampon, tüm radyolarda ekolayzır. */
public final class RadioPlayer {
    public interface Listener { void onEvent(String ev, String msg); }

    public static volatile Listener listener;
    public static volatile Listener serviceListener;
    private static volatile boolean hasMedia = false;
    private static final Handler H = new Handler(Looper.getMainLooper());
    private static final int[] FREQS = {60, 230, 910, 3600, 14000};
    private static ExoPlayer player;
    private static Equalizer eq;
    private static boolean eqOn = false;
    private static int[] gains = new int[]{0, 0, 0, 0, 0};

    private RadioPlayer() { }

    public static void emit(String ev, String msg) { fire(ev, msg); }

    public static boolean hasMedia() { return hasMedia; }

    private static void fire(String ev, String msg) {
        String m = msg == null ? "" : msg;
        Listener s = serviceListener;
        if (s != null) s.onEvent(ev, m);
        Listener l = listener;
        if (l != null) l.onEvent(ev, m);
    }

    private static void init(Context c) {
        if (player != null) return;
        DefaultLoadControl lc = new DefaultLoadControl.Builder()
                .setBufferDurationsMs(30000, 60000, 2500, 5000).build();
        player = new ExoPlayer.Builder(c.getApplicationContext())
                .setLoadControl(lc)
                .setAudioAttributes(new AudioAttributes.Builder()
                        .setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(), true)
                .setHandleAudioBecomingNoisy(true)
                .setWakeMode(C.WAKE_MODE_NETWORK)
                .build();
        player.addListener(new Player.Listener() {
            @Override public void onPlaybackStateChanged(int state) {
                if (state == Player.STATE_BUFFERING && player.getPlayWhenReady()) fire("buffering", "");
                else if (state == Player.STATE_ENDED) fire("error", "ended");
            }
            @Override public void onIsPlayingChanged(boolean playing) { if (playing) fire("playing", ""); }
            @Override public void onPlayWhenReadyChanged(boolean playWhenReady, int reason) {
                if (!playWhenReady) fire("paused", "");
            }
            @Override public void onPlayerError(PlaybackException e) { fire("error", e.getErrorCodeName()); }
            @Override public void onAudioSessionIdChanged(int id) { setupEq(id); }
            @Override public void onMediaMetadataChanged(androidx.media3.common.MediaMetadata md) {
                CharSequence t = md.title;
                fire("title", t == null ? "" : t.toString());
            }
        });
        setupEq(player.getAudioSessionId());
    }

    private static void setupEq(int session) {
        try {
            if (eq != null) { eq.release(); eq = null; }
            if (session == 0) return;
            eq = new Equalizer(0, session);
            applyEq();
        } catch (Exception e) { eq = null; }
    }

    private static void applyEq() {
        if (eq == null) return;
        try {
            eq.setEnabled(eqOn);
            if (!eqOn) return;
            short[] range = eq.getBandLevelRange();
            short n = eq.getNumberOfBands();
            for (short i = 0; i < n; i++) {
                double cf = eq.getCenterFreq(i) / 1000.0;
                int best = 0;
                double bd = Double.MAX_VALUE;
                for (int k = 0; k < FREQS.length; k++) {
                    double d = Math.abs(Math.log(cf / FREQS[k]));
                    if (d < bd) { bd = d; best = k; }
                }
                int mb = Math.max(range[0], Math.min(range[1], gains[best] * 100));
                eq.setBandLevel(i, (short) mb);
            }
        } catch (Exception ignored) { }
    }

    public static void play(Context c, String url, boolean hls) {
        hasMedia = true;
        H.post(() -> {
            init(c);
            MediaItem.Builder b = new MediaItem.Builder().setUri(url);
            if (hls) b.setMimeType(MimeTypes.APPLICATION_M3U8);
            player.setMediaItem(b.build());
            player.prepare();
            player.setPlayWhenReady(true);
        });
    }

    public static void pause() { H.post(() -> { if (player != null) player.pause(); }); }

    public static void resume() { H.post(() -> { if (player != null) player.play(); }); }

    public static void stop() {
        hasMedia = false;
        H.post(() -> { if (player != null) { player.stop(); player.clearMediaItems(); } });
    }

    public static void setVolume(float v) { H.post(() -> { if (player != null) player.setVolume(v); }); }

    public static void setEq(boolean on, String csv) {
        try {
            String[] p = csv.split(",");
            for (int i = 0; i < gains.length && i < p.length; i++) gains[i] = Integer.parseInt(p[i].trim());
        } catch (Exception ignored) { }
        eqOn = on;
        H.post(RadioPlayer::applyEq);
    }

    public static void release() {
        H.post(() -> {
            if (eq != null) { try { eq.release(); } catch (Exception ignored) { } eq = null; }
            if (player != null) { player.release(); player = null; }
        });
    }
}
