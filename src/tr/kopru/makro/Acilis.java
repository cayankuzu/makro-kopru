package tr.kopru.makro;

import android.app.*;
import android.content.*;

/** Telefon yeniden başlayınca motor kapanır. Kullanıcı bunu makro susunca değil, hemen öğrensin. */
public final class Acilis extends BroadcastReceiver {
    static final int ID = 3;
    @Override public void onReceive(Context c, Intent in) {
        if (!Intent.ACTION_BOOT_COMPLETED.equals(in.getAction()) || !new Ayar(c).on) return;
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel("acilis", "Köprü kapalı", NotificationManager.IMPORTANCE_DEFAULT));
        nm.notify(ID, new Notification.Builder(c, "acilis").setSmallIcon(R.drawable.ic_kart).setColor(0xFF2AD4C4).setAutoCancel(true)
                .setContentTitle("Köprü çalışmıyor").setContentText("Telefon yeniden başladı. Nasıl başlatacağını görmek için dokun")
                .setContentIntent(PendingIntent.getActivity(c, ID, new Intent(c, MainActivity.class), PendingIntent.FLAG_IMMUTABLE)).build());
    }
}
