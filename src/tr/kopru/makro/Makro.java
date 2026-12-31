package tr.kopru.makro;

import android.app.*;
import android.content.Context;
import android.graphics.Rect;
import android.media.*;
import android.os.*;
import android.util.SparseArray;
import android.view.accessibility.*;
import java.io.*;
import java.nio.file.Files;
import java.util.*;
import java.util.function.BooleanSupplier;

/**
 * makro'nun ekranını okur ve kullanır: hangi sayfadayız, ara, çal, durdur. Neyin ne zaman yapılacağına Motor karar verir.
 * Ölçüler 720 genişliğe çevrilir; makro hangi ekranda, hangi boyda çizilmiş olursa olsun aynı kalır.
 */
final class Makro {
    static final String PKG = "com.makro_music.app";
    /** Yeni bir iş geldi: süreni olduğu yerde bırak. */
    static final class Vazgec extends RuntimeException { Vazgec() { super(null, null, false, false); } }

    static UiAutomation auto; static AudioManager audio; static Context ctx; static int hidden, uid;
    static BooleanSupplier cancelled = () -> false;
    static volatile long launchedAt;
    /** Dolaşırken görülen her sayfa buraya da gösterilir (eşleşme yazıları için). */
    static java.util.function.Consumer<Sayfa> seen = s -> { };

    static boolean calm; // acelesi olmayan iş (sıradakini hazırlama): sayfa seyrek okunur, telefon yorulmaz
    static Runnable between = () -> { }; // beklerken araya sıkışan kısa iş (sesin başladığını yakala)
    static void nap(long ms) { between.run(); if (cancelled.getAsBoolean()) throw new Vazgec(); SystemClock.sleep(calm ? Math.max(150, ms) : ms); if (cancelled.getAsBoolean()) throw new Vazgec(); }
    private static long now() { return SystemClock.uptimeMillis(); }

    // ---------- sayfa ----------
    enum Yer { ANA, ARAMA, PENCERE, MENU, SOSYAL, SEKME, ALT, BILINMEYEN }

    static final class Oge {
        final AccessibilityNodeInfo n; final String text, norm; final Rect r = new Rect(), raw = new Rect(); final boolean tap;
        Oge(AccessibilityNodeInfo n, float k) {
            this.n = n; CharSequence t = n.getText(), c = n.getContentDescription();
            text = (t != null && t.length() > 0 ? t.toString() : c == null ? "" : c.toString()).replaceAll("[\\u200B-\\u200F\\u2060\\uFEFF]", "").trim(); norm = text.isEmpty() ? "" : Track.norm(text); tap = n.isClickable();
            n.getBoundsInScreen(raw); r.set(Math.round(raw.left * k), Math.round(raw.top * k), Math.round(raw.right * k), Math.round(raw.bottom * k));
        }
        boolean blank() { return tap && text.isEmpty(); }
        boolean image() { return String.valueOf(n.getClassName()).endsWith("ImageView"); }
    }

