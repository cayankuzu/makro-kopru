package tr.kopru.makro;

import android.media.*;
import android.media.session.*;
import android.os.*;
import java.util.List;

/** YT Music'te ne çaldığını okur. Ona hiçbir komut göndermez. */
final class Yt {
    static final String PKG = "com.google.android.apps.youtube.music";
    static volatile Track track, next;          // çalan ve sıradaki şarkı
    static volatile boolean playing, loop;      // loop: şarkı kendini tekrarlıyor
    static volatile long since, playedAt, pausedAt; // bu şarkıya geçildiği, çalmanın başladığı ve durduğu an
    static volatile int round;                  // şarkı her baştan başladığında artar
    private static MediaController yt; private static Handler h; private static Runnable changed;
    private static long lastPos, lastAt, vagueAt; private static String vague = "";

    static void start(MediaSessionManager m, Handler handler, Runnable onChange) {
        h = handler; changed = onChange;
        m.addOnActiveSessionsChangedListener(Yt::pick, null, h); pick(m.getActiveSessions(null));
    }
    private static final MediaController.Callback cb = new MediaController.Callback() {
        @Override public void onMetadataChanged(MediaMetadata m) { read(); }
        @Override public void onPlaybackStateChanged(PlaybackState s) { read(); }
        @Override public void onQueueChanged(List<MediaSession.QueueItem> q) { read(); }
        @Override public void onSessionDestroyed() { pick(null); }
    };
    private static void pick(List<MediaController> list) {
        MediaController f = null;
        if (list != null) for (MediaController c : list) if (PKG.equals(c.getPackageName())) { f = c; break; }
        if (f != null && yt != null && f.getSessionToken().equals(yt.getSessionToken())) return;
        if (yt != null) yt.unregisterCallback(cb);
        yt = f; if (yt != null) yt.registerCallback(cb, h);
        read();
    }
    private static void read() {
        MediaController c = yt; PlaybackState s = c == null ? null : c.getPlaybackState();
        boolean p = s != null && (s.getState() == PlaybackState.STATE_PLAYING || s.getState() == PlaybackState.STATE_BUFFERING);
        set(c == null ? null : Track.from(c.getMetadata()), p, s == null ? 0 : position(s), queued(c, s));
    }
    static volatile long jumpAt; private static boolean ended;
    private static final Runnable again = () -> { synchronized (Yt.class) { loop = ended; since = jumpAt; round++; } changed.run(); };
    /** Yeni durumu işler; değişen bir şey varsa motora haber verir. */
    static synchronized void set(Track t, boolean p, long pos, Track n) {
        long now = SystemClock.elapsedRealtime(), up = SystemClock.uptimeMillis(); boolean news = false;
        if (t != null && !t.known()) { // YT sanatçıyı bazen bir an sonra yazıyor
            if (!t.key.equals(vague)) { vague = t.key; vagueAt = up; h.postDelayed(Yt::read, 1500); }
            if (up - vagueAt < 1400) t = null;
        } else vague = "";
        if (t != null && track != null && !t.key.equals(track.key) && up - since < 4000 && t.durationMs == track.durationMs && t.durationMs > 0 && Track.norm(t.title).equals(Track.norm(track.title))) track = t; // aynı şarkının sanatçısı tamamlandı
        if (t != null && (track == null || !t.key.equals(track.key))) { track = t; since = up; round++; loop = false; news = true; pos = 0; h.removeCallbacks(again); }
        else if (t != null && track != null && t.key.equals(track.key)) {
            long expected = lastPos + (playing ? now - lastAt : 0);
            if (up - since < 3000) pos = Math.min(pos, up - since + 1000); // yeni şarkının ilk anlarında YT eskisinin konumunu bildirebiliyor
            else if (pos < 3000 && expected > 8000) { // başa sardı: YT şarkı değiştirirken de önce böyle yapıyor, yeni şarkı gelmezse baştan başlamıştır
                jumpAt = up; ended = track.durationMs > 0 && expected > track.durationMs - 4000; h.removeCallbacks(again); h.postDelayed(again, 900);
            }
            if (t.durationMs > 0 && track.durationMs <= 0) track = t;
        }
        lastPos = pos; lastAt = now;
        if (p != playing) { playing = p; if (p) playedAt = up; else pausedAt = up; news = true; }
        if (n == null ? next != null : next == null || !n.key.equals(next.key)) { next = n; news = true; }
        if (news) changed.run();
    }
    static Kapak art() { MediaController c = yt; return c == null ? null : new Kapak(c.getMetadata()); }
    static final class Kapak {
        final Track of; final android.graphics.Bitmap image;
        Kapak(MediaMetadata m) { of = Track.from(m); android.graphics.Bitmap b = m == null ? null : m.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART); image = b != null || m == null ? b : m.getBitmap(MediaMetadata.METADATA_KEY_ART); }
    }
    private static long position(PlaybackState s) { return Math.max(0, s.getPosition() + (s.getState() == PlaybackState.STATE_PLAYING ? Math.max(0, SystemClock.elapsedRealtime() - s.getLastPositionUpdateTime()) : 0)); }
    /** Şarkının neresinde? Yeni şarkıda YT konumu bir an geç bildirir; eskisinin konumu yenisine sayılmaz. */
    static synchronized long position() {
        long run = SystemClock.uptimeMillis() - since, p = lastPos + (playing ? SystemClock.elapsedRealtime() - lastAt : 0);
        return run < 1500 ? Math.min(p, run + 500) : p;
    }
    /** Şarkının bitmesine kaç ms var; bilinmiyorsa çok büyük. */
    static long left() { Track t = track; return t == null || t.durationMs <= 0 ? Long.MAX_VALUE / 4 : t.durationMs - position(); }

    private static Track queued(MediaController c, PlaybackState s) {
        List<MediaSession.QueueItem> q = c == null || s == null ? null : c.getQueue(); if (q == null) return null;
        for (int i = 0; i + 1 < q.size(); i++) if (q.get(i).getQueueId() == s.getActiveQueueItemId()) {
            MediaDescription d = q.get(i + 1).getDescription(); if (d.getTitle() == null) return null;
            Track t = new Track(d.getTitle().toString().trim(), d.getSubtitle() == null ? "" : d.getSubtitle().toString().trim(), 0); return t.known() ? t : null;
        }
        return null;
    }
}
