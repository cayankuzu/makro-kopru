package tr.kopru.makro;

import android.app.AppOpsManager;
import android.app.UiAutomation;
import android.accessibilityservice.AccessibilityServiceInfo;
import android.content.*;
import android.graphics.*;
import android.hardware.display.*;
import android.media.*;
import android.media.session.*;
import android.os.*;
import android.util.SparseArray;
import android.view.Display;
import android.view.accessibility.*;
import java.io.*;
import java.lang.reflect.*;
import java.nio.file.Files;
import java.text.SimpleDateFormat;
import java.util.*;
import java.util.concurrent.*;

/**
 * Arka plan motoru. adb kabuğu yetkisiyle çalışır (Baslat.bat başlatır).
 * makromusic'i görünmez bir ekranda tutar; YT Music'te şarkı değişince makro'da aynısını açar.
 * YT Music'e hiç dokunmaz, yalnızca ne çaldığını okur.
 */
public final class Motor {
    static final String YT = "com.google.android.apps.youtube.music", MAKRO = "com.makro_music.app";
    static final File DIR = new File("/sdcard/Android/data/tr.kopru.makro/files");
    static final int W = 720, H = 1600, DPI = 280;

    private static Context ctx;
    private static Handler main;
    private static final ScheduledExecutorService ui = Executors.newSingleThreadScheduledExecutor();
    private static AudioManager audio;
    private static UiAutomation auto;
    private static int display, makroUid;
    private static volatile Track want;
    private static String doneKey = "";
    private static MediaController yt;
    private static boolean quiet, started;
    private static volatile boolean on = true, onMain, ytPlaying, failed, stopped;
    private static final java.util.concurrent.atomic.AtomicInteger urgent = new java.util.concurrent.atomic.AtomicInteger();
    private static void hurry(Runnable r) { urgent.incrementAndGet(); ui.execute(() -> { urgent.decrementAndGet(); r.run(); }); }
    private static volatile Track current;
    private static Object sound; // Samsung SoundAssistant arayüzü
    private static volatile long selfLaunch, wantAt; private static volatile long silentSince; private static volatile int retries;
    private static volatile String match = "";
    private static int volume = 0;
    private static long settingsStamp = -1, lastPos, lastPosAt;
    private static final ArrayDeque<String> lines = new ArrayDeque<>();
    private static String status = "Başlıyor";

    public static void main(String[] a) {
        try { start(); Looper.loop(); }
        catch (Throwable t) { t.printStackTrace(); log("Motor durdu: " + t); System.exit(1); }
    }

    // ---------- kurulum ----------
    private static void start() throws Exception {
        Looper.prepareMainLooper(); main = new Handler(Looper.getMainLooper());
        ctx = shellContext();
        audio = service(AudioManager.class); 
        sound = Class.forName("com.samsung.android.media.SemSoundAssistantManager").getConstructor(Context.class).newInstance(ctx);
        makroUid = Integer.parseInt(sh("cmd package list packages -U " + MAKRO).replaceAll("(?s).*uid:(\\d+).*", "$1"));
        display = createDisplay();
        HandlerThread t = new HandlerThread("ui"); t.start();
        Class<?> conn = Class.forName("android.app.UiAutomationConnection");
        Constructor<UiAutomation> k = UiAutomation.class.getDeclaredConstructor(Looper.class, Class.forName("android.app.IUiAutomationConnection"));
        k.setAccessible(true);
        for (int n = 1; ; n++) try { // önceki motor tam kapanmamış olabilir
            auto = k.newInstance(t.getLooper(), conn.getDeclaredConstructor().newInstance());
            UiAutomation.class.getMethod("connect", int.class).invoke(auto, UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES); break;
        } catch (InvocationTargetException e) { if (n == 10) throw e; SystemClock.sleep(700); }
        AccessibilityServiceInfo i = auto.getServiceInfo(); i.flags |= AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS; auto.setServiceInfo(i);

        MediaSessionManager msm = service(MediaSessionManager.class);
        msm.addOnActiveSessionsChangedListener(Motor::pick, null, main);
        Runtime.getRuntime().addShutdownHook(new Thread(Motor::restore)); restore();
        launch(display); // makro'yu baştan gizli ekrana al
        readSettings(); log("Motor hazır"); pick(msm.getActiveSessions(null));
        Ota.start(ctx); main.postDelayed(Motor::poll, 500);
        ui.scheduleWithFixedDelay(Motor::watch, 3, 2, TimeUnit.SECONDS);
        atm = Class.forName("android.app.ActivityTaskManager").getMethod("getService").invoke(null);
        for (Method m : atm.getClass().getMethods()) if (m.getName().equals("registerTaskStackListener")) m.invoke(atm, taps);
    }

    /** makro simgesine ya da bildirimine basıldığında gizli ekranda kalmasın, kullanıcının önüne gelsin. */
    private static final android.app.TaskStackListener taps = new android.app.TaskStackListener() {
        @Override public void onActivityRestartAttempt(android.app.ActivityManager.RunningTaskInfo t, boolean home, boolean cleared, boolean visible) {
            if (t.baseActivity == null || !MAKRO.equals(t.baseActivity.getPackageName()) || SystemClock.uptimeMillis() - selfLaunch < 2500) return;
            hurry(Motor::show); // süren işi bırak
        }
        @Override public void onTaskMovedToFront(android.app.ActivityManager.RunningTaskInfo t) { evict(t); }
        @Override public void onTaskDisplayChanged(int task, int d) { if (d == 0 && SystemClock.uptimeMillis() - selfLaunch > 2500) hurry(() -> { SystemClock.sleep(200); if (root(0) != null) show(); }); }
    };
    /** makro'yu kullanıcıya ana sayfada, şarkı paneliyle göster (motorun açık bıraktığı arama sayfasını kapatır). */
    private static void show() {
        try {
            if (root(0) == null) { if (root(display) == null) return; home(display); launch(0); }
            for (int i = 0; i < 20 && root(0) == null; i++) SystemClock.sleep(80);
            if (searching) { home(0); searching = false; readyKey = ""; }
        } catch (Exception e) { log("makro öne getirilemedi: " + cause(e)); }
    }
    /** Gizli ekrana makro dışında bir uygulama düşerse (ör. gelen arama) hemen ana ekrana taşı. */
    private static void evict(android.app.ActivityManager.RunningTaskInfo t) {
        try {
            ComponentName c = t.baseActivity != null ? t.baseActivity : t.topActivity;
            if (c == null || MAKRO.equals(c.getPackageName()) || Class.forName("android.app.TaskInfo").getField("displayId").getInt(t) != display) return;
            for (Method m : atm.getClass().getMethods()) if (m.getName().equals("moveRootTaskToDisplay")) { m.invoke(atm, t.taskId, 0); trace("   ana ekrana taşındı: " + c.getPackageName()); return; }
        } catch (Throwable e) { trace("   taşınamadı: " + cause(e)); }
    }
    private static Object atm;
    private static boolean searching; // açık arama sayfası motorun mu
    private static void launch(int d) throws Exception { selfLaunch = SystemClock.uptimeMillis(); sh("am start --display " + d + " -n " + MAKRO + "/.MainActivity"); }

