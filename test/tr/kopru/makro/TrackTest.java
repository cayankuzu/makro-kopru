package tr.kopru.makro;
/** Bilgisayarda çalışır: bash test.sh */
public final class TrackTest {
    static int bad, all;
    static void is(boolean want, String title, String artist, String cardTitle, String cardArtist) {
        int s = new Track(title, artist, 0).score(cardTitle + "\n" + cardArtist + "\n12 dinleyici"); all++;
        if (s > 0 != want) { bad++; System.out.println("HATA " + (want ? "bulunmalıydı" : "reddedilmeliydi") + ": " + title + " – " + artist + "  <>  " + cardTitle + " – " + cardArtist + "  (" + s + ")"); }
    }
    static void better(String title, String artist, String good, String worse) {
        Track t = new Track(title, artist, 0); all++; if (t.score(good) <= t.score(worse)) { bad++; System.out.println("HATA sıra: " + title + ": " + good.replace("\n", "/") + " " + t.score(good) + " <= " + worse.replace("\n", "/") + " " + t.score(worse)); }
    }
    public static void main(String[] a) {
        is(true, "Umrumda Değil", "UZI", "Umrumda Değil", "Uzi"); is(false, "Umrumda Değil", "UZI", "Umrumda", "Uzi"); is(false, "Umrumda", "UZI", "Umrumda Değil", "Uzi");
        is(true, "Şarkılar Sokaklara Ait", "UZI ve Motive", "Şarkılar Sokaklara Ait", "Uzi, Motive"); is(true, "ARASAN DA", "UZI", "Arasan Da", "Uzi"); is(true, "PAPARAZZI", "UZI", "PAPARAZZİ", "Uzi");
        is(false, "PAPARAZZI", "UZI", "Paparazzi", "Lady Gaga"); is(false, "Outro II", "UZI", "Outro", "Uzi"); is(false, "Outro II", "UZI", "Outro III", "Uzi"); is(true, "Outro II", "UZI", "Outro II", "Uzi");
        is(true, "SENIN UGRUNA", "UZI ve Mavi", "Senin Uğruna", "UZI, Mavi"); is(true, "Ne Varsa Kafada Var (feat. DJ Artz)", "Şehinşah", "Ne Varsa Kafada Var", "Şehinşah, DJ Artz");
        is(true, "Şehinşah - Hiphop Okulu", "Sıfıryerçekim", "Hiphop Okulu", "Şehinşah"); is(true, "Hiphop Okulu - Şehinşah", "Kanal", "Hiphop Okulu", "Şehinşah"); is(false, "Şehinşah - Hiphop Okulu", "Sıfıryerçekim", "Karma", "Şehinşah");
        is(false, "Karma", "Şehinşah", "Karma (Remix)", "Şehinşah"); is(false, "Karma (Slowed)", "Şehinşah", "Karma", "Şehinşah"); is(true, "Karma (Remix)", "Şehinşah", "Karma - Remix", "Şehinşah");
        is(true, "Yakarsa Dünyayı (Live)", "Müslüm Gürses", "Yakarsa Dünyayı", "Müslüm Gürses"); better("Yakarsa Dünyayı", "Müslüm Gürses", "Yakarsa Dünyayı\nMüslüm Gürses", "Yakarsa Dünyayı - Live\nMüslüm Gürses");
        is(true, "Don't Stop Me Now (Remastered 2011)", "Queen", "Don't Stop Me Now - Remastered 2011", "Queen"); is(true, "Bohemian Rhapsody (Official Video)", "Queen Official", "Bohemian Rhapsody - Remastered 2011", "Queen");
        is(false, "Seni Sevdim", "Ayla", "Beni Sevdim", "Ayla"); is(false, "Part 1", "Ayla", "Part 2", "Ayla"); is(false, "Ateş", "Ati", "Ateş", "Atiye"); is(true, "Ateş", "Ati242", "Ateş", "ATİ242");
        is(false, "Intro", "", "Intro", "The xx"); is(true, "Hip Hop Okulu", "Şehinşah", "Hiphop Okulu", "Şehinşah"); is(false, "Kan", "UZI", "Kan", "Uzay"); is(true, "Imagine Dragons - Believer (Official Music Video)", "ImagineDragonsVEVO", "Believer", "Imagine Dragons");
        is(true, "Gül Pembe", "Barış Manço - Topic", "Gülpembe", "Barış Manço"); is(false, "Gülpembe", "Barış Manço", "Gülpembe (Karaoke)", "Barış Manço");
        String fast = "WORTH NOTHING - Fast & Furious: Drift Tape/Phonk Vol 1 (feat. Oliver Tree)", kim = "TWISTED, Oliver Tree ve Fast & Furious: The Fast Saga";
        is(true, fast, kim, "WORTH NOTHING (Fast & Furious: Drift Tape/Phonk Vol 1)", "TWISTED"); is(false, fast, kim, "Life Goes On", "Oliver Tree"); is(false, "Umrumda - Değil", "UZI", "Değil", "UZI");
        all++; if (!new Track(fast, kim, 0).queries().get(1).equals("WORTH NOTHING TWISTED")) { bad++; System.out.println("HATA arama: " + new Track(fast, kim, 0).queries()); }
        System.out.println((all - bad) + "/" + all + " eşleştirme denemesi geçti"); if (bad > 0) System.exit(1);
    }
}
