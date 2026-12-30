package tr.kopru.makro;

import android.app.PendingIntent;
import android.content.Intent;
import android.os.Build;
import android.service.quicksettings.*;

/** Hızlı ayarlar kutusu: köprüyü bildirim panelinden aç, kapat. Motor çalışmıyorsa uygulamayı açar. */
public final class Kutu extends TileService {
    @Override public void onStartListening() { show(); }
    @Override public void onClick() {
        if (!Ayar.alive(this)) {
            Intent i = new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            if (Build.VERSION.SDK_INT >= 34) startActivityAndCollapse(PendingIntent.getActivity(this, 4, i, PendingIntent.FLAG_IMMUTABLE)); else old(i);
            return;
        }
        Ayar a = new Ayar(this); a.on = !a.on; a.save(); show();
    }
    @SuppressWarnings("deprecation") private void old(Intent i) { startActivityAndCollapse(i); } // Android 13
    private void show() {
        Tile t = getQsTile(); if (t == null) return; boolean alive = Ayar.alive(this), on = new Ayar(this).on;
        t.setState(alive && on ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE); t.setSubtitle(!alive ? "Çalışmıyor" : on ? "Açık" : "Kapalı"); t.updateTile();
    }
}
