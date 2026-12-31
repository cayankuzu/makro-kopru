package tr.kopru.makro;

import android.app.ActivityManager;
import android.app.UiAutomation;
import android.accessibilityservice.AccessibilityServiceInfo;
import android.content.*;
import android.graphics.*;
import android.hardware.display.*;
import android.media.*;
import android.media.session.*;
import android.os.*;
import java.io.*;
import java.lang.reflect.*;
import java.nio.file.Files;
import java.text.SimpleDateFormat;
import java.util.*;
import java.util.concurrent.*;

/**
 * Arka plan motoru. adb kabuğu yetkisiyle çalışır (Baslat.bat başlatır), makromusic'i görünmez bir ekranda tutar.
 * Tek iş parçacığı sürekli aynı soruyu sorar: "YT Music'te çalan ile makro'da çalan aynı mı?" Değilse eşitler ({@link #step}).
 * Sıradaki şarkı makro'da önceden aranıp bekletilir, geçişte yalnız dokunulur. YT Music'e hiç dokunulmaz, yalnız ne çaldığı okunur.
 */
public final class Motor {
    static final File DIR = new File("/sdcard/Android/data/tr.kopru.makro/files");
    static final int W = 720, H = 1600, DPI = 280;

    private static Context ctx;
    private static Handler main;
    private static int hidden;
    private static Object sound, atm;            // Samsung SoundAssistant, Android görev yöneticisi
    private static volatile boolean on = true;   // köprü açık mı
    private static volatile int volume = 0;
    private static long settingsStamp = -1;
    private static final ArrayDeque<String> lines = new ArrayDeque<>();
    private static volatile String match = "";

    public static void main(String[] a) {
        try { start(); Looper.loop(); }
        catch (Throwable t) { t.printStackTrace(); log("Motor durdu: " + t); System.exit(1); }
    }

    // ---------- kurulum ----------
    private static void start() throws Exception {
        Looper.prepareMainLooper(); main = new Handler(Looper.getMainLooper());
        ctx = shellContext(); Makro.ctx = ctx; Makro.audio = service(AudioManager.class);
        sound = Class.forName("com.samsung.android.media.SemSoundAssistantManager").getConstructor(Context.class).newInstance(ctx);
        Makro.uid = Integer.parseInt(sh("cmd package list packages -U " + Makro.PKG).replaceAll("(?s).*uid:(\\d+).*", "$1"));
        atm = Class.forName("android.app.ActivityTaskManager").getMethod("getService").invoke(null);
        hidden = createDisplay(); Makro.hidden = hidden; Makro.auto = connect(); Makro.seen = Motor::readMatch;
        memory = new Hafiza(new File(DIR, "hafiza.txt"));
        Runtime.getRuntime().addShutdownHook(new Thread(Motor::restore)); restore();
        for (Method m : atm.getClass().getMethods()) if (m.getName().equals("registerTaskStackListener")) m.invoke(atm, taps);
        readSettings(); log("Motor hazır");
        Yt.start(service(MediaSessionManager.class), main, Motor::changed);
        Makro.audio.registerAudioPlaybackCallback(new AudioManager.AudioPlaybackCallback() { @Override public void onPlaybackConfigChanged(List<AudioPlaybackConfiguration> l) { if (!Makro.playing()) silentSince = SystemClock.uptimeMillis(); ring(); } }, main);
        power = service(PowerManager.class, "power"); battery = service(BatteryManager.class, "batterymanager"); awake = power.isInteractive();
        service(DisplayManager.class).registerDisplayListener(new DisplayManager.DisplayListener() {
            @Override public void onDisplayAdded(int d) { } @Override public void onDisplayRemoved(int d) { }
            @Override public void onDisplayChanged(int d) { if (d != 0) return; boolean a = power.isInteractive(); if (a == awake) return; awake = a; asleepAt = now(); main.removeCallbacks(polling); main.post(polling); ring(); }
        }, main);
        new Thread(Motor::run, "esitle").start();
        Ota.start(ctx); main.postDelayed(polling, 500);
    }
    private static UiAutomation connect() throws Exception {
        HandlerThread t = new HandlerThread("ui"); t.start(); UiAutomation a;
        Constructor<UiAutomation> k = UiAutomation.class.getDeclaredConstructor(Looper.class, Class.forName("android.app.IUiAutomationConnection")); k.setAccessible(true);
        for (int n = 1; ; n++) try { // önceki motor tam kapanmamış olabilir
            a = k.newInstance(t.getLooper(), Class.forName("android.app.UiAutomationConnection").getDeclaredConstructor().newInstance());
            UiAutomation.class.getMethod("connect", int.class).invoke(a, UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES); break;
        } catch (InvocationTargetException e) { if (n == 10) throw e; SystemClock.sleep(700); }
        AccessibilityServiceInfo i = a.getServiceInfo(); i.flags |= AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS;
        i.eventTypes = 0; i.packageNames = new String[]{Makro.PKG}; // hiçbir uygulamanın olayını dinleme: telefon yavaşlamasın
        a.setServiceInfo(i); return a;
    }

