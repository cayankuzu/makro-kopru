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

/** Tek ekran: çalan şarkı ya da başlatma adımları, ayarlar, sürüm. */
public final class MainActivity extends Activity {
    private static final String SITE = "https://makro-kopru.vercel.app";
    private final Handler h = new Handler(Looper.getMainLooper());
    private TextView state, title, artist, detail, volText, volNote, version, news, log, logToggle; private ImageView cover; private Button update, sync; private ProgressBar bar;
    private View playing, setup, fresh, tile, tileLine; private Switch sw, auto, sleepy; private SeekBar vol; private File dir; private long coverStamp; private boolean alive;

    private int code; private String name = "";
    private Guncelle.Surum found; private boolean busy; private long checkedAt, sentAt, syncedAt;

    @Override protected void onCreate(Bundle s) {
        super.onCreate(s); setContentView(R.layout.ana);
        if (checkSelfPermission("android.permission.POST_NOTIFICATIONS") != 0) requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 1); // bildirim panelindeki kart
        dir = getExternalFilesDir(null);
        state = findViewById(R.id.durum); title = findViewById(R.id.baslik); artist = findViewById(R.id.sanatci); detail = findViewById(R.id.aciklama); cover = findViewById(R.id.kapak); bar = findViewById(R.id.cubuk);
        playing = findViewById(R.id.calan); setup = findViewById(R.id.baslat); fresh = findViewById(R.id.yeni); sync = findViewById(R.id.esitle);
        sw = findViewById(R.id.kopru); vol = findViewById(R.id.ses); volText = findViewById(R.id.ses_yazi); volNote = findViewById(R.id.ses_not); log = findViewById(R.id.gunluk); logToggle = findViewById(R.id.olaylar);
        version = findViewById(R.id.surum); news = findViewById(R.id.haber); update = findViewById(R.id.guncelle); auto = findViewById(R.id.oto); sleepy = findViewById(R.id.dinlen); tile = findViewById(R.id.kutu); tileLine = findViewById(R.id.kutu_cizgi);

