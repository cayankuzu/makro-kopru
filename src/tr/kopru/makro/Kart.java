package tr.kopru.makro;

import android.app.*;
import android.content.*;
import android.graphics.*;
import android.view.View;
import android.widget.RemoteViews;
import java.io.File;
import java.nio.file.Files;

/** Bildirim panelindeki makro kartı. Yalnız motor (adb kabuğu) çağırabilir; bilgiyi dosyadan okur. Yeni sürüm haberini de o gösterir. */
public final class Kart extends BroadcastReceiver {
    private static int id(Context c, String type, String name) { return c.getResources().getIdentifier(name, type, c.getPackageName()); }
    private static RemoteViews view(Context c, String layout, String[] d, int pos, int dur) {
        RemoteViews v = new RemoteViews(c.getPackageName(), id(c, "layout", layout));
        v.setTextViewText(id(c, "id", "baslik"), d[1]); v.setTextViewText(id(c, "id", "eslesme"), d[2]); v.setTextViewText(id(c, "id", "durum"), d[3]);
        v.setProgressBar(id(c, "id", "cubuk"), Math.max(1, dur), Math.min(pos, dur), false); v.setViewVisibility(id(c, "id", "cubuk"), dur > 0 ? View.VISIBLE : View.INVISIBLE);
        return v;
    }
    private static void update(Context c, NotificationManager nm, String version) {
        nm.createNotificationChannel(new NotificationChannel("surum", "Yeni sürüm", NotificationManager.IMPORTANCE_DEFAULT));
        nm.notify(2, new Notification.Builder(c, "surum").setSmallIcon(R.drawable.ic_kart).setColor(0xFF2AD4C4).setAutoCancel(true)
                .setContentTitle("Makro Köprü " + version + " hazır").setContentText("Güncellemek için dokun")
                .setContentIntent(PendingIntent.getActivity(c, 2, new Intent(c, MainActivity.class), PendingIntent.FLAG_IMMUTABLE)).build());
    }
    @Override public void onReceive(Context c, Intent in) {
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        if (in.hasExtra("yeni")) { update(c, nm, in.getStringExtra("yeni")); return; }
        nm.cancel(Acilis.ID); // motor çalışıyor
        try {
            File dir = c.getExternalFilesDir(null);
            String[] d = new String(Files.readAllBytes(new File(dir, "kart.txt").toPath())).split("\n", -1);
            if (d[0].equals("kapat")) { nm.cancel(1); return; }
            NotificationChannel ch = new NotificationChannel("makro", "makro'da çalan", NotificationManager.IMPORTANCE_LOW); ch.setShowBadge(false);
            nm.createNotificationChannel(ch);
            int pos = Integer.parseInt(d[4]), dur = Integer.parseInt(d[5]);
            Notification.Builder b = new Notification.Builder(c, "makro").setSmallIcon(id(c, "drawable", "ic_kart")).setColor(0xFFE0405E)
                    .setContentTitle(d[1]).setContentText(d[2]).setOnlyAlertOnce(true).setOngoing(true).setShowWhen(false)
                    .setCategory(Notification.CATEGORY_STATUS).setTimeoutAfter(150_000);
            b.setStyle(new Notification.DecoratedCustomViewStyle()).setCustomContentView(view(c, "kart", d, pos, dur)).setCustomBigContentView(view(c, "kart_genis", d, pos, dur));
            File art = new File(dir, "kapak.png"); BitmapFactory.Options half = new BitmapFactory.Options(); half.inSampleSize = 2; Bitmap k = art.exists() ? BitmapFactory.decodeFile(art.getPath(), half) : null; if (k != null) b.setLargeIcon(k);
            Intent i = c.getPackageManager().getLaunchIntentForPackage("com.makro_music.app");
            if (i != null) b.setContentIntent(PendingIntent.getActivity(c, 0, i, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT));
            nm.notify(1, b.build());
        } catch (Exception e) { nm.cancel(1); }
    }
}