    // ---------- makro kimin ekranında ----------
    /** makro simgesine ya da bildirimine basıldığında gizli ekranda kalmasın, kullanıcının önüne gelsin. */
    private static final android.app.TaskStackListener taps = new android.app.TaskStackListener() {
        @Override public void onActivityRestartAttempt(ActivityManager.RunningTaskInfo t, boolean home, boolean cleared, boolean visible) {
            if (t.baseActivity != null && Makro.PKG.equals(t.baseActivity.getPackageName()) && SystemClock.uptimeMillis() - Makro.launchedAt > 2500) { bring = true; movedAt = SystemClock.uptimeMillis(); gen++; ring(); }
        }
        @Override public void onTaskMovedToFront(ActivityManager.RunningTaskInfo t) { movedAt = SystemClock.uptimeMillis(); evict(t); ring(); }
        @Override public void onTaskDisplayChanged(int task, int d) { if (d == 0) movedAt = SystemClock.uptimeMillis(); ring(); }
        @Override public void onTaskStackChanged() { if (onMain) { movedAt = SystemClock.uptimeMillis(); ring(); } } // makro'dan ana ekrana dönüldü
    };
    private static volatile long movedAt; // kullanıcının en son uygulama değiştirdiği an
    /** makro'nun görevi: {ekran, görünüyor mu}. Yoksa null. */
    private static int[] place() throws Exception {
        for (ActivityManager.RunningTaskInfo t : ctx.getSystemService(ActivityManager.class).getRunningTasks(40)) {
            if (t.baseActivity == null || !Makro.PKG.equals(t.baseActivity.getPackageName())) continue;
            Class<?> c = Class.forName("android.app.TaskInfo"); return new int[]{c.getField("displayId").getInt(t), c.getField("isVisible").getBoolean(t) ? 1 : 0};
        }
        return null;
    }
    /** makro kullanıcının elinde mi? Uygulama açılırken Android bir süre "görünmüyor" der; o arada gizli ekrana çekilirse makro kullanıcının önünden kaybolur. */
    private static boolean users(int[] p) { return p != null && p[0] == 0 && (p[1] == 1 || now() - movedAt < 2500); }
    static boolean users() throws Exception { return users(place()); }
    /** makro'yu kullanıcıya ana sayfada, şarkı paneliyle göster (motorun açık bıraktığı arama sayfasını kapatır). */
    private static void show() throws Exception {
        int[] p = place(); if (p == null) return;
        if (p[0] == hidden) { Makro.Sayfa s = Makro.page(hidden); if (s != null && s.yer == Makro.Yer.ARAMA) Makro.home(hidden); movedAt = now(); Makro.launch(0); for (int i = 0; i < 20 && Makro.root(0) == null; i++) SystemClock.sleep(80); }
        else if (ours) { Makro.Sayfa s = Makro.page(0); if (s != null && s.yer == Makro.Yer.ARAMA) Makro.home(0); }
        ours = false; ready = null;
    }
    /** Gizli ekrana makro dışında bir uygulama düşerse (ör. gelen arama) hemen ana ekrana taşı. */
    private static void evict(ActivityManager.RunningTaskInfo t) {
        try {
            ComponentName c = t.baseActivity != null ? t.baseActivity : t.topActivity;
            if (c == null || Makro.PKG.equals(c.getPackageName()) || Class.forName("android.app.TaskInfo").getField("displayId").getInt(t) != hidden) return;
            for (Method m : atm.getClass().getMethods()) if (m.getName().equals("moveRootTaskToDisplay")) { m.invoke(atm, t.taskId, 0); trace("   ana ekrana taşındı: " + c.getPackageName()); return; }
        } catch (Throwable e) { trace("   taşınamadı: " + cause(e)); }
    }