    @SuppressWarnings("unchecked") private static <T> T service(Class<T> c) throws Exception {
        Constructor<T> k = c.getDeclaredConstructor(Context.class); k.setAccessible(true); return k.newInstance(ctx);
    }

    private static Context shellContext() throws Exception {
        Class<?> at = Class.forName("android.app.ActivityThread");
        Constructor<?> k = at.getDeclaredConstructor(); k.setAccessible(true); Object t = k.newInstance();
        set(at, t, "sCurrentActivityThread", t); set(at, t, "mSystemThread", true);
        Constructor<?> q = Class.forName("android.app.ConfigurationController").getDeclaredConstructor(Class.forName("android.app.ActivityThreadInternal"));
        q.setAccessible(true); set(at, t, "mConfigurationController", q.newInstance(t));
        try { at.getMethod("initializeMainlineModules").invoke(null); } catch (Throwable ignored) { }
        Context base = (Context) at.getDeclaredMethod("getSystemContext").invoke(t);
        return new ContextWrapper(base) {
            @Override public String getPackageName() { return "com.android.shell"; }
            @Override public String getOpPackageName() { return "com.android.shell"; }
            @Override public AttributionSource getAttributionSource() { return new AttributionSource.Builder(2000).setPackageName("com.android.shell").build(); }
            @Override public int getDeviceId() { return 0; }
            @Override public Context getApplicationContext() { return this; }
        };
    }
    private static void set(Class<?> c, Object o, String f, Object v) throws Exception { Field x = c.getDeclaredField(f); x.setAccessible(true); x.set(o, v); }

    private static int createDisplay() throws Exception {
        ImageReader r = ImageReader.newInstance(W, H, PixelFormat.RGBA_8888, 3);
        HandlerThread ht = new HandlerThread("kare"); ht.start();
        File ask = new File(DIR, "goruntu.iste");
        r.setOnImageAvailableListener(x -> { try (Image i = x.acquireLatestImage()) { if (i != null && ask.exists()) { ask.delete(); savePng(i); } } catch (Exception ignored) { } }, new Handler(ht.getLooper()));
        // herkese açık, sunum, yalnız kendi içeriği, dokunma, güvenilir, ayrı grup, hep kilitsiz, dokunma sesi yok, kendi odağı
        int flags = 1 | 2 | 8 | 1 << 6 | 1 << 10 | 1 << 11 | 1 << 12 | 1 << 13 | 1 << 14;
        VirtualDisplay d = service(DisplayManager.class).createVirtualDisplay(
                new VirtualDisplayConfig.Builder("makro-kopru", W, H, DPI).setFlags(flags).setSurface(r.getSurface()).setRequestedRefreshRate(30f).build());
        int id = d.getDisplay().getDisplayId(); keep = new Object[]{r, d};
        Object b = Class.forName("android.os.ServiceManager").getMethod("getService", String.class).invoke(null, "window");
        Object wm = Class.forName("android.view.IWindowManager$Stub").getMethod("asInterface", IBinder.class).invoke(null, b);
        wm.getClass().getMethod("setDisplayImePolicy", int.class, int.class).invoke(wm, id, 2); // klavye senin ekranında açılmasın
        return id;
    }
    /** Telefonun ekranı kapanınca Samsung gizli ekranı da uyutuyor, makro duruyor. YT çaldığı sürece yalnız gizli ekranı açık tut. */
    private static boolean lit;
    private static void stayAwake(boolean playing) throws Exception {
        boolean screen = ((PowerManager) ctx.getSystemService(Context.POWER_SERVICE)).isInteractive(), need = playing && !screen;
        if (need ? ((VirtualDisplay) keep[1]).getDisplay().getState() == Display.STATE_ON : !lit) return;
        Class<?> g = Class.forName("android.hardware.display.DisplayManagerGlobal");
        g.getMethod("requestDisplayPower", int.class, int.class).invoke(g.getMethod("getInstance").invoke(null), display, need ? Display.STATE_ON : Display.STATE_UNKNOWN); lit = need;
    }
    private static Object[] keep;
    private static void savePng(Image i) throws IOException {
        Image.Plane p = i.getPlanes()[0]; Bitmap b = Bitmap.createBitmap(p.getRowStride() / p.getPixelStride(), H, Bitmap.Config.ARGB_8888);
        b.copyPixelsFromBuffer(p.getBuffer());
        try (FileOutputStream o = new FileOutputStream(new File(DIR, "goruntu.png"))) { b.compress(Bitmap.CompressFormat.PNG, 80, o); }
    }

    // ---------- YT Music'i izle ----------
    private static final MediaController.Callback cb = new MediaController.Callback() {
        @Override public void onMetadataChanged(MediaMetadata m) { changed(); }
        @Override public void onPlaybackStateChanged(PlaybackState s) { changed(); }
        @Override public void onQueueChanged(List<MediaSession.QueueItem> q) { prepareSoon(1500); }
        @Override public void onSessionDestroyed() { pick(null); }
    };