    static final class Sayfa {
        final int d; final List<Oge> all = new ArrayList<>(); Oge field, cancel, search, panel; Yer yer;
        Sayfa(int d, AccessibilityNodeInfo root) {
            this.d = d; Rect w = new Rect(); root.getBoundsInScreen(w); collect(root, 720f / Math.max(1, w.width()), all);
            for (Oge o : all) {
                if (o.n.isEditable() && o.r.top < 200) field = o;
                if (o.tap && o.norm.equals("iptal") && o.r.top < 200) cancel = o;
                // Büyüteç: solda, 77x77, oynatıcıyla aynı satırda. Gezinen kişi baloncukları 86 ve 100 boyunda; onlara asla basma.
                if (o.blank() && !o.image() && Math.abs(o.r.left - 28) <= 3 && Math.abs(o.r.width() - 77) <= 4 && Math.abs(o.r.height() - 77) <= 4 && o.r.top > 700) search = o;
                if (o.text.indexOf('\u30fb') > 0 && o.tap && o.r.top > 700 && o.r.width() > 300) panel = o;
            }
            yer = where();
        }
        private Yer where() {
            if (field != null && cancel != null && Math.abs(field.r.centerY() - cancel.r.centerY()) < 40) return Yer.ARAMA;
            if (shut() != null) return Yer.PENCERE;
            if (label("kesfet") != null) return search != null ? Yer.ANA : Yer.SEKME;
            if (label("akis") != null && label("bildirim") != null) return Yer.SOSYAL;
            if (starts("esles") != null && starts("sosyal") != null && starts("profil") != null) return Yer.MENU;
            return back() != null ? Yer.ALT : Yer.BILINMEYEN;
        }
        Oge label(String l) { for (Oge o : all) if (o.tap && o.norm.replaceFirst("^[\\d ]+", "").equals(l)) return o; return null; }
        Oge starts(String l) { for (Oge o : all) if (o.tap && (o.norm.equals(l) || o.norm.startsWith(l + " "))) return o; return null; }
        Oge shut() { for (String l : new String[]{"geri don", "kapat", "dismiss", "simdi degil", "daha sonra"}) { Oge o = label(l); if (o != null) return o; } return null; }
        /** Sol üstteki geri oku. Ana sayfada aynı yerde profil resmi var. */
        Oge back() { for (Oge o : all) if (o.blank() && !o.image() && o.r.left <= 45 && o.r.top <= 110 && o.r.right >= 80 && o.r.right <= 130 && o.r.height() >= 60 && o.r.height() <= 115) return o; return null; }
        /** Şarkı değişince makro'nun kendi açtığı bilgi penceresi: "Bu şarkıyı şu an kimse dinlemiyor". Kullanıcının ekranında da kapatılabilir. */
        boolean info() { if (yer == Yer.PENCERE) for (Oge o : all) if (o.norm.contains("kimse dinlemiyor") || o.norm.contains("eslesme bulamadik")) return true; return false; }
        Oge avatar() { for (Oge o : all) if (o.blank() && o.r.left <= 45 && o.r.top <= 110 && Math.abs(o.r.width() - 77) <= 6) return o; return null; }
        /** Bir adım ana sayfaya doğru. */
        private Oge step() {
            switch (yer) {
                case ARAMA: return cancel; case PENCERE: return shut(); case MENU: return starts("esles"); case SOSYAL: return avatar(); case SEKME: return label("kesfet"); case ALT: return back(); default: return null;
            }
        }
        /** Oynatıcıdaki durdur/başlat düğmesi (sağındaki "sonraki" değil). */
        Oge toggle() { Oge b = null; if (panel != null) for (Oge o : all) if (o.blank() && Math.abs(o.r.centerY() - panel.r.centerY()) < 14 && o.r.left > panel.r.centerX() && o.r.right <= panel.r.right + 4 && o.r.width() < 110 && (b == null || o.r.left < b.r.left)) b = o; return b; }
        /**
         * "Şarkılar" sekmesindeki kartlar: "Şarkı / Sanatçı / kişi". Dokununca şarkı hemen çalar.
         * İlk sekmedeki "Şarkı / Şarkı · Sanatçı" kartları yalnız şarkının sayfasını açar; onlar sayılmaz.
         */
        List<Kart> cards() {
            List<Kart> l = new ArrayList<>(); if (field == null || field.text.isEmpty()) return l;
            for (Oge o : all) {
                if (!o.tap || o.r.top < field.r.bottom + 60 || o.r.top > 1420 || o.r.height() < 50) continue;
                String[] p = o.text.split("\n"); if (p.length < 2 || p[0].trim().isEmpty() || p[1].trim().isEmpty()) continue;
                if (p[1].contains(" · ")) { mixed = true; continue; }
                l.add(new Kart(o, p[0].trim(), p[1].trim()));
            }
            return l;
        }
        boolean mixed; // ilk sekmedeyiz
        Kart card(Track t) { Kart b = null; int top = 0; for (Kart k : cards()) { int v = t.score(k.title, k.artist); if (v > top) { top = v; b = k; } } return b; }
        /** Oynatıcıda yazan şarkı bu mu? 1 = evet, 0 = okunamadı, -1 = başka şarkı. */
        int shows(Track t) { if (panel == null) return 0; String s = panel.text.split("\n")[0]; int i = s.lastIndexOf('\u30fb'); return i <= 0 ? 0 : t.score(s.substring(0, i).trim(), s.substring(i + 1).trim()) > 0 ? 1 : -1; }
        String sign() { StringBuilder b = new StringBuilder(yer.name()); if (field != null) b.append(field.norm); for (Kart k : cards()) b.append('|').append(k.title).append('/').append(k.artist); return b.toString(); }
    }
    static final class Kart { final Oge o; final String title, artist; Kart(Oge o, String t, String a) { this.o = o; title = t; artist = a; } }