        findViewById(R.id.makro).setOnClickListener(x -> { Intent i = getPackageManager().getLaunchIntentForPackage("com.makro_music.app"); if (i != null) startActivity(i); else toast("makromusic bu telefonda kurulu değil"); });
        sync.setOnClickListener(x -> { try { new File(dir, "esitle.iste").createNewFile(); syncedAt = SystemClock.elapsedRealtime(); draw(); } catch (IOException e) { toast("Olmadı, yeniden dene"); } });
        findViewById(R.id.paylas).setOnClickListener(x -> startActivity(Intent.createChooser(new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, "Makro Köprü: " + SITE), null)));
        logToggle.setOnClickListener(x -> { boolean open = log.getVisibility() != View.VISIBLE; log.setVisibility(open ? View.VISIBLE : View.GONE); logToggle.setText(open ? "Son olayları gizle" : "Son olayları göster"); });

        Ayar a = new Ayar(this); sw.setChecked(a.on); vol.setProgress(a.volume); auto.setChecked(a.auto); sleepy.setChecked(a.sleepy); save();
        row(R.id.kopru_satir, sw); row(R.id.oto_satir, auto); row(R.id.dinlen_satir, sleepy);
        vol.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar b, int i, boolean u) { label(); }
            @Override public void onStartTrackingTouch(SeekBar b) { }
            @Override public void onStopTrackingTouch(SeekBar b) { save(); }
        });
        SharedPreferences m = getSharedPreferences("surum", 0); tiled(m.getBoolean("kutu", false));
        tile.setOnClickListener(x -> getSystemService(StatusBarManager.class).requestAddTileService(new ComponentName(this, Kutu.class), getString(R.string.app_name), Icon.createWithResource(this, R.drawable.ic_kart), getMainExecutor(),
                r -> { if (r == StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED || r == StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED) { m.edit().putBoolean("kutu", true).apply(); tiled(true); } }));

        try { PackageInfo p = getPackageManager().getPackageInfo(getPackageName(), 0); code = (int) p.getLongVersionCode(); name = p.versionName; } catch (Exception ignored) { }
        int before = m.getInt("kod", code); m.edit().putInt("kod", code).apply();
        footer(before < code ? "güncellendi ✓" : "güncellemeleri kontrol et"); version.setOnClickListener(x -> check(true)); update.setOnClickListener(x -> install());
        registerReceiver(installer, new IntentFilter(RESULT), RECEIVER_NOT_EXPORTED);
    }
    private void row(int id, Switch s) { findViewById(id).setOnClickListener(x -> s.toggle()); s.setOnCheckedChangeListener((x, on) -> { save(); draw(); }); }
    private void tiled(boolean done) { tile.setVisibility(done ? View.GONE : View.VISIBLE); tileLine.setVisibility(done ? View.GONE : View.VISIBLE); }
    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_SHORT).show(); }
    @Override protected void onResume() {
        super.onResume(); Ayar a = new Ayar(this); if (a.on != sw.isChecked()) sw.setChecked(a.on); // hızlı ayarlardan değişmiş olabilir
        refresh.run(); if (found == null && System.currentTimeMillis() - checkedAt > 3_600_000) check(false);
    }
    @Override protected void onPause() { super.onPause(); h.removeCallbacks(refresh); }

    private final Runnable refresh = new Runnable() { @Override public void run() { h.removeCallbacks(this); draw(); h.postDelayed(this, 1000); } };
    /** Motorun bıraktığı dosyaları ekrana yansıt. */
    private void draw() {
        alive = Ayar.alive(this);
        String[] d = read("durum.txt", "").split("\n", 3), k = read("kart.txt", "").split("\n", -1);
        boolean on = alive && sw.isChecked(), song = on && k.length > 5 && k[0].equals("goster"), plays = song && k[1].startsWith("▶");
        String t = song ? k[1].replaceFirst("^(▶|❚❚) ", "") : "", st = song ? k[3] : ""; int cut = t.lastIndexOf(" – ");
        boolean asked = syncedAt > 0 && SystemClock.elapsedRealtime() - syncedAt < 4000;
        state.setText(!alive ? "Çalışmıyor" : !on ? "Kapalı" : !song ? "Hazır" : asked ? "Eşitleniyor" : plays ? "Birlikte çalıyor" : st);
        state.setTextColor(getColor(!on ? R.color.soluk : !song || plays ? R.color.vurgu : st.equals("Duraklatıldı") || st.equals("Dinleniyor") ? R.color.soluk : R.color.dikkat));
        playing.setVisibility(alive ? View.VISIBLE : View.GONE); setup.setVisibility(alive ? View.GONE : View.VISIBLE);
        title.setText(song ? cut > 0 ? t.substring(0, cut) : t : on ? "Şarkı bekleniyor" : "Köprü kapalı");
        artist.setText(cut > 0 ? t.substring(cut + 3) : ""); artist.setVisibility(cut > 0 ? View.VISIBLE : View.GONE);
        detail.setText(song ? k[2] : on ? "YT Music'te bir şarkı aç, makro'da da çalsın" : "Aşağıdan açınca şarkılar makro'da da çalar");
        long pos = song ? num(k[4]) : 0, dur = song ? num(k[5]) : 0; if (plays) pos += Math.max(0, System.currentTimeMillis() - new File(dir, "kart.txt").lastModified());
        bar.setVisibility(dur > 0 ? View.VISIBLE : View.GONE); if (dur > 0) bar.setProgress((int) Math.min(1000, pos * 1000 / dur));
        sync.setVisibility(song && !st.equals("Duraklatıldı") && !st.equals("Dinleniyor") ? View.VISIBLE : View.GONE); sync.setEnabled(!asked); sync.setAlpha(asked ? 0.5f : 1);
        log.setText(alive && d.length > 2 ? d[2] : "Henüz bir şey yok");
        File c = new File(dir, "kapak.png"); long stamp = song ? c.lastModified() : 0;
        if (stamp != coverStamp) { coverStamp = stamp; Bitmap b = stamp == 0 ? null : BitmapFactory.decodeFile(c.getPath()); if (b == null) cover.setImageResource(R.drawable.kapak_yer); else cover.setImageDrawable(round(b)); }
        String e = read("guncelle.hata", null); if (e != null) { new File(dir, "guncelle.hata").delete(); done("Kurulamadı: " + e); }
        if (sentAt > 0 && SystemClock.elapsedRealtime() - sentAt > 60_000) done("Kurulum yanıt vermedi, yeniden dene");
    }
    private static long num(String s) { try { return Long.parseLong(s.trim()); } catch (Exception e) { return 0; } }
    private Drawable round(Bitmap b) {
        Bitmap o = Bitmap.createBitmap(b.getWidth(), b.getHeight(), Bitmap.Config.ARGB_8888); Paint p = new Paint(Paint.ANTI_ALIAS_FLAG); p.setShader(new BitmapShader(b, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP));
        float r = b.getWidth() * 20f / 196; new Canvas(o).drawRoundRect(0, 0, b.getWidth(), b.getHeight(), r, r, p); return new BitmapDrawable(getResources(), o);
    }

    // ---------- güncelleme ----------
    /** Yeni sürüm varsa yukarıdaki kartta, yoksa alttaki sürüm satırında söyle. */
    private void say(String s) { if (found != null) { news.setText(s); fresh.setVisibility(View.VISIBLE); } else { fresh.setVisibility(View.GONE); footer(s); } }
    private void footer(String s) { version.setText("Sürüm " + name + (s.isEmpty() ? "" : " · " + s)); }
    private void done(String s) { busy = false; sentAt = 0; say(s); button(); }
    private void button() {
        update.setEnabled(!busy); update.setAlpha(busy ? 0.5f : 1);
    }
    private void check(boolean byUser) {
        if (busy) return; busy = true; button(); if (byUser) say("denetleniyor…");
        new Thread(() -> {
            Guncelle.Surum s = null; String m;
            try { s = Guncelle.check(); m = s.code > code ? s.name + " sürümü hazır" + (s.note.isEmpty() ? "" : "\n" + s.note) : byUser ? "güncel ✓" : null; }
            catch (Exception e) { m = byUser ? "denetlenemedi, internetini kontrol et" : null; }
            Guncelle.Surum f = s; String t = m;
            h.post(() -> { if (f != null) { checkedAt = System.currentTimeMillis(); found = f.code > code ? f : null; } if (t != null) done(t); else { busy = false; button(); } });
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

    private void label() { int v = vol.getProgress(); volText.setText(v == 0 ? "Sessiz" : "%" + v); volNote.setText(v == 0 ? "Yalnız YT Music'i duyarsın, eşleşme sürer" : "İki uygulamayı birden duyarsın. Tek ses için sıfıra getir"); }
    private void save() { label(); Ayar a = new Ayar(this); a.on = sw.isChecked(); a.volume = vol.getProgress(); a.auto = auto.isChecked(); a.sleepy = sleepy.isChecked(); a.save(); }
    private String read(String n, String def) { try { return new String(Files.readAllBytes(new File(dir, n).toPath())); } catch (Exception e) { return def; } }
}