    private static void pick(List<MediaController> list) {
        MediaController f = null;
        if (list != null) for (MediaController c : list) if (YT.equals(c.getPackageName())) { f = c; break; }
        if (f != null && yt != null && f.getSessionToken().equals(yt.getSessionToken())) return;
        if (yt != null) yt.unregisterCallback(cb);
        yt = f; if (yt != null) yt.registerCallback(cb, main);
        changed();
    }

    private static void changed() {
        PlaybackState s = yt == null ? null : yt.getPlaybackState();
        boolean playing = on && s != null && (s.getState() == PlaybackState.STATE_PLAYING || s.getState() == PlaybackState.STATE_BUFFERING);
        if (playing != ytPlaying) { main.removeCallbacks(release); main.postDelayed(release, 3000); }
        boolean was = ytPlaying; ytPlaying = playing; main.removeCallbacks(pause);
        if (!playing) { if (started) { if (was) trace("YT: durdu"); main.postDelayed(pause, 600); } return; } // şarkı geçişindeki anlık duraklama sayılmaz
        started = true; hush();
        Track t = Track.from(yt.getMetadata());
        if (t == null) return;
        long now = SystemClock.elapsedRealtime(), pos = position(s), expected = lastPos + now - lastPosAt;
        boolean same = t.key.equals(doneKey), restarted = same && pos < 3000 && expected > 8000; // baştan başlatma / tekrar modu
        if (s.getState() == PlaybackState.STATE_PLAYING) { lastPos = pos; lastPosAt = now; }
        if (want != null && t.key.equals(want.key) || same && !restarted && !stopped) return;
        want = t; wantAt = SystemClock.uptimeMillis(); trace("YT: " + t + (restarted ? " (baştan)" : "")); main.removeCallbacks(go);
        main.postDelayed(go, t.artist.isEmpty() ? 1200 : 80); // YT bazen sanatçıyı bir an sonra yazıyor
    }
    private static long position(PlaybackState s) { return s.getPosition() + (s.getState() == PlaybackState.STATE_PLAYING ? Math.max(0, SystemClock.elapsedRealtime() - s.getLastPositionUpdateTime()) : 0); }
    private static final Runnable go = () -> { Track t = want; if (t != null) ui.execute(() -> open(t)); };
    private static final Runnable pause = () -> { want = null; hurry(Motor::stopMakro); };
    private static final Runnable release = Motor::hush;

    /**
     * makro sessizken de gerçekten oynar (yoksa eşleşme durur), ama YT'yi durduramaz.
     * Kullanıcı YT'yi durdurup makro'yu kendi açtıysa makro tamamen normale döner.
     */
    private static void hush() {
        boolean q = on && started && !(onMain && !ytPlaying);
        if (quiet == q) return; quiet = q; applySound();
    }
    private static void applySound() {
        boolean q = quiet, hide = q && !onMain; int v = volume;
        ui.execute(() -> { try { sound(q, v, hide); } catch (Throwable t) { log("Ses ayarlanamadı: " + cause(t)); } });
    }
    private static void sound(boolean q, int v, boolean hide) throws Exception {
        Class<?> c = sound.getClass(); String m = q ? "allow" : "default";
        c.getMethod("ignoreAudioFocusForApp", int.class, boolean.class).invoke(sound, makroUid, q);
        c.getMethod("setApplicationMute", int.class, boolean.class).invoke(sound, makroUid, q && v == 0);
        if (!(q && v == 0)) c.getMethod("setApplicationVolume", int.class, int.class).invoke(sound, makroUid, q ? v : 100);
        sh("for o in 'TAKE_AUDIO_FOCUS " + m + "' 'PLAY_AUDIO " + m + "' 'SYSTEM_ALERT_WINDOW " + (hide ? "ignore" : "allow") + "'; do cmd appops set " + MAKRO + " $o; done");
    }
    /** Motor kapanırken makro'yu olduğu gibi geri ver. */
    private static void restore() { try { sound(false, 100, false); } catch (Throwable ignored) { } }

    private static boolean makroPlaying() throws Exception {
        for (AudioPlaybackConfiguration c : audio.getActivePlaybackConfigurations())
            if ((int) AudioPlaybackConfiguration.class.getMethod("getClientUid").invoke(c) == makroUid && (int) AudioPlaybackConfiguration.class.getMethod("getPlayerState").invoke(c) == 2 && (int) AudioPlaybackConfiguration.class.getMethod("getPlayerType").invoke(c) != 1) return true; // 1 = AudioTrack: önizleme; // isActive sessizde yanlış söylüyor
        return false;
    }

    /** 2 sn'de bir: makro kimin ekranında, gerçekten çalıyor mu, eşleşme ne durumda? */
    private static void watch() {
        try {
            boolean m = root(0) != null;
            if (m != onMain) { onMain = m; if (m && searching) show(); if (quiet) applySound(); main.post(Motor::hush); }
            Track t = current;
            if (!on || want != null || t == null) return;
            if (stopped) { status = failed ? status : "YT Music duraklatıldı, makro da durdu"; return; }
            boolean p = makroPlaying(); long now = SystemClock.uptimeMillis();
            if (p) silentSince = 0; else if (silentSince == 0) silentSince = now;
            if (!failed && !unplayable) readMatch(m ? 0 : display);
            if (!p && retries >= 2 && ytPlaying) unplayable = true; if (p) unplayable = false;
            if (!failed) status = p ? "makro'da çalıyor: " + t : unplayable ? "makro bu şarkıyı çalamıyor: " + t : "makro'da duraklatıldı: " + t;
            PlaybackState s = yt == null ? null : yt.getPlaybackState();
            if (!p && !m && ytPlaying && !failed && !unplayable && s != null && now - silentSince > 5000 && retries < 2 && t.durationMs - position(s) > 30_000) {
                retries++; silentSince = 0; log("↻ makro durmuş, yeniden açılıyor"); main.post(() -> { if (want == null) { want = t; main.post(go); } });
            }
        } catch (Throwable t) { log("İzleme: " + cause(t)); }
    }