    private static void collect(AccessibilityNodeInfo n, float k, List<Oge> out) {
        if (n == null || out.size() > 900) return; out.add(new Oge(n, k));
        for (int i = 0, c = n.getChildCount(); i < c; i++) collect(n.getChild(i, FETCH), k, out);
    }
    private static final int FETCH = AccessibilityNodeInfo.FLAG_PREFETCH_DESCENDANTS_DEPTH_FIRST | AccessibilityNodeInfo.FLAG_PREFETCH_UNINTERRUPTIBLE;

    /** makro bu ekranda görünüyorsa kök öğesi. Yüzen plak ve başka uygulamalar sayılmaz. */
    static synchronized AccessibilityNodeInfo root(int d) {
        if (d == hidden) power(true);
        auto.clearCache(); // olay dinlenmiyor (telefon yavaşlamasın), bu yüzden her okuma taze yapılır
        List<AccessibilityWindowInfo> ws = auto.getWindowsOnAllDisplays().get(d); if (ws == null) return null;
        for (AccessibilityWindowInfo w : ws) {
            if (w.getType() != AccessibilityWindowInfo.TYPE_APPLICATION) continue;
            Rect r = new Rect(); w.getBoundsInScreen(r); if (r.height() < 300 || r.width() < (d == 0 ? 600 : 300)) continue;
            AccessibilityNodeInfo n = w.getRoot(0); // önce yalnız sahibine bak: kullanıcının başka uygulaması okunmasın
            if (n != null && n.getPackageName() != null && PKG.contentEquals(n.getPackageName())) return w.getRoot(FETCH);
        }
        return null;
    }
    /** İş yokken gizli ekran uyur: şarkı sürer, makro boşuna çizim yapmaz, telefon yorulmaz. Uyanması 0,1 sn. */
    private static int power = -1;
    static synchronized void power(boolean awake) {
        int want = awake ? 2 : 1; if (power == want && (!awake || state() == 2)) return; power = want;
        try { Class<?> g = Class.forName("android.hardware.display.DisplayManagerGlobal"); g.getMethod("requestDisplayPower", int.class, int.class).invoke(g.getMethod("getInstance").invoke(null), hidden, want); } catch (Exception e) { Motor.trace("   ekran gücü: " + e); }
        if (awake) for (int i = 0; i < 30 && state() != 2; i++) SystemClock.sleep(10);
    }
    private static int state() { android.view.Display x = ctx.getSystemService(android.hardware.display.DisplayManager.class).getDisplay(hidden); return x == null ? 0 : x.getState(); }
    static Sayfa page(int d) {
        boolean woke = d == hidden && power != 2; AccessibilityNodeInfo r = root(d);
        for (long t = now(); woke && now() - t < 600 && (r == null || r.getChildCount() == 0); r = root(d)) SystemClock.sleep(15); // gizli ekran yeni uyandı, ilk okuma boş gelir
        return r == null ? null : new Sayfa(d, r);
    }

