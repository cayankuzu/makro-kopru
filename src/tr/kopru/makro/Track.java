package tr.kopru.makro;

import android.media.MediaMetadata;
import java.text.Normalizer;
import java.util.*;

/** YT Music'te çalan parça ve makro sonuçlarıyla karşılaştırma. */
final class Track {
    final String title, artist, key;
    final long durationMs;

    Track(String title, String artist, long durationMs) {
        this.title = title; this.artist = artist; this.durationMs = durationMs;
        this.key = norm(title) + "|" + norm(artist);
    }

    static Track from(MediaMetadata m) {
        if (m == null) return null;
        String t = m.getString(MediaMetadata.METADATA_KEY_TITLE);
        String a = m.getString(MediaMetadata.METADATA_KEY_ARTIST);
        if (t == null || t.trim().isEmpty()) return null;
        if (m.getLong("android.media.metadata.ADVERTISEMENT") != 0) return null; // reklam
        return new Track(t.trim(), a == null ? "" : a.trim(), m.getLong(MediaMetadata.METADATA_KEY_DURATION));
    }

    /** "Şarkı (Official Video) [feat. X]" -> "Şarkı" */
    String cleanTitle() {
        String s = title.replaceAll("[\\(\\[][^\\)\\]]*[\\)\\]]", " ")
                .replaceAll("(?i)\\s[-–—]\\s[^-–—]*(remaster|version|versiyon|live|canlı|akustik|acoustic|edit|mix|official|lyric|klip|audio).*$", " ")
                .replaceAll("(?i)\\b(feat|ft)\\.?\\s.*$", " ").replaceAll("\\s+", " ").trim();
        return s.isEmpty() ? title : s;
    }

    /** Kullanıcı yüklemelerinde başlık "Sanatçı - Şarkı" olur, sanatçı alanında kanal adı durur. */
    Track split() {
        String[] p = cleanTitle().split("\\s[-–—]\\s", 2);
        return p.length < 2 || p[0].trim().isEmpty() || p[1].trim().isEmpty() ? null : new Track(p[1].trim(), p[0].trim(), durationMs);
    }

    String firstArtist() {
        return artists(artist)[0];
    }

    /** Denenecek aramalar, en isabetliden en genişe. */
    Collection<String> queries() {
        LinkedHashSet<String> q = new LinkedHashSet<>(); Track sp = split(); String t = cleanTitle(); String[] a = artists(artist);
        if (sp != null) { q.add(sp.title + " " + sp.firstArtist()); q.add(sp.title); }
        q.add((t + " " + a[0]).trim()); q.add(t);
        if (a.length > 1) q.add(t + " " + a[1]);
        String plain = t.replaceAll("['’`´]", "").replaceAll("[^\\p{L}\\p{N}]+", " ").trim(); if (!plain.isEmpty()) q.add((plain + " " + a[0]).trim());
        List<String> l = new ArrayList<>(q); return l.subList(0, Math.min(5, l.size()));
    }
    private static String[] artists(String s) {
        List<String> l = new ArrayList<>(); for (String x : s.split("(?i)\\s*(,|&|;|•|·|/| ve | and | x | feat\\.? | ft\\.? )\\s*")) if (!x.trim().isEmpty()) l.add(x.trim());
        return l.isEmpty() ? new String[]{""} : l.toArray(new String[0]);
    }

    /** Sonuç kartı "Şarkı / Sanatçı / kişi sayısı". Şarkı adı VE sanatçı tutmuyorsa 0: yanlış şarkı açılmasın. */
    int score(String label) {
        String[] p = label.replaceAll("[\\u200B-\\u200F\\u2060\\uFEFF]", "").split("\n"); if (p.length < 2 || p[0].trim().isEmpty()) return 0;
        Track sp = split(); String lt = flat(new Track(p[0].trim(), "", 0).cleanTitle());
        double sim = Math.max(alike(flat(cleanTitle()), lt), sp == null ? 0 : alike(flat(sp.title), lt)); if (sim < 0.84) return 0;
        boolean who = artist.isEmpty(); String mine = flat(artist + " " + title), theirs = flat(p[1]);
        for (String a : artists(p[1])) { String f = flat(a); if (f.length() > 1 && mine.contains(f)) who = true; }
        for (String a : artists(artist)) { String f = flat(a); if (f.length() > 1 && theirs.contains(f)) who = true; }
        if (!who) return 0;
        int s = 20 + (int) (sim * 10); if (flat(p[0]).equals(flat(title))) s += 3;
        for (String w : new String[]{"remix", "live", "canli", "akustik", "acoustic", "cover", "karaoke", "slowed", "sped", "instrumental", "enstrumantal"})
            if (norm(p[0]).contains(w) != norm(title).contains(w)) s -= 4;
        return s;
    }
    private static String flat(String s) { return norm(s).replace(" ", ""); }
    /** 1 = aynı; küçük yazım farklarında 0,84 üstü. */
    private static double alike(String a, String b) {
        if (a.isEmpty() || b.isEmpty()) return 0; if (a.equals(b)) return 1;
        int n = a.length(), m = b.length(); if (Math.min(n, m) >= 6 && (a.startsWith(b) || b.startsWith(a))) return 0.9;
        int[] v = new int[m + 1]; for (int j = 0; j <= m; j++) v[j] = j;
        for (int i = 1; i <= n; i++) { int d = v[0]; v[0] = i; for (int j = 1; j <= m; j++) { int k = v[j]; v[j] = Math.min(Math.min(v[j], v[j - 1]) + 1, d + (a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1)); d = k; } }
        return 1 - v[m] / (double) Math.max(n, m);
    }

    static String norm(String s) {
        String x = s.replaceAll("[\\u200B-\\u200F\\u2060\\uFEFF]", "").toLowerCase(new Locale("tr")).replace('ı', 'i');
        x = Normalizer.normalize(x, Normalizer.Form.NFD).replaceAll("\\p{M}+", "");
        return x.replaceAll("[^\\p{L}\\p{N}]+", " ").trim();
    }

    @Override public String toString() { return artist.isEmpty() ? title : title + " – " + artist; }
}