    /** makro ana sayfasında ne yazıyorsa o: arıyor, şu an dinleyen yok, önceden dinleyenler. */
    private static void readMatch(int d) {
        List<AccessibilityNodeInfo> all = nodes(d); if (all == null || field(all) != null) return;
        List<String> past = new ArrayList<>(); String m = "", count = "";
        for (AccessibilityNodeInfo n : all) {
            String raw = text(n).replace("\u200b", ""), l = Track.norm(raw);
            java.util.regex.Matcher x = java.util.regex.Pattern.compile("(\\d+) dinleyici").matcher(l); if (x.find()) count = x.group(1) + " dinleyici";
            if (l.contains("yakin zamanda dinledi")) { String who = raw.split("\n")[0].trim(); if (!who.isEmpty() && past.size() < 3 && !past.contains(who)) past.add(who); }
            else if (l.contains("eslesme ariyoruz")) m = "Eşleşme aranıyor…";
            else if (m.isEmpty() && l.contains("su an kimse dinlemiyor")) m = "Şu an dinleyen başka kimse yok";
            else if (m.isEmpty() && l.contains("onceden dinleyenleri")) m = "Önceden dinleyenler bulundu";
        }
        AccessibilityNodeInfo bar = panel(all); String[] own = bar == null ? new String[0] : text(bar).replace("\u200b", "").split("\n");
        if (m.isEmpty() && own.length > 1 && !own[1].contains("dinleyici")) m = own[1].trim(); // makro'nun kendi durum yazısı
        if (!past.isEmpty()) m = "Önceden dinleyenler: " + String.join(", ", past);
        if (!count.isEmpty()) m = m.isEmpty() ? count : count + " · " + m;
        if (!m.isEmpty()) match = m;
    }

    // ---------- makro'yu gizli ekranda kullan ----------
    private static String readyKey = "";                    // arama sayfasında sonucu hazır bekleyen şarkı
    private static final Map<String, Long> missing = new HashMap<>(); // makro'da olmayanlar
    private static boolean missing(Track t) { Long at = missing.get(t.key); return at != null && SystemClock.uptimeMillis() - at < 600_000; }
    private static ScheduledFuture<?> later;

    private static void open(Track t) {
        if (t != want) return;
        try {
            if (root(0) != null) { status = "makro'yu kullanıyorsun, çıkınca eşitlenecek"; ui.schedule(() -> open(t), 1000, TimeUnit.MILLISECONDS); return; }
            if (later != null) later.cancel(false);
            match = ""; if (current == null || !t.key.equals(current.key)) retries = 0; current = t;
            status = "Açılıyor: " + t; long a = SystemClock.uptimeMillis() - wantAt;
            boolean ready = readyKey.equals(t.key);
            AccessibilityNodeInfo hit = missing(t) ? null : find(t, t);
            if (t != want) return;
            trace("   sıra " + a + " ms, bulma " + (SystemClock.uptimeMillis() - wantAt - a) + " ms");
            if (hit == null && urgent.get() > 0) { ui.execute(() -> open(t)); return; }
            failed = hit == null; silentSince = 0;
            if (hit != null) {
                stopped = false; unplayable = false; status = "makro'da başlıyor: " + t; play(hit, t); songAt = SystemClock.uptimeMillis();
                later = ui.schedule(Motor::settle, 2500, TimeUnit.MILLISECONDS);
            } else {
                if (sure) missing.put(t.key, SystemClock.uptimeMillis()); status = (sure ? "makro'da yok: " : "Yanıt gelmedi, yeniden aranacak: ") + t;
                if (!sure && retries < 2) { retries++; main.postDelayed(() -> { if (want == null && current == t && ytPlaying && failed) { want = t; wantAt = SystemClock.uptimeMillis(); main.post(go); } }, 3000); }
                if (makroPlaying()) pressPause(); // eski şarkı çalıyor görünmesin
                prepareSoon(500);
            }
            log((hit != null ? "✓ " : "✗ ") + t + String.format(Locale.ROOT, "  (%.1f sn%s)", (SystemClock.uptimeMillis() - wantAt) / 1000f, ready ? ", hazırdı" : ""));
        } catch (Throwable e) { log("Hata: " + cause(e)); }
        main.post(() -> { if (want == t) { doneKey = t.key; want = null; } });
    }

