package tr.kopru.makro;

import android.content.Context;
import android.content.pm.*;
import android.os.SystemClock;
import java.io.*;
import java.nio.file.*;
import java.util.concurrent.*;

/**
 * Motorun güncelleme tarafı. Küçük sürümleri (2.1.x) indirir, müzik durunca sessizce kurar; büyük sürümü yalnızca haber verir.
 * Uygulamadaki düğmenin indirdiği dosyayı da kurar. Güncellenince motoru yeni sürümle yeniden başlatır; yenisi açılamazsa eskisine döner.
 */
final class Ota {
    private static final String PKG = "tr.kopru.makro", TMP = "/data/local/tmp/", OLD = TMP + "makro_onceki.apk";
    private static final File ASK = new File(Motor.DIR, "guncelle.iste"), GIVEN = new File(Motor.DIR, "guncel.apk"), ERROR = new File(Motor.DIR, "guncelle.hata"),
            OWN = new File(TMP + "makro_ota.apk"), NEW = new File(TMP + "makro_yeni.apk");
    private static final ScheduledExecutorService exec = Executors.newSingleThreadScheduledExecutor();
    private static Context ctx; private static String path = "", told = "";
    private static volatile boolean busy, ready; static volatile boolean auto = true;
    private static long idleSince;

    static void start(Context c) throws Exception {
        ctx = c; path = installedPath();
        exec.scheduleWithFixedDelay(Ota::look, 1, 180, TimeUnit.MINUTES);
    }

    /** Motor yarım saniyede bir çağırır. */
    static void tick(boolean playing) {
        long now = SystemClock.elapsedRealtime(); if (playing || !ready) idleSince = now;
        if (busy) return;
        if (!new File(path).exists()) run(Ota::restart);
        else if (ASK.exists()) run(() -> { ASK.delete(); install(GIVEN, true); });
        else if (now - idleSince > 20_000) run(() -> { ready = false; install(OWN, false); });
    }
    private interface Job { void go() throws Exception; }
    private static void run(Job j) { busy = true; exec.execute(() -> { try { j.go(); } catch (Throwable t) { Motor.log("Güncelleme olmadı: " + t.getMessage()); } busy = false; }); }

    private static void look() {
        try {
            Guncelle.Surum s = Guncelle.check(); PackageInfo mine = ctx.getPackageManager().getPackageInfo(PKG, 0);
            if (s.code <= mine.getLongVersionCode()) return;
            if (auto && s.small(mine.versionName)) { Guncelle.download(s, OWN, null); ready = true; Motor.log(s.name + " indirildi, müzik durunca kurulacak"); }
            else if (!s.name.equals(told)) { told = s.name; Motor.sh("cmd activity broadcast --include-stopped-packages -n " + PKG + "/.Kart --es yeni " + s.name.replaceAll("[^0-9.]", "")); }
        } catch (Exception e) { Motor.trace("güncelleme denetlenemedi: " + e); }
    }

    private static void install(File apk, boolean byUser) throws Exception {
        try {
            Files.copy(apk.toPath(), NEW.toPath(), StandardCopyOption.REPLACE_EXISTING); apk.delete(); // denetlenen dosya ile kurulan aynı olsun
            PackageManager pm = ctx.getPackageManager(); PackageInfo p = pm.getPackageArchiveInfo(NEW.getPath(), 0);
            if (p == null || !PKG.equals(p.packageName) || p.getLongVersionCode() <= pm.getPackageInfo(PKG, 0).getLongVersionCode()) throw new IOException("dosya bu uygulamanın yeni sürümü değil");
            Files.copy(Paths.get(path), Paths.get(OLD), StandardCopyOption.REPLACE_EXISTING);
            boolean open = byUser || !Motor.sh("dumpsys activity activities | grep 'topResumedActivity=.*" + PKG + "/'").isEmpty(); // ekranda açıksa kapanıp kalmasın
            String r = Motor.sh("pm install -r " + NEW); // imzası farklı olanı Android reddeder
            if (!r.contains("Success")) throw new IOException(r);
            if (open) Motor.sh("am start --display 0 -n " + PKG + "/.MainActivity");
        } catch (Exception e) { if (byUser) Files.write(ERROR.toPath(), String.valueOf(e.getMessage()).getBytes()); throw e; }
        finally { NEW.delete(); }
    }

    private static String installedPath() throws Exception { return Motor.sh("pm path " + PKG + " | head -1 | cut -d: -f2"); }

    /** Uygulama güncellendi: motoru yeni dosyadan başlat. 25 sn içinde hazır olmazsa önceki sürümle devam et. */
    private static void restart() throws Exception {
        String p = ""; for (int i = 0; i < 20 && !new File(p).isFile(); i++) { SystemClock.sleep(500); p = installedPath(); }
        if (!new File(p).isFile()) { Motor.trace("uygulama kaldırılmış, motor kapanıyor"); System.exit(0); }
        String log = TMP + "makro_kopru.log", go = " app_process / --nice-name=makro_motor tr.kopru.makro.Motor >" + log + " 2>&1 </dev/null &";
        Motor.sh("setsid nohup sh -c 'sleep 1; CLASSPATH=" + p + go + " sleep 25; grep -q \"Motor hazır\" " + log + " || { kill $!; sleep 1; CLASSPATH=" + OLD + go + " }' >/dev/null 2>&1 </dev/null &");
        System.exit(0);
    }
}
