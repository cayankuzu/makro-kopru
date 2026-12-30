package tr.kopru.makro;

import android.content.Context;
import java.io.File;
import java.nio.file.Files;

/** ayar.txt: "köprü ses güncelleme dinlen". Uygulama ve hızlı ayar kutusu yazar, motor okur. */
final class Ayar {
    boolean on = true, auto = true, sleepy; int volume;
    private final File file;
    Ayar(Context c) {
        file = new File(c.getExternalFilesDir(null), "ayar.txt");
        try {
            String[] p = new String(Files.readAllBytes(file.toPath())).trim().split(" ");
            on = p[0].equals("1"); volume = Math.max(0, Math.min(100, Integer.parseInt(p[1]))); auto = p.length < 3 || p[2].equals("1"); sleepy = p.length > 3 && p[3].equals("1");
        } catch (Exception ignored) { }
    }
    void save() { try { Files.write(file.toPath(), ((on ? "1 " : "0 ") + volume + (auto ? " 1" : " 0") + (sleepy ? " 1" : " 0")).getBytes()); } catch (Exception ignored) { } }
    /** Motor çalışıyor mu? Ekran açıkken 5, kapalıyken 10 sn'de bir damga bırakır. */
    static boolean alive(Context c) { return System.currentTimeMillis() - new File(c.getExternalFilesDir(null), "durum.txt").lastModified() < 14_000; }
}