    /**
     * makro ilk şarkıda yüzen ekran izni arıyor, izin yoksa çalmıyor. İzni açıp basar,
     * plak oluştuğu anda yeniden gizler: kullanıcı görmez, şarkı çalmayı sürdürür.
     */
    private static void play(AccessibilityNodeInfo hit, Track t) throws Exception {
        onMain = root(0) != null; // elle açılıp yeni arka plana alınmış olabilir
        if (!quiet || onMain) { click(hit); return; }
        if (makroPlaying()) {
            click(hit); AccessibilityNodeInfo ask = null;
            for (int i = 0; i < 10 && ask == null && t == want && urgent.get() == 0; i++) { SystemClock.sleep(90); List<AccessibilityNodeInfo> all = nodes(display); ask = all == null ? null : label(all, "geri don"); }
            if (ask == null) return;
            click(ask); SystemClock.sleep(250); hit = find(t, t); if (hit == null) return; // izin sormuş: aşağıdaki yolla yeniden bas
        }
        long t0 = SystemClock.uptimeMillis();
        for (int round = 1; ; round++) {
            long t1 = SystemClock.uptimeMillis();
            try {
                overlay(true); click(hit);
                while (SystemClock.uptimeMillis() - t1 < 2500 && !record() && !makroPlaying() && t == want) SystemClock.sleep(15);
            } finally { overlay(false); }
            long shown = SystemClock.uptimeMillis() - t0;
            while (SystemClock.uptimeMillis() - t1 < 4000 && !makroPlaying() && t == want && urgent.get() == 0) SystemClock.sleep(40);
            boolean ok = makroPlaying(); trace("   plak " + shown + " ms, ses " + (ok ? SystemClock.uptimeMillis() - t0 + " ms" : "yok"));
            if (ok || round == 3 || t != want || urgent.get() > 0) return;
            List<AccessibilityNodeInfo> all = nodes(display); StringBuilder b = new StringBuilder("   ekran:"); // basış tutmadı: engeli kapat, yeniden bas
            if (all != null) { for (AccessibilityNodeInfo n : all) if (!text(n).trim().isEmpty() && b.length() < 300) b.append(" [").append(Track.norm(text(n))).append(']'); AccessibilityNodeInfo c = shut(all); if (c != null) { click(c); SystemClock.sleep(250); } }
            if (b.indexOf("icerik calinamiyor") > 0) { unplayable = true; return; }
            trace(b.toString()); hit = find(t, t); if (hit == null) return;
        }
    }
    private static volatile boolean unplayable; // makro "bu içerik çalınamıyor" dedi
    private static void overlay(boolean allow) throws Exception {
        AppOpsManager.class.getMethod("setMode", String.class, int.class, String.class, int.class).invoke(ctx.getSystemService(Context.APP_OPS_SERVICE), "android:system_alert_window", makroUid, MAKRO, allow ? 0 : 1);
    }
    /** makro'nun yüzen plağı şu an ekranda mı? */
    private static boolean record() {
        SparseArray<List<AccessibilityWindowInfo>> all = auto.getWindowsOnAllDisplays();
        for (int i = 0; i < all.size(); i++) for (AccessibilityWindowInfo w : all.valueAt(i)) {
            Rect r = new Rect(); w.getBoundsInScreen(r); if (r.width() >= 700 && r.height() >= 600) continue;
            AccessibilityNodeInfo n = w.getRoot(); if (n != null && n.getPackageName() != null && MAKRO.contentEquals(n.getPackageName())) return true;
        }
        return false;
    }

    /** Şarkı oturunca ana sayfaya dön (eşleşme ekranı orada), biraz sonra sıradaki şarkıyı hazırla. */
    private static void settle() {
        try { if (want != null || stopped) return; home(display); if (root(0) == null) prepareSoon(5000); else later = ui.schedule(Motor::settle, 5, TimeUnit.SECONDS); } catch (Throwable t) { log("Ana sayfa: " + cause(t)); }
    }
    private static void prepareSoon(long ms) { if (!on) return; if (later != null) later.cancel(false); later = ui.schedule(Motor::prepare, ms, TimeUnit.MILLISECONDS); }

    /** Sıradaki (YT duruyorsa şimdiki) şarkıyı aratıp sonucu ekranda beklet: geçiş tek dokunuş olsun. */
    private static void prepare() {
        try {
            if (want != null || root(0) != null) return;
            Track n = stopped ? current : next();
            if (n == null || missing(n) || readyKey.equals(n.key) && ready(n) != null) return;
            AccessibilityNodeInfo hit = find(n, null);
            if (want == null && urgent.get() == 0 && hit == null && sure) missing.put(n.key, SystemClock.uptimeMillis());
            if (hit != null) trace("   hazır: " + n);
            if (!stopped && want == null && urgent.get() == 0) later = ui.schedule(Motor::settle, 90, TimeUnit.SECONDS);
        } catch (Throwable t) { log("Hazırlık: " + cause(t)); }
    }
    private static Track next() {
        PlaybackState s = yt == null ? null : yt.getPlaybackState(); List<MediaSession.QueueItem> q = yt == null ? null : yt.getQueue();
        if (s == null || q == null) return null;
        for (int i = 0; i + 1 < q.size(); i++) if (q.get(i).getQueueId() == s.getActiveQueueItemId()) {
            MediaDescription d = q.get(i + 1).getDescription(); if (d.getTitle() == null) return null;
            return new Track(d.getTitle().toString().trim(), d.getSubtitle() == null ? "" : d.getSubtitle().toString().trim(), 0);
        }
        return null;
    }

    private static void stopMakro() {
        try {
            if (stopped || ytPlaying || current == null) return;
            if (later != null) later.cancel(false);
            if (pressPause()) { stopped = true; frozen = SystemClock.uptimeMillis() - songAt; status = "YT Music duraklatıldı, makro da durdu"; log("■ durduruldu"); prepareSoon(300); }
        } catch (Throwable t) { log("Durdurma: " + cause(t)); }
    }

    /** Ana sayfadaki şarkı panelinin durdur düğmesi (büyüteçle aynı satırda, sağdaki iki düğmenin ilki). */
    private static boolean pressPause() throws Exception {
        boolean ok = tapPause(); if (!ok) { List<AccessibilityNodeInfo> all = nodes(display); StringBuilder b = new StringBuilder("   durdur düğmesi yok:"); if (all != null) for (AccessibilityNodeInfo n : all) if (n.isClickable()) b.append(' ').append(Track.norm(text(n))).append(box(n).toShortString()); trace(b.toString()); }
        return ok;
    }
    private static boolean tapPause() throws Exception {
        int d = root(0) != null ? 0 : display; readyKey = "";
        for (long end = SystemClock.uptimeMillis() + 2500; SystemClock.uptimeMillis() < end; SystemClock.sleep(60)) {
            List<AccessibilityNodeInfo> all = nodes(d); if (all == null) return false;
            if (d == display && leave(all)) continue;
            AccessibilityNodeInfo i = panel(all), best = null;
            if (i == null) { if (icon(all) != null) return true; if (d == 0) return false; continue; } // panel yok: çalan şarkı yok
            for (AccessibilityNodeInfo n : all) { Rect r = box(n); if (n.isClickable() && text(n).trim().isEmpty() && Math.abs(r.centerY() - box(i).centerY()) < 12 && r.left > W * 0.6f && r.left > box(i).left && (best == null || r.left < box(best).left)) best = n; }
            if (best != null) return click(best);
        }
        return false;
    }

