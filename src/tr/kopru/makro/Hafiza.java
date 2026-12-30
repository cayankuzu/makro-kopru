package tr.kopru.makro;

import java.io.*;
import java.nio.file.Files;
import java.util.*;

/** Hangi şarkı makro'da hangi aramayla bulundu, hangisi yok? Telefonda durur; aynı şarkı ikinci kez aranırken vakit kaybedilmez. */
final class Hafiza {
    private static final long STALE = 5 * 86_400_000L; // "yok" bilgisi 5 günde eskir, makro'ya eklenmiş olabilir
    private static final long SHORT = 10 * 60_000; // ilk kez bulunamadı ("?"): internet aksamış olabilir, yakında bir daha bakılır
    private static final int LIMIT = 3000;
    private final File file;
    private final LinkedHashMap<String, String[]> all = new LinkedHashMap<>(64, 0.75f, true); // {arama ("?" = bir kez bulunamadı, "-" = yok), zaman}

    Hafiza(File f) {
        file = f;
        try { for (String l : Files.readAllLines(f.toPath())) { String[] p = l.split("\t", -1); if (p.length == 3 && p[2].matches("\\d+")) all.put(p[0], new String[]{p[1], p[2]}); } } catch (IOException ignored) { }
    }
    synchronized boolean missing(Track t) { String[] v = all.get(t.key); return v != null && (v[0].equals("-") && System.currentTimeMillis() - Long.parseLong(v[1]) < STALE || v[0].equals("?") && System.currentTimeMillis() - Long.parseLong(v[1]) < SHORT); }
    /** Denenecek aramalar; işe yaradığı bilinen en başta. */
    synchronized Collection<String> queries(Track t) {
        LinkedHashSet<String> q = new LinkedHashSet<>(); String[] v = all.get(t.key); if (v != null && v[0].length() > 1) q.add(v[0]);
        q.addAll(t.queries()); return q;
    }
    synchronized void forget(Track t) { all.remove(t.key); }
    synchronized void found(Track t, String query) { if (query != null) put(t, query); }
    synchronized void absent(Track t) { String[] v = all.get(t.key); put(t, v != null && v[0].length() == 1 ? "-" : "?"); }
    private void put(Track t, String v) {
        String[] old = all.get(t.key); if (old != null && old[0].equals(v) && v.length() > 1) return;
        all.put(t.key, new String[]{v.replaceAll("\\s+", " "), "" + System.currentTimeMillis()});
        Iterator<?> i = all.entrySet().iterator(); while (all.size() > LIMIT) { i.next(); i.remove(); }
        StringBuilder b = new StringBuilder(); for (Map.Entry<String, String[]> e : all.entrySet()) b.append(e.getKey()).append('\t').append(e.getValue()[0]).append('\t').append(e.getValue()[1]).append('\n');
        try { File n = new File(file.getPath() + ".yeni"); Files.write(n.toPath(), b.toString().getBytes()); if (!n.renameTo(file)) throw new IOException("yazılamadı"); } catch (IOException e) { Motor.trace("hafıza: " + e); }
    }
}
