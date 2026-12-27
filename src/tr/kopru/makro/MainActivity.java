package tr.kopru.makro;

import android.app.*;
import android.content.*;
import android.content.pm.*;
import android.graphics.*;
import android.graphics.drawable.*;
import android.os.*;
import android.view.View;
import android.widget.*;
import java.io.*;
import java.nio.file.Files;

/** Tek ekran: çalan şarkı, aç/kapat, makro sesi, sürüm ve güncelleme. */
public final class MainActivity extends Activity {
    private final Handler h = new Handler(Looper.getMainLooper());
    private TextView state, title, artist, detail, volText, version, news, log; private ImageView cover; private Button update;
    private Switch sw, auto; private SeekBar vol; private File dir; private long coverStamp; private boolean alive;

    private int code; private String name = "";
    private Guncelle.Surum found; private boolean busy; private long checkedAt, sentAt;

    @Override protected void onCreate(Bundle s) {
        super.onCreate(s); setContentView(R.layout.ana);
        if (checkSelfPermission("android.permission.POST_NOTIFICATIONS") != 0) requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 1); // bildirim panelindeki kart
        dir = getExternalFilesDir(null);
        state = findViewById(R.id.durum); title = findViewById(R.id.baslik); artist = findViewById(R.id.sanatci); detail = findViewById(R.id.aciklama); cover = findViewById(R.id.kapak);
        sw = findViewById(R.id.kopru); vol = findViewById(R.id.ses); volText = findViewById(R.id.ses_yazi); log = findViewById(R.id.gunluk);
        version = findViewById(R.id.surum); news = findViewById(R.id.haber); update = findViewById(R.id.guncelle); auto = findViewById(R.id.oto);
        findViewById(R.id.makro).setOnClickListener(x -> { Intent i = getPackageManager().getLaunchIntentForPackage("com.makro_music.app"); if (i != null) startActivity(i); });