    /** "Şarkı・Sanatçı" yazan oynatıcı paneli. */
    private static AccessibilityNodeInfo panel(List<AccessibilityNodeInfo> all) { for (AccessibilityNodeInfo n : all) if (text(n).indexOf('\u30fb') > 0 && box(n).top > H * 0.5f) return n; return null; }
    private static List<AccessibilityNodeInfo> nodes(int d) { AccessibilityNodeInfo r = root(d); if (r == null) return null; List<AccessibilityNodeInfo> all = new ArrayList<>(); collect(r, all); return all; }
    /** Açık pencere, arama ve alt sayfaları kapat: makro ana sayfada şarkı paneliyle kalsın. */
    private static void home(int d) throws Exception { for (int i = 0; i < 6; i++) { List<AccessibilityNodeInfo> all = nodes(d); if (all == null || !leave(all)) return; } }
    /** makro'nun açtığı pencerenin kapatma düğmesi. */
    private static AccessibilityNodeInfo shut(List<AccessibilityNodeInfo> all) {
        for (String l : new String[]{"geri don", "kapat", "dismiss"}) { AccessibilityNodeInfo g = label(all, l); if (g != null) return g; }
        return null;
    }
    /** Bir adım geri: pencere, arama sayfası ya da alt sayfa kapatıldıysa true. */
    private static boolean leave(List<AccessibilityNodeInfo> all) throws Exception {
        AccessibilityNodeInfo c = field(all) != null ? label(all, "iptal") : shut(all); if (c == null) c = back(all);
        if (c == null) return false; click(c); SystemClock.sleep(180); return true;
    }
    /** Sol üstteki geri oku (ana sayfada aynı yerde profil resmi var, o ImageView). */
    private static AccessibilityNodeInfo back(List<AccessibilityNodeInfo> all) {
        if (field(all) != null) return null;
        for (AccessibilityNodeInfo n : all) { Rect r = box(n); if (n.isClickable() && text(n).trim().isEmpty() && r.right <= 125 && r.bottom <= 115 && r.width() >= 40 && r.height() >= 40 && !String.valueOf(n.getClassName()).endsWith("ImageView")) return n; }
        return null;
    }

    /** Hazırlanan sonuç hâlâ ekranda mı? */
    private static AccessibilityNodeInfo ready(Track t) { List<AccessibilityNodeInfo> all = nodes(display); return all == null ? null : field(all) != null ? best(all, t) : null; }

    private static String tabNow = "";
    private static long strange; // tanınmayan ekran ne zamandır açık

    private static boolean sure; // son arama gerçekten sonuç alıp şarkıyı bulamadı mı (yavaş internet değil)
    private static AccessibilityNodeInfo find(Track t, Track asked) throws Exception {
        AccessibilityNodeInfo n = null;
        if (readyKey.equals(t.key) && (n = ready(t)) != null) return n;
        boolean every = true;
        // Şarkılar sekmesi yalnız çalınabilenleri gösterir; yalnız albüm sayfasında görünen şarkıları makro çalamıyor, oraya bakma.
        for (String q : t.queries()) { if (want != asked || urgent.get() > 0) break; n = search(asked, t, q); if (n != null) break; every &= sure; }
        sure = every;
        readyKey = n != null ? t.key : ""; return n;
    }

