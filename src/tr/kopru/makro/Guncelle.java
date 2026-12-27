package tr.kopru.makro;

import java.io.*;
import java.net.*;
import java.security.MessageDigest;
import java.util.function.IntConsumer;
import org.json.JSONObject;

/** Yeni sürümü GitHub'daki son yayından öğrenir ve indirir. Uygulama da motor da bunu kullanır. */
final class Guncelle {
    private static final String REPO = "https://github.com/cayankuzu/makro-kopru/releases/";

    static final class Surum {
        final int code; final long size; final String name, note, apk, sha256;
        Surum(JSONObject o) throws Exception {
            code = o.getInt("kod"); size = o.getLong("boyut"); name = o.getString("surum"); note = o.optString("not"); apk = o.getString("apk"); sha256 = o.getString("sha256");
            if (!apk.startsWith(REPO + "download/")) throw new IOException("beklenmeyen indirme adresi");
        }
        /** Yalnız son hanesi değişen sürüm (2.1.0 → 2.1.1) küçük güncellemedir; sormadan kurulabilir. */
        boolean small(String installed) { return line(name).equals(line(installed)); }
        private static String line(String v) { return v.substring(0, v.lastIndexOf('.') + 1); }
    }

    static Surum check() throws Exception {
        try (InputStream in = open(REPO + "latest/download/surum.json")) { return new Surum(new JSONObject(new String(in.readAllBytes(), "UTF-8"))); }
    }

    static void download(Surum s, File to, IntConsumer percent) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256"); long done = 0;
        try (InputStream in = open(s.apk); OutputStream out = new FileOutputStream(to)) {
            byte[] b = new byte[16384];
            for (int n; (n = in.read(b)) > 0; ) {
                if ((done += n) > s.size) break; // bildirilenden büyük: bozuk
                out.write(b, 0, n); md.update(b, 0, n); if (percent != null) percent.accept((int) (done * 100 / s.size));
            }
        }
        StringBuilder h = new StringBuilder(); for (byte x : md.digest()) h.append(String.format("%02x", x));
        if (done != s.size || !h.toString().equals(s.sha256)) { to.delete(); throw new IOException("indirilen dosya bozuk"); }
    }

    private static InputStream open(String url) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(10_000); c.setReadTimeout(15_000); c.setUseCaches(false);
        if (c.getResponseCode() != 200) throw new IOException("sunucu yanıtı " + c.getResponseCode());
        return c.getInputStream();
    }
}
