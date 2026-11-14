package __PAQUETE__;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Programa y recuerda las alarmas de medicinas.
 * Usa AlarmManager.setAlarmClock: Android la respeta aunque el teléfono esté dormido o en ahorro de batería,
 * y la app puede estar cerrada. La lista se guarda en el teléfono para volver a programarla al reiniciar.
 */
final class Alarmas {
    static final String PREFS = "vidamayor_alarmas";
    static final String K_LISTA = "lista";
    static final String K_CONFIRMADAS = "confirmadas";
    static final String ACCION_DISPARAR = "__PAQUETE__.ALARMA";
    static final int MAX = 120;

    private Alarmas() {}

    static SharedPreferences prefs(Context c) {
        return c.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private static Intent intentoBase(Context c, int id) {
        Intent i = new Intent(c, AlarmaReceiver.class);
        i.setAction(ACCION_DISPARAR);
        i.setData(Uri.parse("vidamayor://alarma/" + id));
        return i;
    }

    private static PendingIntent disparo(Context c, JSONObject a) {
        int id = a.optInt("id");
        Intent i = intentoBase(c, id);
        i.putExtra("id", id);
        i.putExtra("titulo", a.optString("titulo", ""));
        i.putExtra("texto", a.optString("texto", ""));
        JSONArray meds = a.optJSONArray("meds");
        i.putExtra("meds", meds != null ? meds.toString() : "[]");
        i.putExtra("fecha", a.optString("fecha", ""));
        return PendingIntent.getBroadcast(c, id, i, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    private static PendingIntent existente(Context c, int id) {
        return PendingIntent.getBroadcast(c, id, intentoBase(c, id), PendingIntent.FLAG_NO_CREATE | PendingIntent.FLAG_IMMUTABLE);
    }

    /** Pone una alarma en el sistema (sin guardarla en la lista). Devuelve false si no se pudo. */
    static boolean poner(Context c, JSONObject a) {
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return false;
        long at = a.optLong("at", 0);
        PendingIntent pi = disparo(c, a);
        try {
            // Al tocar el reloj de la barra de estado se abre la app
            PendingIntent mostrar = PendingIntent.getActivity(c, 0, new Intent(c, MainActivity.class),
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            am.setAlarmClock(new AlarmManager.AlarmClockInfo(at, mostrar), pi);
            return true;
        } catch (SecurityException e) {
            // Sin permiso de alarmas exactas: mejor una alarma "casi puntual" que ninguna
            try {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi);
                return true;
            } catch (Exception e2) {
                return false;
            }
        } catch (Exception e) {
            return false;
        }
    }

    /** Reemplaza TODAS las alarmas por la lista nueva. Devuelve cuántas quedaron programadas. */
    static int programar(Context c, JSONArray lista) {
        cancelarTodas(c);
        JSONArray guardar = new JSONArray();
        long ahora = System.currentTimeMillis();
        for (int i = 0; i < lista.length() && guardar.length() < MAX; i++) {
            JSONObject a = lista.optJSONObject(i);
            if (a == null || a.optLong("at", 0) <= ahora) continue;
            if (poner(c, a)) guardar.put(a);
        }
        prefs(c).edit().putString(K_LISTA, guardar.toString()).apply();
        return guardar.length();
    }

    static void cancelarTodas(Context c) {
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        JSONArray l = leerLista(c);
        for (int i = 0; i < l.length(); i++) {
            JSONObject a = l.optJSONObject(i);
            if (a == null) continue;
            PendingIntent pi = existente(c, a.optInt("id"));
            if (pi != null) {
                if (am != null) am.cancel(pi);
                pi.cancel();
            }
        }
        prefs(c).edit().remove(K_LISTA).apply();
    }

    /** Después de reiniciar el teléfono o actualizar la app: vuelve a poner las alarmas que faltan. */
    static void reprogramar(Context c) {
        JSONArray l = leerLista(c);
        JSONArray resto = new JSONArray();
        long ahora = System.currentTimeMillis();
        for (int i = 0; i < l.length(); i++) {
            JSONObject a = l.optJSONObject(i);
            if (a == null || a.optLong("at", 0) <= ahora) continue;
            if (poner(c, a)) resto.put(a);
        }
        prefs(c).edit().putString(K_LISTA, resto.toString()).apply();
    }

    /** Ya sonó: sale de la lista. */
    static void quitar(Context c, int id) {
        JSONArray l = leerLista(c);
        JSONArray resto = new JSONArray();
        for (int i = 0; i < l.length(); i++) {
            JSONObject a = l.optJSONObject(i);
            if (a != null && a.optInt("id") != id) resto.put(a);
        }
        prefs(c).edit().putString(K_LISTA, resto.toString()).apply();
    }

    private static JSONArray leerLista(Context c) {
        try {
            return new JSONArray(prefs(c).getString(K_LISTA, "[]"));
        } catch (JSONException e) {
            return new JSONArray();
        }
    }

    /** "Ya la tomé" tocado desde la notificación o la pantalla de alarma: la app lo registra cuando se abre. */
    static void guardarConfirmacion(Context c, String fecha, String medsJson) {
        if (fecha == null || fecha.length() == 0) return;
        try {
            JSONArray meds = new JSONArray(medsJson == null ? "[]" : medsJson);
            if (meds.length() == 0) return;
            JSONArray todas = new JSONArray(prefs(c).getString(K_CONFIRMADAS, "[]"));
            JSONObject o = new JSONObject();
            o.put("fecha", fecha);
            o.put("meds", meds);
            o.put("hora", new SimpleDateFormat("HH:mm", Locale.US).format(new Date()));
            todas.put(o);
            prefs(c).edit().putString(K_CONFIRMADAS, todas.toString()).apply();
        } catch (JSONException e) {
            // datos raros: se ignoran
        }
    }

    /** Entrega las confirmaciones guardadas y las borra. */
    static JSONArray tomarConfirmaciones(Context c) {
        JSONArray todas;
        try {
            todas = new JSONArray(prefs(c).getString(K_CONFIRMADAS, "[]"));
        } catch (JSONException e) {
            todas = new JSONArray();
        }
        prefs(c).edit().remove(K_CONFIRMADAS).apply();
        return todas;
    }
}
