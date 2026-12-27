package tr.kopru.makro;

import android.media.MediaMetadata;
import java.text.Normalizer;
import java.util.*;

/** YT Music'te çalan parça ve makro sonuçlarıyla karşılaştırma. Emin olunmayan sonuç hiç açılmaz: yanlış şarkı çalmaktansa beklenir. */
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

    /** Sanatçı bilinmeden aranırsa aynı adlı başka bir şarkı açılabilir. YT sanatçıyı bazen bir an sonra yazıyor. */
    boolean known() { return !artist.isEmpty() || split() != null; }

    /** "Şarkı (Official Video) [feat. X]" -> "Şarkı" */
    String cleanTitle() {
        String s = title.replaceAll("[\\(\\[][^\\)\\]]*[\\)\\]]", " ")
                .replaceAll("(?i)\\s[-–—|]\\s[^-–—|]*\\b(remaster(ed)?|version|versiyon|live|canlı|akustik|acoustic|edit|mix|remix|official|lyrics?|klip|audio|video|visualizer)\\b.*$", " ")
                .replaceAll("(?i)\\s\\b(feat|ft|prod)\\b\\.?\\s.*$", " ").replaceAll("\\s+", " ").trim();
        return s.isEmpty() ? title : s;
    }

    /** Kullanıcı yüklemelerinde başlık "Sanatçı - Şarkı" olur, sanatçı alanında kanal adı durur. */
    Track split() {
        String[] p = cleanTitle().split("\\s[-–—|]\\s", 2);
        return p.length < 2 || p[0].trim().isEmpty() || p[1].trim().isEmpty() ? null : new Track(p[1].trim(), p[0].trim(), durationMs);
    }

    /** Denenecek aramalar, en isabetliden en genişe. */
    List<String> queries() {
        LinkedHashSet<String> q = new LinkedHashSet<>(); Track sp = split(); String t = cleanTitle(); List<String> a = artists(artist);
        if (sp != null) { List<String> b = artists(sp.artist); q.add((sp.title + " " + (b.isEmpty() ? "" : b.get(0))).trim()); }
        if (sp != null && !a.isEmpty() && !norm(sp.artist).equals(norm(a.get(0)))) q.add(sp.artist + " " + a.get(0));
        q.add((t + " " + (a.isEmpty() ? "" : a.get(0))).trim());
        String plain = t.replaceAll("['’`´]", "").replaceAll("[^\\p{L}\\p{N}]+", " ").trim();
        if (!plain.isEmpty() && !norm(plain).equals(norm(t))) q.add((plain + " " + (a.isEmpty() ? "" : a.get(0))).trim());
        if (a.size() > 1) q.add(t + " " + a.get(1));
        q.add(sp != null ? sp.title : t);
        List<String> l = new ArrayList<>(), seen = new ArrayList<>(); for (String x : q) if (!seen.contains(norm(x))) { seen.add(norm(x)); l.add(x); }
        return l.subList(0, Math.min(4, l.size()));
    }

    private static List<String> artists(String s) {
        List<String> l = new ArrayList<>();
        for (String x : s.split("(?i)\\s*(,|&|;|•|·|/|\\+| ve | and | x | feat\\.? | ft\\.? )\\s*")) { String c = x.replaceAll("(?i)(\\s-\\sTopic|VEVO|\\s(Official|Resmi)(\\s.*)?)$", "").trim(); if (!c.isEmpty()) l.add(c); }
        return l;
    }

    /** Başka kayıt sayılan sürümler: biri yalnız bir tarafta varsa şarkı aynı değildir. */
    private static final Set<String> OTHER = new HashSet<>(Arrays.asList("remix", "cover", "karaoke", "slowed", "sped", "speed", "nightcore", "instrumental", "enstrumantal", "reverb", "8d", "mashup"));
    /** Aynı şarkının başka yorumu: ancak asıl kayıt yoksa kabul edilir. */
    private static final Set<String> TAKE = new HashSet<>(Arrays.asList("live", "canli", "konser", "akustik", "acoustic", "unplugged", "demo", "edit", "mix"));
    private static final Set<String> NOISE = new HashSet<>(Arrays.asList("official", "resmi", "video", "audio", "ses", "lyric", "lyrics", "sozleri", "klip", "clip", "remaster", "remastered", "version", "versiyon", "explicit", "hd", "hq", "4k", "mv", "visualizer"));

    /** Sonuç kartı "Şarkı / Sanatçı / kişi sayısı". Şarkı adı ve sanatçı birlikte tutmuyorsa 0. */
    int score(String label) {
        String[] p = label.replaceAll("[\\u200B-\\u200F\\u2060\\uFEFF]", "").split("\n"); if (p.length < 2 || p[0].trim().isEmpty() || p[1].trim().isEmpty()) return 0;
        return score(p[0].trim(), p[1].trim());
    }
    int score(String theirTitle, String theirArtist) {
        Track them = new Track(theirTitle, theirArtist, 0); String lt = them.cleanTitle(); List<String> la = artists(theirArtist); int best = 0;
        List<String> mine = artists(artist);
        Track sp = split(); // "Sanatçı - Şarkı", "Şarkı - Sanatçı" ya da "Şarkı - Albüm"
        if (who(mine, title, la)) { best = same(cleanTitle(), lt); if (sp != null) best = Math.max(best, Math.min(8, same(sp.artist, lt))); }
        if (sp != null) { if (who(artists(sp.artist), "", la)) best = Math.max(best, same(sp.title, lt)); if (who(artists(sp.title), "", la)) best = Math.max(best, same(sp.artist, lt)); }
        if (best == 0) return 0;
        Set<String> a = words(title), b = words(theirTitle);
        for (String w : OTHER) if (a.contains(w) != b.contains(w)) return 0;
        int s = 10 + best; if (flat(theirTitle).equals(flat(title))) s += 3;
        for (String w : TAKE) if (a.contains(w) != b.contains(w)) s -= 5;
        return Math.max(1, s);
    }
    /** Kısa ya da tek sözcük farkı başka şarkıdır ("Umrumda" ile "Umrumda Değil", "Outro" ile "Outro II"). 0 = farklı, 10 = aynı. */
    private static int same(String x, String y) {
        String a = flat(x), b = flat(y); if (a.isEmpty() || b.isEmpty()) return 0; if (a.equals(b)) return 10;
        List<String> p = core(x), q = core(y); if (p.isEmpty() || q.isEmpty() || !numbers(p).equals(numbers(q))) return 0;
        if (String.join("", p).equals(String.join("", q))) return 9;
        if (p.size() != q.size()) return Math.min(a.length(), b.length()) >= 8 && alike(a, b) >= 0.93 ? 7 : 0;
        for (int i = 0; i < p.size(); i++) if (!p.get(i).equals(q.get(i)) && (Math.min(p.get(i).length(), q.get(i).length()) < 5 || alike(p.get(i), q.get(i)) < 0.8)) return 0;
        return 7;
    }
    private static boolean who(List<String> mine, String inTitle, List<String> theirs) {
        String t = " " + norm(inTitle) + " ";
        for (String b : theirs) { String y = norm(b), fy = flat(b); if (fy.isEmpty()) continue;
            for (String a : mine) { String x = norm(a), fx = flat(a); if (fx.isEmpty()) continue;
                if (fx.equals(fy) || Math.min(fx.length(), fy.length()) >= 5 && alike(fx, fy) >= 0.85 || fx.length() > 2 && fy.length() > 2 && ((" " + x + " ").contains(" " + y + " ") || (" " + y + " ").contains(" " + x + " "))) return true; }
            if (fy.length() > 2 && t.contains(" " + y + " ")) return true; }
        return false;
    }
    private static List<String> core(String s) { List<String> l = new ArrayList<>(); for (String w : norm(s).split(" ")) if (!w.isEmpty() && !NOISE.contains(w)) l.add(w); return l; }
    private static List<String> numbers(List<String> w) { List<String> l = new ArrayList<>(); for (String x : w) if (x.matches("\\d+|i{1,3}|iv|vi{0,3}|ix|x")) l.add(x); return l; }
    private static Set<String> words(String s) { return new HashSet<>(Arrays.asList(norm(s).split(" "))); }
    private static String flat(String s) { return norm(s).replace(" ", ""); }
    /** 1 = aynı, harf farkına göre azalır. */
    private static double alike(String a, String b) {
        int n = a.length(), m = b.length(); int[] v = new int[m + 1]; for (int j = 0; j <= m; j++) v[j] = j;
        for (int i = 1; i <= n; i++) { int d = v[0]; v[0] = i; for (int j = 1; j <= m; j++) { int k = v[j]; v[j] = Math.min(Math.min(v[j], v[j - 1]) + 1, d + (a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1)); d = k; } }
        return 1 - v[m] / (double) Math.max(n, m);
    }

    private static final Locale TR = new Locale("tr");
    static String norm(String s) {
        String x = s.replaceAll("[\\u200B-\\u200F\\u2060\\uFEFF]", "").toLowerCase(TR).replace('ı', 'i');
        x = Normalizer.normalize(x, Normalizer.Form.NFD).replaceAll("\\p{M}+", "");
        return x.replaceAll("[^\\p{L}\\p{N}]+", " ").trim();
    }

    @Override public String toString() { return artist.isEmpty() ? title : title + " – " + artist; }
}