    /** Arama sayfasını açar, yazar, eşleşen şarkı kartını döndürür. asked değişirse (yeni şarkı geldiyse) hemen bırakır. */
    private static AccessibilityNodeInfo search(Track asked, Track t, String q) throws Exception {
        String before = null, seen = ""; long seenAt = 0, shownAt = 0, t0 = SystemClock.uptimeMillis(), end = t0 + 12_000, launched = 0, typed = 0, tapped = 0;
        int backs = 0, writes = 0, fresh = 0, cleared = 0; boolean songs = false, had = false, blank = false; sure = false;
        while (SystemClock.uptimeMillis() < end) {
            if (asked != want || urgent.get() > 0) return null;
            long now = SystemClock.uptimeMillis();
            List<AccessibilityNodeInfo> all = nodes(display);
            if (all == null) { if (now - launched > 4000) { launch(display); launched = now; } SystemClock.sleep(100); continue; }
            AccessibilityNodeInfo field = field(all);
            if (field == null) {
                shownAt = 0;
                AccessibilityNodeInfo i = icon(all), k = shut(all), tab = label(all, "kesfet"); if (k == null) k = back(all);
                if (k != null) { click(k); SystemClock.sleep(180); }
                else if (i != null) { if (now - tapped > 900) { click(i); tapped = now; } SystemClock.sleep(50); }
                else if (tab != null) { if (now - tapped > 700) { click(tab); tapped = now; } SystemClock.sleep(80); }
                else if (strange == 0) strange = now;
                else if (now - strange > (now - selfLaunch < 9000 ? 7000 : 1500)) { // açılış ekranında geri basma, makro kapanır
                    StringBuilder b = new StringBuilder("   tanınmayan ekran (" + all.size() + "):"); for (AccessibilityNodeInfo n : all) if ((n.isClickable() || !text(n).trim().isEmpty()) && b.length() < 500) b.append(" [").append(Track.norm(text(n))).append(' ').append(box(n).toShortString()).append(']'); trace(b.toString());
                    if (backs++ > 3) return null; sh("input -d " + display + " keyevent 4"); strange = 0; SystemClock.sleep(200);
                } else SystemClock.sleep(80);
                if (k != null || i != null || tab != null) strange = 0;
                continue;
            }
            strange = 0; if (shownAt == 0) shownAt = now;
            if (typed == 0) { before = cards(all); typed = now; had = Track.norm(text(field)).equals(Track.norm(q)); }
            if (!Track.norm(text(field)).equals(Track.norm(q))) { // makro odaksız kutuya yazıyı yok sayıyor: yazıldığını doğrula
                AccessibilityNodeInfo x = null; Rect f = box(field); // makro dolu kutuya yazılanı geri alıyor; yeni açılan boş sayfa hemen arıyor
                for (AccessibilityNodeInfo n : all) { Rect b = box(n); if (n.isClickable() && !n.isEditable() && text(n).trim().isEmpty() && b.width() < 80 && b.left > f.centerX() && f.contains(b.centerX(), b.centerY())) x = n; }
                if (x != null && cleared < 3) { cleared++; leave(all); typed = 0; continue; }
                if (now - shownAt < 150) { SystemClock.sleep(40); continue; } // sayfa otursun
                if (!field.isFocused()) { field.performAction(AccessibilityNodeInfo.ACTION_CLICK); SystemClock.sleep(80); }
                Bundle b = new Bundle(); b.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, q);
                field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, b); writes++; searching = true; typed = SystemClock.uptimeMillis();
                if (writes % 4 == 0) leave(all); // takıldıysa aramayı kapatıp aç
                for (int i = 0; i < 12 && !Track.norm(text(field)).equals(Track.norm(q)); i++) { SystemClock.sleep(40); field.refresh(); } // üst üste yazınca makro aramıyor: yansımasını bekle
                continue;
            }
            if (!songs) {
                String tab = "sarkilar"; AccessibilityNodeInfo x = label(all, tab);
                if (x != null) { if (!had || !tab.equals(tabNow)) { before = cards(all); click(x); had = false; typed = now; } tabNow = tab; songs = true; }
                if (x == null && now - typed > 600 && fresh < 4) { fresh++; leave(all); typed = 0; continue; } // yazı göründü ama arama başlamadı: sayfayı yenile
                if (!had) { SystemClock.sleep(40); continue; }
            }
            String c = cards(all); if (!c.equals(seen)) { seen = c; seenAt = now; } if (c.isEmpty() && !blank) { blank = true; } // yükleniyor halkası göründü: sonraki sonuç bu aramanın
            boolean settled = !c.isEmpty() && (blank && now - seenAt > 600 || (had || !c.equals(before)) && now - seenAt > 1300) || c.isEmpty() && now - Math.max(seenAt, typed) > 3000; // sonuçlar geldi ve değişmiyor
            AccessibilityNodeInfo best = best(all, t);
            if (best != null) { return best; }
            if (settled) { sure = true; trace("   \"" + q + "\" sonuçları: " + c.replace("\u200b", "").replace("\n", "/")); return null; }
            if (!blank && !had && fresh < 2 && c.equals(before) && now - typed > 700) { fresh++; leave(all); typed = 0; songs = false; seen = ""; continue; } // arama başlamadı: sayfayı kapatıp aç
            if (now - typed > 5000) { trace("   \"" + q + "\" yanıt yok; boş=" + blank + " eski=" + had + " aynı=" + c.equals(before) + " " + c.replace("\u200b", "").replace("\n", "/")); return null; } // yanıt gelmedi: "yok" sayma
            SystemClock.sleep(50);
        }
        return null;
    }

    private static AccessibilityNodeInfo best(List<AccessibilityNodeInfo> all, Track t) {
        AccessibilityNodeInfo best = null; int top = 0;
        for (AccessibilityNodeInfo n : all) {
            if (!n.isClickable() || n.isEditable()) continue;
            Rect r = box(n); if (r.top < H * 0.13f || r.height() < H * 0.03f || r.height() > H * 0.5f) continue;
            int v = t.score(text(n)); if (v > top) { top = v; best = n; }
        }
        return best;
    }

    private static String cards(List<AccessibilityNodeInfo> all) {
        StringBuilder b = new StringBuilder();
        for (AccessibilityNodeInfo n : all) { Rect r = box(n); if (n.isClickable() && r.top > H * 0.13f && r.bottom < H * 0.88f && r.height() > H * 0.03f) b.append(text(n)).append('|'); }
        return b.toString();
    }

    /** Yalnız makro pencerelerine bakar. */
    private static AccessibilityNodeInfo root(int d) {
        SparseArray<List<AccessibilityWindowInfo>> all = auto.getWindowsOnAllDisplays();
        List<AccessibilityWindowInfo> ws = all.get(d); if (ws == null) return null;
        for (AccessibilityWindowInfo w : ws) {
            if (w.getType() != AccessibilityWindowInfo.TYPE_APPLICATION) continue;
            Rect r = new Rect(); w.getBoundsInScreen(r); if (r.width() < 400 || r.height() < 600) continue; // yüzen plak değil
            AccessibilityNodeInfo n = w.getRoot(AccessibilityNodeInfo.FLAG_PREFETCH_DESCENDANTS_HYBRID);
            if (n != null && n.getPackageName() != null && MAKRO.contentEquals(n.getPackageName())) return n;
        }
        return null;
    }

    /** En üstte, yanında "İptal" olan arama kutusu: sohbet kutusuna asla yazılmaz. */
    private static AccessibilityNodeInfo field(List<AccessibilityNodeInfo> all) {
        AccessibilityNodeInfo c = label(all, "iptal"); if (c == null || box(c).bottom > H * 0.15f) return null;
        for (AccessibilityNodeInfo n : all) if (n.isEditable() && Math.abs(box(n).centerY() - box(c).centerY()) < 40) return n;
        return null;
    }
    /** Adsız kare düğme: sayfa kapalıyken solda oynatıcının yanında, açıkken sağ üstte ayarların solunda. */
    private static AccessibilityNodeInfo icon(List<AccessibilityNodeInfo> all) {
        AccessibilityNodeInfo topBtn = null;
        for (AccessibilityNodeInfo n : all) {
            Rect r = box(n); if (!n.isClickable() || !text(n).trim().isEmpty() || r.width() < 40 || r.width() > W * 0.2f || Math.abs(r.width() - r.height()) > 16) continue;
            if (r.right < W * 0.2f && r.top > H * 0.3f && r.bottom < H * 0.88f) return n;
            if (r.bottom < H * 0.13f && r.left > W * 0.6f && r.right < W * 0.87f) topBtn = n;
        }
        return topBtn;
    }
    private static AccessibilityNodeInfo label(List<AccessibilityNodeInfo> all, String want) {
        for (AccessibilityNodeInfo n : all) if (n.isClickable() && Track.norm(text(n)).equals(want)) return n;
        return null;
    }
    private static void collect(AccessibilityNodeInfo n, List<AccessibilityNodeInfo> out) {
        if (n == null || out.size() > 1200) return; out.add(n);
        for (int i = 0; i < n.getChildCount(); i++) collect(n.getChild(i), out);
    }
    private static String text(AccessibilityNodeInfo n) { CharSequence t = n.getText(), c = n.getContentDescription(); return t != null && t.length() > 0 ? t.toString() : c == null ? "" : c.toString(); }
    private static Rect box(AccessibilityNodeInfo n) { Rect r = new Rect(); n.getBoundsInScreen(r); return r; }
    private static boolean click(AccessibilityNodeInfo n) throws Exception {
        if (n.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true;
        Rect r = box(n); sh("input -d " + display + " tap " + r.centerX() + " " + r.centerY()); return true;
    }

    // ---------- uygulama ile dosya üzerinden haberleşme ----------
    private static void poll() {
        try { readSettings(); write(); card(); stayAwake(on && ytPlaying); Ota.tick(ytPlaying); } catch (Throwable ignored) { }
        main.postDelayed(Motor::poll, 500);
    }
    private static void readSettings() {
        File f = new File(DIR, "ayar.txt"); long m = f.lastModified(); if (m == settingsStamp) return; settingsStamp = m;
        try {
            String[] p = new String(Files.readAllBytes(f.toPath())).trim().split(" ");
            boolean o = p[0].equals("1"); int v = Math.max(0, Math.min(100, Integer.parseInt(p[1]))); Ota.auto = p.length < 3 || p[2].equals("1");
            boolean vol = v != volume; volume = v;
            if (o != on) { on = o; if (!o) { want = null; ui.execute(() -> { try { if (current != null && !stopped) { pressPause(); stopped = true; } } catch (Exception ignored2) { } main.post(() -> { started = false; hush(); }); }); status = "Kapalı"; match = ""; } else { doneKey = ""; status = "Hazır"; } main.post(Motor::changed); }
            else if (vol && quiet) applySound();
        } catch (Exception ignored) { }
    }
    private static String written = "";
    private static void write() throws IOException {
        String s = status + "\n" + match + "\n" + String.join("\n", lines), k = s + SystemClock.elapsedRealtime() / 2000;
        if (k.equals(written)) return; written = k; // 2 sn'de bir "yaşıyorum" damgası
        Files.write(new File(DIR, "durum.txt").toPath(), s.getBytes());
    }

    static void trace(String s) { System.out.println(new SimpleDateFormat("HH:mm:ss.SSS", Locale.ROOT).format(new Date()) + " " + s); }
    // ---------- bildirim panelindeki kart ----------
    private static final ExecutorService post = Executors.newSingleThreadExecutor();
    private static String cardShown = "", artKey = ""; private static long cardAt;
    private static volatile long songAt, frozen; // makro'daki şarkının başladığı an, durduğu konum
    private static void card() throws Exception {
        Track t = current; String k; long now = SystemClock.uptimeMillis();
        if (!on || !started || t == null) k = "kapat";
        else {
            String st = unplayable ? "Çalınamıyor" : failed ? "makro'da yok" : stopped ? "Duraklatıldı" : want != null ? "Açılıyor" : makroPlaying() ? "makro'da çalıyor" : "Duraklatıldı";
            k = (st.endsWith("çalıyor") ? "▶ " : st.startsWith("Dur") ? "❚❚ " : "") + t.toString().replace('\n', ' ') + "\n" + (unplayable ? "makro bu şarkıyı çalamıyor (video kapalı)" : failed ? (missing(t) ? "Bu şarkı makro'da çalınamıyor (kaydı yok)" : "Yeniden aranıyor…") : match.isEmpty() ? "Eşleşme bilgisi bekleniyor" : match) + "\n" + st;
        }
        PowerManager pm = (PowerManager) ctx.getSystemService(Context.POWER_SERVICE);
        if (k.equals(cardShown) && (k.equals("kapat") || now - cardAt < (pm.isInteractive() ? 5000 : 60_000))) return;
        cardShown = k; cardAt = now;
        long pos = failed || t == null ? 0 : stopped ? frozen : now - songAt, dur = failed || t == null ? 0 : t.durationMs;
        Bitmap art = null;
        if (t != null && !t.key.equals(artKey) && yt != null && yt.getMetadata() != null) {
            Track y = Track.from(yt.getMetadata());
            if (y != null && y.key.equals(t.key)) { art = yt.getMetadata().getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART); if (art == null) art = yt.getMetadata().getBitmap(MediaMetadata.METADATA_KEY_ART); if (art != null) artKey = t.key; }
        }
        Bitmap a = art; String body = k.equals("kapat") ? k : k.split("\n")[0].isEmpty() ? "kapat" : "goster\n" + k + "\n" + pos + "\n" + dur;
        post.execute(() -> { try {
            if (a != null) try (FileOutputStream o = new FileOutputStream(new File(DIR, "kapak.png"))) { Bitmap.createScaledBitmap(a, 192, 192, true).compress(Bitmap.CompressFormat.PNG, 90, o); }
            Files.write(new File(DIR, "kart.txt").toPath(), body.getBytes());
            sh("cmd activity broadcast --receiver-foreground --include-stopped-packages -n tr.kopru.makro/.Kart");
        } catch (Throwable e) { trace("kart: " + cause(e)); } });
    }

    static synchronized void log(String s) {
        trace(s);
        lines.addFirst(new SimpleDateFormat("HH:mm", Locale.ROOT).format(new Date()) + "  " + s);
        while (lines.size() > 15) lines.removeLast();
        if (status.equals("Başlıyor")) status = "Hazır";
    }
    private static Throwable cause(Throwable t) { while (t.getCause() != null) t = t.getCause(); return t; }
    static String sh(String c) throws Exception {
        java.lang.Process p = new ProcessBuilder("sh", "-c", c).redirectErrorStream(true).start();
        String o = new String(p.getInputStream().readAllBytes()).trim(); p.waitFor(); return o;
    }
}