    // ---------- kurulum ayrıntıları ----------
    @SuppressWarnings("unchecked") private static <T> T service(Class<T> c, String name) { return (T) ctx.getSystemService(name); }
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
        // herkese açık, sunum, yalnız kendi içeriği, dokunma, kapanınca içindekini de kapat (makro kullanıcının önüne fırlamasın), güvenilir, ayrı grup, hep kilitsiz, dokunma sesi yok, kendi odağı
        // 1 << 16: öndeki ekran sayılmasın. Yoksa makro arama kutusuna yazarken Android klavyeyi kullanıcının uygulamasından koparıyor.
        int flags = 1 | 2 | 8 | 1 << 6 | 1 << 8 | 1 << 10 | 1 << 11 | 1 << 12 | 1 << 13 | 1 << 14 | 1 << 16;
        VirtualDisplay d = service(DisplayManager.class).createVirtualDisplay(
                new VirtualDisplayConfig.Builder("makro-kopru", W, H, DPI).setFlags(flags).setSurface(r.getSurface()).setRequestedRefreshRate(30f).build());
        int id = d.getDisplay().getDisplayId(); keep = new Object[]{r, d};
        Object b = Class.forName("android.os.ServiceManager").getMethod("getService", String.class).invoke(null, "window");
        Object wm = Class.forName("android.view.IWindowManager$Stub").getMethod("asInterface", IBinder.class).invoke(null, b);
        wm.getClass().getMethod("setDisplayImePolicy", int.class, int.class).invoke(wm, id, 2); // klavye senin ekranında açılmasın
        return id;
    }
    private static Object[] keep;
    private static void savePng(Image i) throws IOException {
        Image.Plane p = i.getPlanes()[0]; Bitmap b = Bitmap.createBitmap(p.getRowStride() / p.getPixelStride(), H, Bitmap.Config.ARGB_8888);
        b.copyPixelsFromBuffer(p.getBuffer());
        try (FileOutputStream o = new FileOutputStream(new File(DIR, "goruntu.png"))) { b.compress(Bitmap.CompressFormat.PNG, 80, o); }
    }

    // ---------- YT Music değişti ----------
    private static volatile int gen;                 // istenen durum her değiştiğinde artar; süren iş bırakılır
    private static volatile boolean play, started, bring; private static int round = -1;
    private static final Object bell = new Object(); private static boolean rung;
    private static void ring() { synchronized (bell) { rung = true; bell.notifyAll(); } }

    /** Ana iş parçacığında. Çalma isteği hemen, durma isteği az sonra geçerli olur: YT şarkı değiştirirken de bir an duruyor. */
    private static void changed() {
        main.removeCallbacks(settle);
        if (Yt.playing) { started = true; if (!play) { play = true; gen++; trace("YT: çalıyor"); } }
        else if (play) main.postDelayed(settle, SystemClock.uptimeMillis() - Math.max(Yt.jumpAt, Yt.since) < 1500 ? 2000 : 350);
        if (Yt.round != round) { round = Yt.round; gen++; trace("YT: " + Yt.track + (Yt.loop ? " (tekrar)" : "")); }
        ring();
    }
    private static final Runnable settle = () -> { if (!Yt.playing && play) { play = false; gen++; trace("YT: durdu"); ring(); } };

    // ---------- eşitleyici ----------
    enum Hal { BOS, ACILIYOR, CALIYOR, DURDU, YOK, YANITSIZ, CALMIYOR, MESGUL, DINLENIYOR }
    private static volatile Hal hal = Hal.BOS;
    private static volatile Track current;           // kartta görünen
    private static Track shown, ready;               // makro'da açtığımız; arama sayfasında dokunulmayı bekleyen
    private static int shownRound = -1, retries, errors;
    private static long clickedAt, songAt, silentAt, prepareAt, visitAt; private static final long[] lags = {3000, 1600}; // dokunuştan sese geçen süre, öğrenilir: makro susarken, çalarken
    private static long lag() { return lags[Makro.playing() ? 1 : 0]; }
    private static boolean onMain, ours, rested, muted;
    private static Hafiza memory; private static String idle = ""; private static long idleAt, oddAt; private static int tries, triesRound = -1, openRound = -1; private static boolean brisk; // şarkılar art arda atlanıyor

    private static void run() {
        try { int[] p = place(); if (Makro.playing() && p != null && !users(p)) Makro.restart(hidden); } catch (Exception ignored) { } // önceki motordan kalan şarkı
        for (;;) {
            int g = gen; long wait; Makro.calm = false; Makro.between = Motor::watch; Makro.cancelled = () -> gen != g;
            try { wait = step(); errors = 0; }
            catch (Makro.Vazgec v) { wait = 0; }
            catch (Throwable t) { if (errors < 3) log("Hata: " + cause(t)); ready = null; wait = Math.min(15_000, 500L << Math.min(5, errors++)); }
            if (wait <= 0) continue;
            if (wait > 900) Makro.power(false);
            synchronized (bell) { if (!rung && gen == g) try { bell.wait(wait); } catch (InterruptedException ignored) { } rung = false; }
        }
    }
    private static long now() { return SystemClock.uptimeMillis(); }
    private static boolean same(Track a, Track b) { return a != null && b != null && (a.key.equals(b.key) || Track.norm(a.title).equals(Track.norm(b.title)) && a.score(b.title, b.artist) > 0); }

    /** Bir tur: durumu karşılaştır, farkı kapat. Dönen değer: olay gelmezse kaç ms sonra yeniden bakılacağı. */
    private static long step() throws Exception {
        if (bring) { bring = false; show(); }
        if (refresh) { refresh = false; shown = ready = null; starting = null; failed = false; retries = tries = 0; prepareAt = 0; relaxed = ""; }
        int[] p = place(); boolean front = users(p);
        if (front != onMain) { onMain = front; if (front && ours) show(); }
        applySound();
        if (!on) { if (shown != null) { if (!front && Makro.playing()) Makro.toggle(hidden, false); shown = ready = current = null; hal = Hal.BOS; match = ""; started = false; applySound(); } return 60_000; }
        Track t = Yt.track; int d = front ? 0 : hidden;
        if (t == null) return 60_000;
        if (!started) { // henüz bir şey çalmadı: ilk şarkıyı hazırla ki o da hemen başlasın
            if (!front && !same(ready, t) && !memory.missing(t) && !Makro.playing() && now() >= prepareAt) { prepare(t); return 0; }
            return 60_000;
        }
        if (!play) return rest(t, d);
        String why = front ? "" : tired(); if (!why.isEmpty()) return relax(t, d, why); relaxed = "";
        watch();
        if (shownRound == Yt.round + 1) { if (starting != null) return 20; if (now() - clickedAt < 4000) return 300; shown = null; } // sıradakine YT'den bir an önce geçildi
        if (shown == null || shownRound != Yt.round || !same(shown, t)) return open(t, d);
        return keep(t, d);
    }

    /**
     * YT durdu. makro'nun durdur düğmesi şarkıyı tümden kapatıyor, kaldığı yerden sürdürülemiyor. Bu yüzden önce yalnız sesi kesilir:
     * 20 sn içinde devam edilirse anında sürer. Daha uzun duraklamada şarkı gerçekten kapatılır ve dokunmaya hazır bekletilir.
     */
    private static long rest(Track t, int d) throws Exception {
        if (!rested) { rested = true; if (hal == Hal.CALIYOR || hal == Hal.ACILIYOR) { hal = Hal.DURDU; log("❚❚ duraklatıldı"); } mute(true); }
        long gone = now() - Yt.pausedAt;
        if (d != 0 && gone < HOLD && shown != null && same(shown, t)) { watch(); return starting != null ? 40 : HOLD - gone; }
        if (shown != null) {
            if (Makro.playing()) {
                if (d == 0) { Makro.Sayfa s = Makro.page(0); if (s != null && s.yer != Makro.Yer.ANA && !s.info()) return 700; } // sohbeti bölme
                ready = null; if (!close(d)) return 1000; trace("   uzun duraklama: makro'da kapatıldı");
            }
            shown = null; starting = null; applySound();
        }
        if (d != 0 && relaxed.isEmpty() && !same(ready, t) && !memory.missing(t) && now() >= prepareAt) { if (!same(current, t)) match = ""; current = t; hal = Hal.DURDU; prepare(t); return 0; }
        return 60_000;
    }
    private static final long HOLD = 20_000;
    /** makro'daki şarkıyı kapat. İçeride eski plak birikmişse makro'yu tazele: müzik zaten duruyor, kimse beklemiyor. */
    private static boolean close(int d) throws Exception {
        if (d == 0 || !Makro.piled()) return Makro.toggle(d, false);
        log("↻ makro tazelendi, birikmiş plak kapatıldı"); Makro.restart(d); return true;
    }

    // ---------- pil ve ısı ----------
    private static PowerManager power; private static BatteryManager battery; private static volatile boolean awake = true, sleepy; private static volatile long asleepAt;
    private static volatile String relaxed = ""; private static long relaxedAt;
    /** makro şarkı çalarken görünmeyen plağını sürekli çiziyor, en büyük yük bu. Gerekince makro'da şarkı kapatılır, yük kalkar. Boş = dinlenme yok. */
    private static String tired() {
        boolean was = !relaxed.isEmpty(); if (was && relaxed.startsWith("Telefon") && now() - relaxedAt < 180_000) return relaxed; // ısı bir iner bir çıkar, hemen dönme
        if (sleepy && !awake && now() - asleepAt > 30_000) return "Ekran açılınca sürecek";
        if (power.getCurrentThermalStatus() >= PowerManager.THERMAL_STATUS_SEVERE) return "Telefon çok ısındı, soğuyunca sürecek";
        int left = battery.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY); if (left > 0 && left <= (was ? 19 : 15) && !battery.isCharging()) return "Pil azaldı, şarja takınca sürecek";
        return "";
    }
    private static long relax(Track t, int d, String why) throws Exception {
        if (relaxed.isEmpty()) { relaxedAt = now(); log("☾ makro dinleniyor: " + why); }
        relaxed = why; current = t; match = ""; ready = null; starting = null; failed = false;
        if (Makro.playing() && !close(d)) return 2000;
        shown = null; hal = Hal.DINLENIYOR; return 30_000;
    }

    /** makro'da bu şarkı çalmıyor: aç. */
    private static long open(Track t, int d) throws Exception {
        long o0 = now(); int r = Yt.round; if (r != openRound) { openRound = r; brisk = songAt > 0 && o0 - songAt < 45_000; } if (!same(current, t)) { match = ""; retries = 0; } current = t; rested = false; starting = null; failed = false;
        boolean waiting = same(ready, t); if (!waiting) mute(true); // eski şarkının sesi hemen kesilir
        if (memory.missing(t)) { none(t, r, d); return 0; }
        if (d == 0) {
            Makro.Sayfa s = Makro.page(0); if (s == null) return 150;
            if (s.yer == Makro.Yer.ARAMA && !ours) { String g = s.sign(); if (!g.equals(idle)) { idle = g; idleAt = now(); } else if (now() - idleAt > 20_000) ours = true; } // unutulmuş arama sayfası
            if (s.yer != Makro.Yer.BILINMEYEN) oddAt = 0; else { if (oddAt == 0) oddAt = now(); if (now() - oddAt < 1500) return 100; } // sayfa geçişi sürüyor
            if (tries >= 2 && triesRound == r) { if (ours) show(); hal = Hal.YANITSIZ; return 60_000; } // kullanıcının önünde aynı şarkıyı tekrar tekrar arama
            if (s.yer != Makro.Yer.ANA && !s.info() && !(ours && s.yer == Makro.Yer.ARAMA)) { if (hal != Hal.MESGUL) { trace("   makro kullanıcıda: " + s.yer); if (s.yer == Makro.Yer.SEKME) Makro.dump(0); } hal = Hal.MESGUL; return 2000; } // sohbeti, profili bölme; ana sayfaya dönünce eşitlenir
        }
        hal = Hal.ACILIYOR; ours = true; if (d == 0) { if (triesRound != r) { triesRound = r; tries = 0; } tries++; }
        Makro.Kart k = Makro.find(d, t, memory.queries(t), waiting);
        if (k == null && Makro.sure) { memory.absent(t); none(t, r, d); return 0; }
        if (k == null) { hal = Hal.YANITSIZ; if (retries++ == 0) log("… yanıt gelmedi, yeniden aranacak: " + t); return Math.min(30_000, 1500L * retries); }
        trace("   bulundu, YT'den " + (now() - Math.max(Yt.since, Yt.playedAt)) + " ms sonra, " + (now() - o0) + " ms'de"); memory.found(t, Makro.bestQuery); tap(k, t, r, d, waiting ? "hazırdı" : "arandı"); return 0;
    }
    private static void none(Track t, int r, int d) throws Exception {
        shown = t; shownRound = r; hal = Hal.YOK; log("✗ makro'da yok: " + t); prepareAt = 0; visitAt = Long.MAX_VALUE;
        if (d == 0) { if (Makro.playing() && onHome()) Makro.toggle(d, false); if (ours) show(); } // eski şarkı çalıyor görünmesin; gizli ekranda bunu keep() yapar
    }
    private static boolean onHome() { Makro.Sayfa s = Makro.page(0); return s != null && (s.yer == Makro.Yer.ANA || s.info()); }

    /**
     * Karta dokun, ses gelene kadar izle. makro ilk şarkıda yüzen ekran izni arıyor, izin yoksa çalmıyor:
     * izin yalnız plak oluşana kadar açılır, kullanıcı plağı görmez, şarkı çalmayı sürdürür.
     */
    private static void tap(Makro.Kart k, Track t, int r, int d, String how) throws Exception {
        boolean was = Makro.playing(), lift = d != 0 && !was, asked = false; long t0 = now();
        shown = t; shownRound = r; clickedAt = t0; ready = null; silentAt = 0; starting = new Baslayan(t, r, d, was, how);
        if (was) { Makro.click(k.o, d); return; } // ses gelene kadar boş durma: sıradaki hazırlanırken watch() yakalar
        try {
            if (lift) Makro.overlay(true);
            Makro.click(k.o, d);
            while (starting != null) {
                watch(); if (starting == null || Yt.round != r && Yt.round != r - 1 || !play && !lift) break; // bu arada başka şarkıya geçildi
                if (!play && !rested) { rested = true; hal = Hal.DURDU; log("❚❚ duraklatıldı"); mute(true); } // başlatmayı yarıda bırakma: sessizce açılsın, devam edince anında duyulsun
                if (!asked && now() - t0 > 1300) { asked = true; Makro.Sayfa s = Makro.page(d); if (s != null && s.yer != Makro.Yer.ARAMA && s.yer != Makro.Yer.ANA && !s.info()) break; }
                SystemClock.sleep(15);
            }
        } finally { if (lift) Makro.overlay(false); }
        if (failed) stuck(t, d);
        if (d == 0) show();
    }
    /** Dokunulan ama sesi henüz gelmeyen şarkı. */
    private static final class Baslayan { final Track t; final int r, d; final boolean was; final String how; boolean dip; Baslayan(Track t, int r, int d, boolean was, String how) { this.t = t; this.r = r; this.d = d; this.was = was; this.how = how; dip = !was; } }
    private static Baslayan starting; private static boolean failed; private static volatile long silentSince; // makro'nun sesi en son ne zaman kesildi
    /** Dokunulan şarkının sesi geldi mi? Eski ses kesilip yenisi başlayınca geldi sayılır. */
    private static void watch() {
        Baslayan b = starting; if (b == null) return; long took = now() - clickedAt; Track t = b.t; int r = b.r; boolean was = b.was; String how = b.how;
        boolean p = Makro.playing(); if (!p || silentSince > clickedAt) b.dip = true;
        if (p && b.dip) {
            starting = null; errors = 0; int i = was ? 1 : 0; lags[i] = Math.max(700, Math.min(4000, (lags[i] + took) / 2)); songAt = now(); visitAt = songAt + (brisk ? 35_000 : 20_000); prepareAt = 0; hal = rested ? Hal.DURDU : Hal.CALIYOR; try { mute(rested); } catch (Exception e) { trace("ses: " + e); }
            long off = r > Yt.round ? -Yt.left() : now() - Math.max(Yt.since, Yt.playedAt); // eksi: YT'den önce
            log("✓ " + t + String.format(Locale.ROOT, "  (%.1f sn, %s)", off / 1000f, how)); trace("   dokunuştan sese " + took + " ms, öğrenilen " + lags[i]);
        } else if (took > (!was ? 7000 : b.dip ? 9000 : 3500)) { starting = null; failed = true; trace("   " + took + " ms ses yok" + (was && b.dip ? ", eskisi kesildi" : "")); } // eski ses kesildiyse dokunuş tuttu, yalnız geç yükleniyor
    }
    /** Dokunuldu ama ses gelmedi: neden, ne yapmalı? */
    private static void stuck(Track t, int d) throws Exception {
        failed = false; Makro.Sayfa s = Makro.page(d);
        if (Makro.playing() && s != null && (d != 0 || s.yer == Makro.Yer.ANA)) { // geçiş duyulmadı; oynatıcıda doğru şarkı yazıyorsa sorun yok
            ready = null; Makro.Sayfa h = Makro.home(d); if (h != null && h.shows(t) == 1) { hal = Hal.CALIYOR; songAt = now(); visitAt = songAt + 60_000; mute(false); log("✓ " + t + "  (oynatıcıdan doğrulandı)"); return; }
        }
        StringBuilder b = new StringBuilder(); if (s != null) for (Makro.Oge o : s.all) if (!o.norm.isEmpty() && b.length() < 200) b.append(" [").append(o.norm).append(']');
        if (b.indexOf("calinamiyor") > 0) { hal = Hal.CALMIYOR; memory.absent(t); log("✗ makro bu şarkıyı çalamıyor: " + t); Makro.home(d); return; }
        trace("   ses gelmedi " + (s == null ? "" : s.yer));
        if (retries++ < 3) { Makro.home(d); shown = null; } else { hal = Hal.CALMIYOR; log("✗ makro'da başlamadı: " + t); }
    }

    /** Doğru şarkı açık: çalmayı sürdürdüğünden emin ol, sıradakini hazırla, zamanı gelince ona geç. */
    private static long keep(Track t, int d) throws Exception {
        if (failed) { stuck(t, d); return 0; }
        boolean p = Makro.playing(), song = hal == Hal.CALIYOR || hal == Hal.DURDU || hal == Hal.ACILIYOR; long left = Yt.left();
        if (rested) {
            rested = false; if (hal == Hal.YOK || hal == Hal.CALMIYOR) return 0;
            mute(false); hal = p ? Hal.CALIYOR : Hal.ACILIYOR; if (p) log("▶ devam" + took(Yt.playedAt)); return 0;
        }
        if (d != 0 && p && starting == null && (hal == Hal.YOK || hal == Hal.CALMIYOR)) { ready = null; if (!close(d)) return 1000; p = false; } // eski şarkı boşuna çalmasın. Yarıda kesilirse sonraki turda yine denenir
        if (starting != null) { if (d == 0) return 20; }
        else if (song && p) { silentAt = 0; hal = Hal.CALIYOR; mute(false); }
        else if (song) {
            if (silentAt == 0) silentAt = now();
            if (now() - silentAt < 1500) return 300;
            if (d != 0 && left > 45_000 && retries < 2) { retries++; log("↻ makro durmuş, yeniden açılıyor"); shown = null; silentAt = 0; return 0; }
            hal = Hal.DURDU;
        }
        if (d == 0) { if (ours) { show(); return 0; } if (now() - movedAt < 2500) return 500; /* makro'dan çıkılıyor olabilir */ return onHomeRead() ? 15_000 : 5000; } // kullanıcının ekranını sık okuma, makro takılır

        Track n = Yt.loop ? t : Yt.next; boolean wanted = n != null && !memory.missing(n);
        // Sıradaki, şarkı açılırken hazırlanır: gizli ekran zaten uyanık, hemen atlanırsa da beklenmez.
        // Ana sayfaya şarkı başına bir kez, eşleşmeyi okumak için gidilir. Bu hazır kartı kapatır, dönüşte yeniden hazırlanır.
        boolean look = hal == Hal.CALIYOR && now() >= visitAt, lone = !wanted || same(ready, n);
        if (look && lone && wanted && left <= 60_000) visitAt = Long.MAX_VALUE; // sıradaki hazır, bitişe az kaldı: hazır kartı bozma
        else if (look) { visitAt = now() + 15_000; visit(t, d); visitAt = Long.MAX_VALUE; if (shown == null) return 0; n = Yt.loop ? t : Yt.next; wanted = n != null && !memory.missing(n); }
        if (wanted && !same(ready, n) && now() >= prepareAt) { prepare(n); return 0; }
        if (wanted && same(ready, n) && left < lag() + 700) return early(n, d); // geçişe az kaldı
        if (starting != null) return 40;
        long wait = Math.min(20_000, left - lag() - 600); if (hal == Hal.CALIYOR && visitAt != Long.MAX_VALUE) wait = Math.min(wait, visitAt - now());
        if (wanted && !same(ready, n)) wait = Math.min(wait, Math.max(200, prepareAt - now())); if (hal != Hal.CALIYOR && song) wait = Math.min(wait, 2000);
        return Math.max(60, wait);
    }
    private static boolean onHomeRead() { Makro.Sayfa s = Makro.page(0); if (s == null || s.yer != Makro.Yer.ANA) return false; readMatch(s); return true; }

    private static void prepare(Track n) throws Exception {
        ours = true; long t0 = now(); Makro.calm = play && !brisk && Yt.left() > 25_000; Makro.Kart k = Makro.find(hidden, n, memory.queries(n), false);
        if (k != null) { ready = n; memory.found(n, Makro.bestQuery); trace("   hazır: " + n + "  " + (now() - t0) + " ms"); }
        else if (Makro.sure) { memory.absent(n); trace("   sıradaki makro'da yok: " + n); }
        else prepareAt = now() + 10_000;
    }
    /** YT şarkıyı bitirirken makro'da sıradakine öyle bir anda dokun ki ikisi birlikte başlasın. */
    private static long early(Track n, int d) throws Exception {
        Makro.Kart k = Makro.waiting(d, n, 500); int r = Yt.round;
        if (k == null) { ready = null; return 0; }
        long lag = lag(); while (Yt.left() > lag) Makro.nap(Math.max(5, Math.min(40, Yt.left() - lag)));
        if (Yt.left() < -2500) return 300; // YT henüz geçmedi: bekle
        match = ""; brisk = false; openRound = r + 1; tap(k, n, r + 1, d, "birlikte"); return 0;
    }
    /** Kısa bir ana sayfa ziyareti: eşleşme yazısını oku, çalan şarkının doğru olduğunu gör. */
    private static void visit(Track t, int d) throws Exception {
        ready = null; Makro.calm = true; Makro.Sayfa s = Makro.home(d); if (s == null) return;
        if (s.shows(t) < 0) { log("≠ makro başka şarkıya geçmiş, düzeltiliyor"); shown = null; return; }
        for (long a = now(); now() - a < 3000 && (match.isEmpty() || match.contains("aranıyor")); ) { Makro.nap(500); s = Makro.page(d); if (s != null) readMatch(s); }
        Makro.home(d);
    }
    private static String took(long from) { return String.format(Locale.ROOT, "  (%.1f sn)", (now() - from) / 1000f); }

    // ---------- ses ----------
    private static String soundNow = "";
    /**
     * makro sessizken de gerçekten oynar (yoksa eşleşme durur), ama YT'yi durduramaz.
     * Kullanıcı YT'yi durdurup makro'yu kendi açtıysa makro tamamen normale döner.
     */
    private static void applySound() throws Exception {
        boolean q = on && started && !(onMain && !play && shown == null), hide = q && !onMain; int v = volume; String k = q + " " + v + " " + hide + " " + (muted && q); if (k.equals(soundNow)) return; soundNow = k;
        sound(q, v, hide);
    }
    private static void mute(boolean m) throws Exception { if (muted != m) { muted = m; applySound(); } }
    private static String ops = "";
    private static void sound(boolean q, int v, boolean hide) throws Exception {
        Class<?> c = sound.getClass(); String m = q ? "allow" : "default"; boolean silent = q && (v == 0 || muted);
        c.getMethod("ignoreAudioFocusForApp", int.class, boolean.class).invoke(sound, Makro.uid, q);
        c.getMethod("setApplicationMute", int.class, boolean.class).invoke(sound, Makro.uid, silent);
        if (!silent) c.getMethod("setApplicationVolume", int.class, int.class).invoke(sound, Makro.uid, q ? v : 100);
        String o = "for o in 'TAKE_AUDIO_FOCUS " + m + "' 'PLAY_AUDIO " + m + "' 'SYSTEM_ALERT_WINDOW " + (hide ? "ignore" : "allow") + "'; do cmd appops set " + Makro.PKG + " $o; done";
        if (!o.equals(ops)) { sh(o); ops = o; }
    }
    /** Motor kapanırken makro'yu olduğu gibi geri ver. */
    private static void restore() { try { muted = false; ops = ""; sound(false, 100, false); } catch (Throwable ignored) { } }

    // ---------- eşleşme ----------
    /** makro ne yazıyorsa o: arıyor, şu an dinleyen yok, önceden dinleyenler. */
    private static void readMatch(Makro.Sayfa s) {
        if (s.yer != Makro.Yer.ANA && s.yer != Makro.Yer.PENCERE || current != null && s.shows(current) < 0) return;
        List<String> past = new ArrayList<>(); String m = "", count = "";
        for (Makro.Oge o : s.all) {
            String l = o.norm; if (l.isEmpty()) continue;
            java.util.regex.Matcher x = LISTENERS.matcher(l); if (o == s.panel && x.find()) count = x.group(1) + " dinleyici";
            if (l.contains("yakin zamanda dinledi")) { String who = o.text.split("\n")[0].trim(); if (!who.isEmpty() && past.size() < 3 && !past.contains(who)) past.add(who); }
            else if (l.contains("eslesme ariyoruz")) m = "Eşleşme aranıyor…";
            else if (m.isEmpty() && l.contains("su an kimse dinlemiyor")) m = "Şu an dinleyen başka kimse yok";
            else if (m.isEmpty() && l.contains("onceden dinleyenleri")) m = "Önceden dinleyenler bulundu";
        }
        String[] own = s.panel == null ? new String[0] : s.panel.text.split("\n");
        if (m.isEmpty() && own.length > 1 && !own[1].contains("dinleyici")) m = own[1].trim(); // makro'nun kendi durum yazısı
        if (!past.isEmpty()) m = "Önceden dinleyenler: " + String.join(", ", past);
        if (!count.isEmpty()) m = m.isEmpty() ? count : count + " · " + m;
        if (!m.isEmpty()) match = m;
    }
    private static final java.util.regex.Pattern LISTENERS = java.util.regex.Pattern.compile("(\\d+) dinleyici");

    // ---------- uygulama ile dosya üzerinden haberleşme ----------
    private static void poll() {
        try { readSettings(); again(); write(); card(); Ota.tick(Yt.playing); } catch (Throwable ignored) { }
        main.removeCallbacks(polling); main.postDelayed(polling, awake ? 1000 : 10_000);
    }
    private static final Runnable polling = Motor::poll;
    /** "Yeniden eşitle" düğmesi: bu şarkıyla ilgili bildiklerini unut, baştan aç. */
    private static void again() { File f = new File(DIR, "esitle.iste"); if (!f.exists()) return; f.delete(); log("↻ yeniden eşitleniyor"); if (Yt.track != null) memory.forget(Yt.track); refresh = true; gen++; ring(); }
    private static volatile boolean refresh;
    private static void readSettings() {
        File f = new File(DIR, "ayar.txt"); long m = f.lastModified(); if (m == settingsStamp) return; settingsStamp = m;
        try {
            String[] p = new String(Files.readAllBytes(f.toPath())).trim().split(" ");
            boolean o = p[0].equals("1"); int v = Math.max(0, Math.min(100, Integer.parseInt(p[1]))); Ota.auto = p.length < 3 || p[2].equals("1"); boolean z = p.length > 3 && p[3].equals("1");
            boolean news = v != volume || o != on || z != sleepy; volume = v; sleepy = z;
            if (o != on) { on = o; gen++; if (o) { started = Yt.playing; play = Yt.playing; } }
            if (news) ring();
        } catch (Exception ignored) { }
    }
    private static String written = "";
    private static String status() {
        Track t = current; if (!on) return "Kapalı"; if (t == null) return "Hazır";
        switch (hal) {
            case ACILIYOR: return "Açılıyor: " + t; case CALIYOR: return "makro'da çalıyor: " + t; case DURDU: return "makro duraklatıldı: " + t; case YOK: return "makro'da yok: " + t;
            case YANITSIZ: return "Yanıt gelmedi, yeniden aranacak: " + t; case CALMIYOR: return "makro bu şarkıyı çalamıyor: " + t; case MESGUL: return "makro'yu kullanıyorsun, ana sayfasına dönünce eşitlenecek"; case DINLENIYOR: return "makro dinleniyor"; default: return "Hazır";
        }
    }
    private static void write() throws IOException {
        String s = status() + "\n" + match + "\n" + String.join("\n", lines), k = s + SystemClock.elapsedRealtime() / 5000;
        if (k.equals(written)) return; written = k; // 5 sn'de bir "yaşıyorum" damgası
        Files.write(new File(DIR, "durum.txt").toPath(), s.getBytes());
    }

    static void trace(String s) { System.out.println(new SimpleDateFormat("HH:mm:ss.SSS", Locale.ROOT).format(new Date()) + " " + s); }
    // ---------- bildirim panelindeki kart ----------
    private static final ExecutorService post = Executors.newSingleThreadExecutor();
    private static String cardShown = "", artKey = ""; private static long cardAt;
    private static void card() throws Exception {
        Track t = current; String k, m = match; Hal x = hal; long now = SystemClock.uptimeMillis(); boolean runs = x == Hal.CALIYOR;
        if (!on || !started || t == null) k = "kapat";
        else {
            String st = runs ? "makro'da çalıyor" : x == Hal.DURDU ? "Duraklatıldı" : x == Hal.YOK ? "makro'da yok" : x == Hal.CALMIYOR ? "Çalınamıyor" : x == Hal.MESGUL ? "Bekliyor" : x == Hal.DINLENIYOR ? "Dinleniyor" : "Açılıyor";
            k = (runs ? "▶ " : x == Hal.DURDU ? "❚❚ " : "") + t.toString().replace('\n', ' ') + "\n" + (x == Hal.CALMIYOR ? "makro bu şarkıyı çalamıyor" : x == Hal.YOK ? "Bu şarkı makro'da çalınamıyor (kaydı yok)" : x == Hal.YANITSIZ ? "Yeniden aranıyor…" : x == Hal.MESGUL ? "makro'nun ana sayfasına dönünce eşitlenecek" : x == Hal.DINLENIYOR ? relaxed : m.isEmpty() ? "Eşleşme bilgisi bekleniyor" : m) + "\n" + st;
        }
        if (k.equals(cardShown) && (k.equals("kapat") || now - cardAt < (awake ? 15_000 : 110_000))) return; // kart 150 sn'de kendiliğinden kapanır, motor durursa ekranda kalmasın
        cardShown = k; cardAt = now;
        boolean bar = t != null && (runs || x == Hal.DURDU); long pos = bar ? Math.max(0, Yt.position()) : 0, dur = bar && same(t, Yt.track) ? Yt.track.durationMs : 0;
        Bitmap art = null;
        if (t != null && !t.key.equals(artKey)) { Yt.Kapak y = Yt.art(); if (y != null && y.of != null && same(y.of, t) && y.image != null) { art = y.image; artKey = t.key; } }
        Bitmap a = art; String body = k.equals("kapat") ? k : k.split("\n")[0].isEmpty() ? "kapat" : "goster\n" + k + "\n" + pos + "\n" + dur;
        post.execute(() -> { try {
            if (a != null) try (FileOutputStream o = new FileOutputStream(new File(DIR, "kapak.png"))) { Bitmap.createScaledBitmap(a, 512, 512, true).compress(Bitmap.CompressFormat.JPEG, 88, o); }
            Files.write(new File(DIR, "kart.txt").toPath(), body.getBytes());
            sh("cmd activity broadcast --receiver-foreground --include-stopped-packages -n tr.kopru.makro/.Kart");
        } catch (Throwable e) { trace("kart: " + cause(e)); } });
    }

    static synchronized void log(String s) {
        trace(s);
        lines.addFirst(new SimpleDateFormat("HH:mm", Locale.ROOT).format(new Date()) + "  " + s);
        while (lines.size() > 15) lines.removeLast();
    }
    static Throwable cause(Throwable t) { while (t.getCause() != null) t = t.getCause(); return t; }
    static String sh(String c) throws Exception {
        java.lang.Process p = new ProcessBuilder("sh", "-c", c).redirectErrorStream(true).start();
        String o = new String(p.getInputStream().readAllBytes()).trim(); p.waitFor(); return o;
    }
}