    /** makro'yu tümden kapatıp gizli ekranda aç. Yalnız sayfasını sıfırlamak yetmiyor: çalan plak içeride çizilmeyi sürdürüyor, üstüne yenisi ekleniyor. */
    static void restart(int d) throws Exception { spare(d); typed = ""; launchedAt = now(); Motor.sh("am force-stop " + PKG + "; am start --display " + d + " -n " + PKG + "/.MainActivity"); }
    /** Şarkı çalarken bir plak çizilir. Birden çoksa eskisi içeride kalmış, boşuna pil yiyor. */
    static boolean piled() throws Exception {
        File[] all = new File("/proc/" + Motor.sh("pidof " + PKG).split(" ")[0] + "/task").listFiles(); if (all == null) return false; Set<String> plates = new HashSet<>();
        for (File f : all) try { String n = new String(Files.readAllBytes(new File(f, "comm").toPath())).trim(); if (n.endsWith(".raster") && !n.equals("1.raster")) plates.add(n); } catch (IOException ignored) { } // iş parçacığı bu arada bitmiş
        return plates.size() > 1;
    }
    /** Kullanıcının önündeki makro'yu gizli ekrana çekme. */
    private static void spare(int d) throws Exception { if (d != 0 && Motor.users()) throw new Vazgec(); }
    static void launch(int d) throws Exception { spare(d); launchedAt = now(); Motor.sh("am start --display " + d + " -n " + PKG + "/.MainActivity"); }
    static void click(Oge o, int d) throws Exception { if (!o.n.performAction(AccessibilityNodeInfo.ACTION_CLICK)) Motor.sh("input -d " + d + " tap " + o.raw.centerX() + " " + o.raw.centerY()); }

    /** Nerede olursa olsun makro'nun ana sayfasına dön. Kullanıcının ekranında (d = 0) yalnız kendi açtığımız arama sayfası kapatılır. */
    static Sayfa home(int d) throws Exception {
        long t0 = now(), clicked = 0, odd = 0, empty = 0, patience = PATIENCE; Yer last = null; int backs = 0;
        while (now() - t0 < 12_000) {
            Sayfa s = page(d);
            if (s == null) { if (d == 0) return null; if (empty == 0) empty = now(); if (now() - empty > 500 && now() - launchedAt > 4000) launch(d); nap(60); continue; }
            empty = 0; seen.accept(s); if (s.yer == Yer.ANA) { stalls = 0; return s; }
            if (d == 0 && s.yer == Yer.BILINMEYEN && (odd == 0 || now() - odd < 1500)) { if (odd == 0) odd = now(); nap(60); continue; } // sayfa geçişi sürüyor
            if (d == 0 && s.yer != Yer.ARAMA && !s.info()) return null;
            Oge o = s.step();
            if (o != null) { odd = 0; if (s.yer != last || now() - clicked > patience) { patience = s.yer != last ? PATIENCE : patience * 2; click(o, d); clicked = now(); last = s.yer; } nap(60); }
            else {
                if (odd == 0) odd = now();
                if (now() - odd > (now() - launchedAt < 9000 ? 6000 : 1200)) { // açılış ekranında geri basma, makro kapanır
                    Motor.trace("   tanınmayan sayfa, " + s.all.size() + " öğe"); if (backs++ < 2) Motor.sh("input -d " + d + " keyevent 4"); else restart(d); odd = 0;
                }
                nap(80);
            }
        }
        stalled(d); throw new IOException("makro'nun ana sayfasına dönülemedi");
    }

