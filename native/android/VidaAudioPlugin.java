package __PAQUETE__;

import android.content.Context;
import android.content.Intent;
import android.os.Build;

import com.getcapacitor.JSArray;
import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Puente entre la app web (script.js) y la parte nativa de Android:
 *  - alarma de medicinas que suena con la app cerrada
 *  - sirena de emergencia con el volumen al máximo
 * Se registra en MainActivity.java.
 */
@CapacitorPlugin(name = "VidaAudio")
public class VidaAudioPlugin extends Plugin {
    private static VidaAudioPlugin vivo;

    @Override
    public void load() {
        vivo = this;
    }

    @Override
    protected void handleOnDestroy() {
        if (vivo == this) vivo = null;
    }

    /* ── Alarmas de medicinas ── */

    @PluginMethod
    public void programarAlarmas(PluginCall call) {
        JSArray lista = call.getArray("alarmas");
        int n = Alarmas.programar(getContext(), lista != null ? lista : new JSArray());
        JSObject r = new JSObject();
        try {
            r.put("programadas", n);
        } catch (Exception e) {
            // solo es informativo
        }
        call.resolve(r);
    }

    @PluginMethod
    public void cancelarAlarmas(PluginCall call) {
        Alarmas.cancelarTodas(getContext());
        call.resolve();
    }

    /** Programa una alarma de prueba por el mismo camino que las reales (AlarmManager → servicio). */
    @PluginMethod
    public void probarAlarma(PluginCall call) {
        Integer seg = call.getInt("segundos", 5);
        boolean ok = false;
        try {
            JSONObject a = new JSONObject();
            a.put("id", 1999999001);
            a.put("at", System.currentTimeMillis() + Math.max(1, seg) * 1000L);
            a.put("titulo", "Prueba de alarma");
            a.put("texto", "Así sonará cuando sea hora de tu medicina.");
            a.put("meds", new JSONArray());
            a.put("fecha", "");
            ok = Alarmas.poner(getContext(), a);
        } catch (Exception e) {
            ok = false;
        }
        JSObject r = new JSObject();
        try {
            r.put("ok", ok);
        } catch (Exception e) {
            // solo es informativo
        }
        call.resolve(r);
    }

    /* ── Sirena de emergencia ── */

    @PluginMethod
    public void iniciarSirena(PluginCall call) {
        Context c = getContext();
        Intent s = new Intent(c, AlarmaService.class);
        s.setAction(AlarmaService.ACC_SIRENA);
        String t = call.getString("titulo");
        if (t != null) s.putExtra("titulo", t);
        String x = call.getString("texto");
        if (x != null) s.putExtra("texto", x);
        try {
            if (Build.VERSION.SDK_INT >= 26) {
                c.startForegroundService(s);
            } else {
                c.startService(s);
            }
            JSObject r = new JSObject();
            r.put("ok", true);
            call.resolve(r);
        } catch (Exception e) {
            call.reject("No se pudo iniciar la sirena", e);
        }
    }

    /** Silencia lo que esté sonando (alarma o sirena) y devuelve el volumen a como estaba. */
    @PluginMethod
    public void silenciar(PluginCall call) {
        enviar(AlarmaService.ACC_SILENCIAR);
        call.resolve();
    }

    /** "Ya la tomé" desde la pantalla de la app: silencia y deja la confirmación guardada. */
    @PluginMethod
    public void tomada(PluginCall call) {
        enviar(AlarmaService.ACC_TOMADA);
        call.resolve();
    }

    private void enviar(String accion) {
        if (!AlarmaService.sonando) return;
        try {
            Intent s = new Intent(getContext(), AlarmaService.class);
            s.setAction(accion);
            getContext().startService(s);
        } catch (Exception e) {
            // nada que hacer
        }
    }

    /** ¿Está sonando algo ahora? (para mostrar el botón de silenciar al abrir la app) */
    @PluginMethod
    public void estado(PluginCall call) {
        JSObject r = new JSObject();
        try {
            r.put("sonando", AlarmaService.sonando);
            r.put("modo", AlarmaService.modoActual);
            r.put("titulo", AlarmaService.tituloActual);
            r.put("texto", AlarmaService.textoActual);
            r.put("fecha", AlarmaService.fechaActual);
            r.put("meds", arreglo(AlarmaService.medsActuales));
        } catch (Exception e) {
            // se devuelve lo que alcanzó a llenarse
        }
        call.resolve(r);
    }

    /** Medicinas confirmadas con "Ya la tomé" fuera de la app. Se entregan una sola vez. */
    @PluginMethod
    public void confirmaciones(PluginCall call) {
        JSObject r = new JSObject();
        JSONArray lista = Alarmas.tomarConfirmaciones(getContext());
        try {
            r.put("lista", lista);
        } catch (Exception e) {
            // si falla, la lista ya se borró: la app volverá a reprogramar y la persona puede confirmar a mano
        }
        call.resolve(r);
    }

    /**
     * ¿Se compiló la app con el archivo google-services.json de Firebase?
     * Sin él, los avisos push no pueden iniciar: la app web lo consulta para no intentarlo.
     * (El plugin de Google crea el recurso "google_app_id" solo cuando ese archivo existe.)
     */
    @PluginMethod
    public void pushDisponible(PluginCall call) {
        Context ctx = getContext();
        int id = ctx.getResources().getIdentifier("google_app_id", "string", ctx.getPackageName());
        JSObject r = new JSObject();
        try {
            r.put("ok", id != 0);
        } catch (Exception e) {
            // se responde sin el campo: la app lo toma como "no disponible"
        }
        call.resolve(r);
    }

    /* ── Avisos hacia la app web (solo si está abierta) ── */

    private static JSONArray arreglo(String json) {
        try {
            return new JSONArray(json == null ? "[]" : json);
        } catch (Exception e) {
            return new JSONArray();
        }
    }

    static void avisarInicio(String modo, String titulo, String texto, String meds, String fecha) {
        VidaAudioPlugin p = vivo;
        if (p == null) return;
        try {
            JSObject d = new JSObject();
            d.put("modo", modo);
            d.put("titulo", titulo);
            d.put("texto", texto);
            d.put("fecha", fecha);
            d.put("meds", arreglo(meds));
            p.notifyListeners("alarma", d);
        } catch (Exception e) {
            // la app no está lista: no pasa nada
        }
    }

    static void avisarFin(String modo, boolean tomada) {
        VidaAudioPlugin p = vivo;
        if (p == null) return;
        try {
            JSObject d = new JSObject();
            d.put("modo", modo);
            d.put("tomada", tomada);
            p.notifyListeners("alarmaFin", d);
        } catch (Exception e) {
            // la app no está lista: no pasa nada
        }
    }
}
