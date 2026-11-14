package __PAQUETE__;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.Bundle;

/** Lo despierta Android a la hora de cada alarma de medicina, aunque la app esté cerrada. */
public class AlarmaReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context c, Intent in) {
        if (in == null || !Alarmas.ACCION_DISPARAR.equals(in.getAction())) return;
        Alarmas.quitar(c, in.getIntExtra("id", 0));
        Intent s = new Intent(c, AlarmaService.class);
        s.setAction(AlarmaService.ACC_MEDICINA);
        Bundle extras = in.getExtras();
        if (extras != null) s.putExtras(extras);
        try {
            if (Build.VERSION.SDK_INT >= 26) {
                c.startForegroundService(s);
            } else {
                c.startService(s);
            }
        } catch (Exception e) {
            // Android no dejó abrir el servicio: al menos un aviso con sonido de alarma
            String titulo = in.getStringExtra("titulo");
            String texto = in.getStringExtra("texto");
            AlarmaService.notificarAviso(c, titulo != null && titulo.length() > 0 ? titulo : "Hora de tomar tu medicina",
                    texto != null && texto.length() > 0 ? texto : "Abre VidaMayor.");
        }
    }
}