    // ---------- arama ----------
    /** Arama sayfasını aç (açıksa olduğu gibi bırak). */
    static Sayfa sheet(int d) throws Exception {
        long t0 = now(), clicked = 0, patience = PATIENCE;
        while (now() - t0 < 12_000) {
            Sayfa s = page(d); if (s != null && s.yer == Yer.ARAMA) { stalls = 0; return s; }
            if (clicked > 0 && now() - clicked < patience) { nap(30); continue; } // dokunuldu, sayfa açılıyor
            if (s == null || s.yer != Yer.ANA) { s = home(d); if (s == null) return null; }
            if (clicked > 0) patience *= 2; // telefon ısınınca sayfa geç açılıyor: üst üste basmak açılanı kapatır
            click(s.search, d); clicked = now(); typed = "";
            nap(30);
        }
        stalled(d); throw new IOException("arama sayfası açılmadı");
    }
    private static final long PATIENCE = 900; private static int stalls;
    /** Üst üste ikinci kez takılındıysa makro'yu gizli ekranda yeniden başlat: aynı yerde dakikalarca dönüp durmasın. */
    private static void stalled(int d) throws Exception {
        dump(d); if (d == 0 || ++stalls < 2) return; stalls = 0;
        Motor.log("↻ makro takıldı, yeniden başlatılıyor"); restart(d);
    }
    /** Takılınca sayfanın iskeletini günlüğe yaz: yalnız yerler ve makro'nun kendi düğme adları; kişi adı ve mesaj yazılmaz. */
    static void dump(int d) {
        Sayfa s = page(d); if (s == null) { Motor.trace("   sayfa okunamadı"); return; } StringBuilder b = new StringBuilder("   takılan sayfa " + s.yer + ", " + s.all.size() + " öğe:");
        for (Oge o : s.all) if (o.tap && b.length() < 1500) { b.append(' ').append(o.r.left).append(',').append(o.r.top).append(' ').append(o.r.width()).append('x').append(o.r.height()).append(o.image() ? "r" : "");
            for (String w : o.norm.split(" ")) if (WORDS.contains(w)) b.append(' ').append(w); if (!o.norm.isEmpty()) b.append(" (").append(o.norm.length()).append(')'); b.append(" |"); }
        Motor.trace(b.toString());
    }
    private static final Set<String> WORDS = new HashSet<>(Arrays.asList(("kesfet akis sosyal esles eslesmeler profil iptal kapat dismiss geri don bildirim bildirimler sarkilar dinleyici simdi degil daha sonra tamam premium").split(" ")));
    private static String typed = ""; private static long typedAt, tabAt;
    /**
     * Kutuya yaz. Dolu kutunun üstüne yazılırsa ya da kutu temizlenip yazılırsa makro aramıyor, eski sonuçlar kalıyor;
     * sayfa yeni açılmışsa sonuç 1,2 sn'de geliyor. Bu yüzden her arama boş sayfada yapılır.
     * Kutu odakta değilken yazılan metin görünür ama aranmaz: önce odak.
     */
    static void type(int d, String q) throws Exception {
        String want = Track.norm(q);
        for (int n = 1; ; n++) {
            Sayfa s = sheet(d); if (s == null) throw new Vazgec();
            if (typed.equals(want) && s.field.norm.equals(want)) return;
            if (!s.field.text.isEmpty()) { if (home(d) == null) throw new Vazgec(); s = sheet(d); if (s == null) throw new Vazgec(); }
            for (long t = now(); !s.field.n.isFocused() && now() - t < 700; ) { click(s.field, d); nap(60); Sayfa x = page(d); if (x == null || x.yer != Yer.ARAMA) break; s = x; }
            if (s.field.n.isFocused()) {
                Bundle b = new Bundle(); b.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, q);
                s.field.n.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, b); tabAt = 0;
                for (long t = now(); now() - t < 900; ) { nap(30); Sayfa x = page(d); if (x != null && x.yer == Yer.ARAMA && x.field.norm.equals(want) && x.label("sarkilar") != null) { typed = want; typedAt = t; songs(x, d); return; } } // sekmeler çıktı: arama başladı
            }
            if (n == 4) throw new IOException("makro yazıyı almadı");
            home(d); // takılan arama sayfasını kapatıp yeniden aç
        }
    }
    private static void songs(Sayfa s, int d) throws Exception { Oge x = s.label("sarkilar"); if (x != null && now() - tabAt > 1500) { click(x, d); tabAt = now(); } }

    /** Hazırlanmış kart ekranda mı? Gizli ekran yeni uyandıysa sayfa birkaç yüz ms eksik okunur, o kadar beklenir. */
    static Kart waiting(int d, Track t, long patience) {
        for (long t0 = now(); ; nap(20)) { Sayfa s = page(d); Kart k = s == null || s.yer != Yer.ARAMA ? null : s.card(t); if (k != null || now() - t0 >= patience) return k; }
    }
    /** Son aramanın yanıtı kesin mi? Değilse "yok" sayılmaz. */
    static boolean sure; static String bestQuery;
    /**
     * Şarkının kartını bulur, ekranda bekletir. Kart hep şarkının adı ve sanatçısıyla karşılaştırılır.
     */
    static Kart find(int d, Track t, Collection<String> queries, boolean ready) throws Exception {
        sure = false; Sayfa s = null; Kart k = waiting(d, t, ready ? 700 : 0);
        if (k != null) { bestQuery = null; return k; } // zaten ekranda
        for (String q : queries) {
            String want = Track.norm(q), last = ""; long calm = now(); boolean answered = false, again = false;
            type(d, q);
            while (now() - typedAt < 9000) {
                s = page(d); if (s == null || s.yer != Yer.ARAMA || !s.field.norm.equals(want)) { if (again) break; again = true; type(d, q); continue; }
                if ((k = s.card(t)) != null) { bestQuery = q; return k; }
                String g = s.sign(); if (!g.equals(last)) { last = g; calm = now(); }
                boolean none = false, full = false; for (Oge o : s.all) { if (o.norm.contains("sonuc bulamadik") && o.norm.contains(want)) none = true; if (o.norm.startsWith("onceden dinlenen")) full = true; } // önce "şu an dinlenenler", az sonra "önceden dinlenenler" geliyor
                long age = now() - typedAt; boolean some = !s.cards().isEmpty();
                if (s.mixed || tabAt == 0) songs(s, d);
                else if (none && now() - calm > 400 && age > 1500 || some && now() - calm > (full ? 400 : 2000)) { answered = true; break; }
                nap(40);
            }
            if (answered && s != null) { StringBuilder b = new StringBuilder(); for (Kart c : s.cards()) if (b.length() < 220) b.append(" [").append(c.title).append(" / ").append(c.artist).append(']'); Motor.trace("   \"" + q + "\" sonuçlarında yok:" + b); }
            if (!answered) return null; // internet yavaş: öteki aramalar da yanıt almaz
        }
        sure = true; return null;
    }

    // ---------- çalma ----------
    private static final java.lang.reflect.Method UID, STATE, TYPE;
    static { try { Class<?> c = AudioPlaybackConfiguration.class; UID = c.getMethod("getClientUid"); STATE = c.getMethod("getPlayerState"); TYPE = c.getMethod("getPlayerType"); } catch (NoSuchMethodException e) { throw new RuntimeException(e); } }
    /** makro'dan gerçekten ses çıkıyor mu? 1 = AudioTrack: 15 saniyelik önizleme, sayılmaz. */
    static boolean playing() {
        try { for (AudioPlaybackConfiguration c : audio.getActivePlaybackConfigurations()) if ((int) UID.invoke(c) == uid && (int) STATE.invoke(c) == 2 && (int) TYPE.invoke(c) != 1) return true; } catch (ReflectiveOperationException ignored) { }
        return false;
    }
    /** makro'nun yüzen plağı şu an ekranda mı? */
    private static boolean record() {
        auto.clearCache(); SparseArray<List<AccessibilityWindowInfo>> every = auto.getWindowsOnAllDisplays();
        for (int i = 0; i < every.size(); i++) for (AccessibilityWindowInfo w : every.valueAt(i)) {
            Rect r = new Rect(); w.getBoundsInScreen(r); if (r.width() > 330 || r.height() > 330) continue;
            AccessibilityNodeInfo n = w.getRoot(); if (n != null && n.getPackageName() != null && PKG.contentEquals(n.getPackageName())) return true;
        }
        return false;
    }
    static void overlay(boolean allow) throws Exception {
        AppOpsManager.class.getMethod("setMode", String.class, int.class, String.class, int.class).invoke(ctx.getSystemService(Context.APP_OPS_SERVICE), "android:system_alert_window", uid, PKG, allow ? 0 : 1);
    }
    /** Oynatıcıdaki düğmeye bas ve sesin gerçekten başladığını/durduğunu gör. */
    static boolean toggle(int d, boolean play) throws Exception {
        for (int n = 0; n < 2; n++) {
            long t0 = now(); Sayfa s = home(d); if (s == null) return false; if (playing() == play) return true;
            Oge b = s.toggle(); Motor.trace("   " + (play ? "başlat" : "durdur") + ": ana sayfa " + (now() - t0) + " ms, " + (s.panel == null ? "oynatıcı yok" : s.panel.r.toShortString() + (b == null ? " düğme yok" : b.r.toShortString()))); if (b == null) return !play; // oynatıcı yok: çalan şarkı da yok
            boolean lift = play && d != 0; try { if (lift) overlay(true); click(b, d); for (long t = now(); now() - t < 2500; nap(20)) if (playing() == play) { Motor.trace("   " + (now() - t) + " ms sonra tuttu"); return true; } } finally { if (lift) overlay(false); }
        }
        return false;
    }
}