        String[] a = read("ayar.txt", "1 0 1").trim().split(" ");
        sw.setChecked(a[0].equals("1")); vol.setProgress(Integer.parseInt(a[1])); auto.setChecked(a.length < 3 || a[2].equals("1")); save();
        sw.setOnCheckedChangeListener((x, on) -> save()); auto.setOnCheckedChangeListener((x, on) -> save());
        vol.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar b, int i, boolean u) { label(); }
            @Override public void onStartTrackingTouch(SeekBar b) { }
            @Override public void onStopTrackingTouch(SeekBar b) { save(); }
        });

        try { PackageInfo p = getPackageManager().getPackageInfo(getPackageName(), 0); code = (int) p.getLongVersionCode(); name = p.versionName; } catch (Exception ignored) { }
        version.setText("Sürüm " + name);
        SharedPreferences m = getSharedPreferences("surum", 0); int before = m.getInt("kod", code); m.edit().putInt("kod", code).apply();
        say(before < code ? "✓ " + name + " sürümüne güncellendi" : "");
        registerReceiver(installer, new IntentFilter(RESULT), RECEIVER_NOT_EXPORTED);
        update.setOnClickListener(x -> { if (found != null) install(); else check(true); });
    }
    @Override protected void onResume() { super.onResume(); refresh.run(); if (found == null && System.currentTimeMillis() - checkedAt > 3_600_000) check(false); }
    @Override protected void onPause() { super.onPause(); h.removeCallbacks(refresh); }

    private final Runnable refresh = new Runnable() { @Override public void run() {
        alive = System.currentTimeMillis() - new File(dir, "durum.txt").lastModified() < 6000;
        String[] d = read("durum.txt", "").split("\n", 3), k = read("kart.txt", "").split("\n", -1);
        boolean on = alive && sw.isChecked(), song = on && k.length > 3 && k[0].equals("goster");
        String t = song ? k[1].replaceFirst("^(▶|❚❚) ", "") : ""; int cut = t.lastIndexOf(" – ");
        state.setText(!alive ? "Motor kapalı" : !on ? "Köprü kapalı" : song ? k[3] : "Hazır"); state.setTextColor(getColor(alive ? R.color.vurgu : R.color.soluk));
        title.setText(song ? cut > 0 ? t.substring(0, cut) : t : !alive ? "Bir kez başlatman gerekiyor" : on ? "Şarkı bekleniyor" : "Şarkılar aktarılmıyor");
        artist.setText(cut > 0 ? t.substring(cut + 3) : ""); artist.setVisibility(cut > 0 ? View.VISIBLE : View.GONE);
        detail.setText(!alive ? "Telefonu bilgisayara bağla ve Baslat.bat dosyasına çift tıkla. Telefon her yeniden başladığında bir kez gerekir. Dosya: makro-kopru.vercel.app"
                : song ? k[2] : on ? "YT Music'te bir şarkı aç, makro'da da çalsın." : "Açınca YT Music'te çalan şarkı makro'da da çalar.");
        log.setText(alive && d.length > 2 ? d[2] : "");
        File c = new File(dir, "kapak.png"); long stamp = song ? c.lastModified() : 0;
        if (stamp != coverStamp) { coverStamp = stamp; Bitmap b = stamp == 0 ? null : BitmapFactory.decodeFile(c.getPath()); if (b == null) cover.setImageResource(R.drawable.kapak_yer); else cover.setImageDrawable(round(b)); }
        String e = read("guncelle.hata", null); if (e != null) { new File(dir, "guncelle.hata").delete(); done("Kurulamadı: " + e); }
        if (sentAt > 0 && SystemClock.elapsedRealtime() - sentAt > 60_000) done("Kurulum yanıt vermedi, yeniden dene");
        h.postDelayed(this, 1000);
    }};
    private Drawable round(Bitmap b) {
        Bitmap o = Bitmap.createBitmap(b.getWidth(), b.getHeight(), Bitmap.Config.ARGB_8888); Paint p = new Paint(Paint.ANTI_ALIAS_FLAG); p.setShader(new BitmapShader(b, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP));
        float r = b.getWidth() * 14f / 76; new Canvas(o).drawRoundRect(0, 0, b.getWidth(), b.getHeight(), r, r, p); return new BitmapDrawable(getResources(), o);
    }

    // ---------- güncelleme ----------
    private void say(String s) { news.setText(s); news.setVisibility(s.isEmpty() ? View.GONE : View.VISIBLE); }
    private void done(String s) { busy = false; sentAt = 0; say(s); button(); }
    private void button() {
        update.setEnabled(!busy); update.setAlpha(busy ? 0.5f : 1); update.setText(found != null ? found.name + " sürümünü indir ve kur" : "Güncellemeleri kontrol et");
        update.setBackgroundResource(found != null ? R.drawable.dugme_dolu : R.drawable.dugme); update.setTextColor(getColor(found != null ? R.color.zemin : R.color.yazi));
    }
    private void check(boolean byUser) {
        if (busy) return; busy = true; button(); if (byUser) say("Denetleniyor…");
        new Thread(() -> {
            Guncelle.Surum s = null; String m;
            try { s = Guncelle.check(); m = s.code > code ? s.name + " hazır" + (s.note.isEmpty() ? "" : "\n" + s.note) : byUser ? "En güncel sürümü kullanıyorsun" : null; }
            catch (Exception e) { m = byUser ? "Denetlenemedi. İnternet bağlantını kontrol edip yeniden dene." : null; }
            Guncelle.Surum f = s; String t = m;
            h.post(() -> { if (f != null) { checkedAt = System.currentTimeMillis(); found = f.code > code ? f : null; } done(t != null ? t : news.getText().toString()); });
        }).start();
    }
    /** Motor çalışıyorsa sormadan kurar; çalışmıyorsa Android'in kurulum penceresi açılır. */
    private void install() {
        if (busy) return; busy = true; button(); say("İndiriliyor…"); Guncelle.Surum s = found; File apk = new File(dir, "guncel.apk");
        new Thread(() -> {
            try {
                int[] last = {-1}; Guncelle.download(s, apk, p -> { if (p != last[0]) { last[0] = p; h.post(() -> say("İndiriliyor… %" + p)); } });
                h.post(() -> say("Kuruluyor…"));
                if (alive) { h.post(() -> sentAt = SystemClock.elapsedRealtime()); new File(dir, "guncelle.iste").createNewFile(); } else ask(apk);
            } catch (Exception e) { h.post(() -> done("İndirilemedi: " + e.getMessage())); }
        }).start();
    }
    private void ask(File apk) throws IOException {
        PackageInstaller pi = getPackageManager().getPackageInstaller();
        PackageInstaller.SessionParams p = new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL); p.setAppPackageName(getPackageName());
        try (PackageInstaller.Session s = pi.openSession(pi.createSession(p))) {
            try (OutputStream o = s.openWrite("apk", 0, apk.length())) { Files.copy(apk.toPath(), o); s.fsync(o); }
            Intent i = new Intent(RESULT).setPackage(getPackageName());
            s.commit(PendingIntent.getBroadcast(this, 3, i, PendingIntent.FLAG_MUTABLE | PendingIntent.FLAG_UPDATE_CURRENT).getIntentSender());
        }
    }
    private static final String RESULT = "tr.kopru.makro.KURULUM";
    /** Android'in kurulum yanıtı; dışarıdan gönderilemez. */
    private final BroadcastReceiver installer = new BroadcastReceiver() { @Override public void onReceive(Context c, Intent i) {
        int r = i.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
        if (r == PackageInstaller.STATUS_PENDING_USER_ACTION) { done("Kurulumu onayla"); startActivity(i.getParcelableExtra(Intent.EXTRA_INTENT, Intent.class)); }
        else if (r != PackageInstaller.STATUS_SUCCESS) done(r == PackageInstaller.STATUS_FAILURE_ABORTED ? "Kurulumdan vazgeçildi" : "Kurulamadı: " + i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE));
    }};
    @Override protected void onDestroy() { super.onDestroy(); unregisterReceiver(installer); }

    private void label() { volText.setText("makro sesi: " + (vol.getProgress() == 0 ? "sessiz" : "%" + vol.getProgress())); }
    private void save() { label(); try { Files.write(new File(dir, "ayar.txt").toPath(), ((sw.isChecked() ? "1 " : "0 ") + vol.getProgress() + (auto.isChecked() ? " 1" : " 0")).getBytes()); } catch (Exception ignored) { } }
    private String read(String n, String def) { try { return new String(Files.readAllBytes(new File(dir, n).toPath())); } catch (Exception e) { return def; } }
}
