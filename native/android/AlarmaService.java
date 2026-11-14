package __PAQUETE__;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.content.res.AssetFileDescriptor;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.media.RingtoneManager;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.util.SparseIntArray;

import androidx.core.app.NotificationCompat;

/**
 * Hace sonar la alarma de medicinas y la sirena de emergencia.
 * Es un servicio en primer plano: sigue sonando aunque la app esté cerrada o la pantalla bloqueada.
 * El sonido sale por el canal de ALARMA del teléfono (suena aunque el timbre esté en silencio)
 * y se sube el volumen de ese canal (y el multimedia, en la sirena) mientras suena.
 */
public class AlarmaService extends Service {
    static final String ACC_MEDICINA = "__PAQUETE__.INICIAR_MEDICINA";
    static final String ACC_SIRENA = "__PAQUETE__.INICIAR_SIRENA";
    static final String ACC_SILENCIAR = "__PAQUETE__.SILENCIAR";
    static final String ACC_TOMADA = "__PAQUETE__.TOMADA";
    static final String ACC_FIN = "__PAQUETE__.ALARMA_FIN";

    static final String MODO_MEDICINA = "medicina";
    static final String MODO_SIRENA = "sirena";

    static final String CANAL_ALARMA = "vm_alarma_medicina";
    static final String CANAL_SIRENA = "vm_sirena_emergencia";
    static final String CANAL_AVISO = "vm_alarma_aviso";

    private static final int ID_PRIMER_PLANO = 7001;
    private static final long TIEMPO_MEDICINA = 90L * 1000L;       // la alarma de medicina suena 1 min 30 s
    private static final long TIEMPO_SIRENA = 5L * 60L * 1000L;    // la sirena suena como máximo 5 minutos

    // Estado visible para el resto de la app (todo corre en el mismo proceso)
    static volatile boolean sonando = false;
    static volatile String modoActual = "";
    static volatile String tituloActual = "";
    static volatile String textoActual = "";
    static volatile String medsActuales = "[]";
    static volatile String fechaActual = "";

    private MediaPlayer mp;
    private Vibrator vibrador;
    private PowerManager.WakeLock wl;
    private AudioFocusRequest foco;
    private final SparseIntArray previo = new SparseIntArray();
    private final SparseIntArray fijado = new SparseIntArray();
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable alTiempo = new Runnable() {
        @Override
        public void run() {
            detener(true, false);
        }
    };

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public int onStartCommand(Intent in, int flags, int startId) {
        String acc = in != null ? in.getAction() : null;
        if (acc == null) {
            stopSelf();
            return START_NOT_STICKY;
        }
        if (ACC_MEDICINA.equals(acc)) {
            iniciar(MODO_MEDICINA, in);
        } else if (ACC_SIRENA.equals(acc)) {
            iniciar(MODO_SIRENA, in);
        } else if (ACC_TOMADA.equals(acc)) {
            if (sonando) Alarmas.guardarConfirmacion(this, fechaActual, medsActuales);
            detener(false, true);
        } else if (ACC_SILENCIAR.equals(acc)) {
            detener(false, false);
        } else {
            stopSelf();
        }
        return START_NOT_STICKY;
    }

    @Override
    public void onDestroy() {
        liberarSonido();
        sonando = false;
        super.onDestroy();
    }

    /* ───────────── Iniciar ───────────── */

    private static String extra(Intent in, String clave, String porDefecto) {
        String v = in != null ? in.getStringExtra(clave) : null;
        return (v == null || v.length() == 0) ? porDefecto : v;
    }

    private void iniciar(String modo, Intent in) {
        boolean sirena = MODO_SIRENA.equals(modo);
        String titulo = extra(in, "titulo", sirena ? "¡Emergencia! Sirena activada" : "Hora de tomar tu medicina");
        String texto = extra(in, "texto", sirena ? "Toca para abrir VidaMayor. Aquí puedes detener la sirena." : "Toca para abrir VidaMayor.");
        crearCanales(this);

        if (sonando && MODO_SIRENA.equals(modoActual) && !sirena) {
            // La sirena de emergencia manda: la medicina queda como un aviso normal
            arrancarPrimerPlano(armarNotificacion(MODO_SIRENA, tituloActual, textoActual), tituloActual, textoActual);
            notificarAviso(this, titulo, texto);
            return;
        }

        arrancarPrimerPlano(armarNotificacion(modo, titulo, texto), titulo, texto);   // lo antes posible: Android lo exige en 5 s
        liberarSonido();
        modoActual = modo;
        tituloActual = titulo;
        textoActual = texto;
        medsActuales = extra(in, "meds", "[]");
        fechaActual = extra(in, "fecha", "");
        sonando = true;

        pedirWakeLock();
        subirVolumen(sirena);
        pedirFoco();
        reproducir(modo);
        vibrar();

        handler.removeCallbacks(alTiempo);
        handler.postDelayed(alTiempo, sirena ? TIEMPO_SIRENA : TIEMPO_MEDICINA);
        VidaAudioPlugin.avisarInicio(modo, titulo, texto, medsActuales, fechaActual);
    }

    private void arrancarPrimerPlano(Notification n, String titulo, String texto) {
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(ID_PRIMER_PLANO, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
            } else {
                startForeground(ID_PRIMER_PLANO, n);
            }
        } catch (Exception e) {
            // Android no dejó usar el primer plano: se avisa con una notificación normal y se intenta sonar igual
            notificarAviso(this, titulo, texto);
        }
    }

    private PendingIntent abrirApp() {
        Intent i = new Intent(this, MainActivity.class);
        i.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        return PendingIntent.getActivity(this, 1, i, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    private PendingIntent pantallaAlarma(String modo, String titulo, String texto) {
        Intent i = new Intent(this, AlarmaActivity.class);
        i.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        i.putExtra("modo", modo);
        i.putExtra("titulo", titulo);
        i.putExtra("texto", texto);
        return PendingIntent.getActivity(this, 2, i, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    private PendingIntent accion(String accion, int codigo) {
        Intent i = new Intent(this, AlarmaService.class);
        i.setAction(accion);
        return PendingIntent.getService(this, codigo, i, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    static int iconoPequeno(Context c) {
        int id = c.getResources().getIdentifier("ic_stat_vidamayor", "drawable", c.getPackageName());
        return id != 0 ? id : android.R.drawable.ic_lock_idle_alarm;
    }

    private Notification armarNotificacion(String modo, String titulo, String texto) {
        boolean sirena = MODO_SIRENA.equals(modo);
        NotificationCompat.Builder b = new NotificationCompat.Builder(this, sirena ? CANAL_SIRENA : CANAL_ALARMA)
                .setSmallIcon(iconoPequeno(this))
                .setContentTitle(titulo)
                .setContentText(texto)
                .setStyle(new NotificationCompat.BigTextStyle().bigText(texto))
                .setPriority(NotificationCompat.PRIORITY_MAX)
                .setCategory(NotificationCompat.CATEGORY_ALARM)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .setColor(sirena ? 0xFFC62828 : 0xFF2E7D74)
                .setOngoing(true)
                .setAutoCancel(false)
                .setOnlyAlertOnce(true)
                .setContentIntent(abrirApp())
                .setFullScreenIntent(pantallaAlarma(modo, titulo, texto), true)
                .addAction(0, sirena ? "Detener sirena" : "Silenciar", accion(ACC_SILENCIAR, 11));
        if (!sirena) b.addAction(0, "Ya la tomé", accion(ACC_TOMADA, 12));
        return b.build();
    }

    /* ───────────── Canales y avisos ───────────── */

    static void crearCanales(Context ctx) {
        if (Build.VERSION.SDK_INT < 26) return;
        NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;
        // El sonido lo reproduce el servicio (en bucle); estos dos canales solo muestran la notificación
        NotificationChannel a = new NotificationChannel(CANAL_ALARMA, "Alarma de medicinas", NotificationManager.IMPORTANCE_HIGH);
        a.setDescription("Suena como despertador cuando es hora de tomar una medicina");
        a.setSound(null, null);
        a.enableVibration(false);
        a.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
        nm.createNotificationChannel(a);

        NotificationChannel s = new NotificationChannel(CANAL_SIRENA, "Sirena de emergencia", NotificationManager.IMPORTANCE_HIGH);
        s.setDescription("Se muestra mientras suena la sirena de emergencia");
        s.setSound(null, null);
        s.enableVibration(false);
        s.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
        nm.createNotificationChannel(s);

        // Respaldo: aviso normal con sonido de alarma (si Android no deja usar el servicio)
        NotificationChannel r = new NotificationChannel(CANAL_AVISO, "Avisos de medicinas", NotificationManager.IMPORTANCE_HIGH);
        r.setDescription("Aviso con sonido de alarma");
        int res = ctx.getResources().getIdentifier("vm_alarma_medicina", "raw", ctx.getPackageName());
        if (res != 0) {
            r.setSound(Uri.parse("android.resource://" + ctx.getPackageName() + "/" + res),
                    new AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ALARM)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .build());
        }
        r.enableVibration(true);
        r.setVibrationPattern(new long[]{0, 600, 300, 600, 300, 600});
        r.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
        nm.createNotificationChannel(r);
    }

    /** Notificación normal con sonido de alarma. Se usa cuando no se puede abrir el servicio. */
    static void notificarAviso(Context ctx, String titulo, String texto) {
        try {
            crearCanales(ctx);
            NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) return;
            Intent abrir = new Intent(ctx, MainActivity.class);
            abrir.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            PendingIntent pi = PendingIntent.getActivity(ctx, 3, abrir, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            Notification n = new NotificationCompat.Builder(ctx, CANAL_AVISO)
                    .setSmallIcon(iconoPequeno(ctx))
                    .setContentTitle(titulo)
                    .setContentText(texto)
                    .setStyle(new NotificationCompat.BigTextStyle().bigText(texto))
                    .setPriority(NotificationCompat.PRIORITY_MAX)
                    .setCategory(NotificationCompat.CATEGORY_ALARM)
                    .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                    .setColor(0xFF2E7D74)
                    .setAutoCancel(true)
                    .setContentIntent(pi)
                    .setDefaults(Notification.DEFAULT_VIBRATE)
                    .build();
            nm.notify((int) (System.currentTimeMillis() / 1000L), n);
        } catch (Exception e) {
            // sin permiso de notificaciones: no hay nada más que hacer
        }
    }

    /* ───────────── Sonido, volumen y vibración ───────────── */

    private static AudioAttributes atributosAlarma() {
        return new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ALARM)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build();
    }

    private MediaPlayer preparar(boolean propio, int res) throws Exception {
        MediaPlayer m = new MediaPlayer();
        try {
            m.setAudioAttributes(atributosAlarma());
            if (propio) {
                AssetFileDescriptor afd = getResources().openRawResourceFd(res);
                try {
                    m.setDataSource(afd.getFileDescriptor(), afd.getStartOffset(), afd.getLength());
                } finally {
                    afd.close();
                }
            } else {
                m.setDataSource(this, RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM));
            }
            m.setLooping(true);
            m.setVolume(1f, 1f);
            m.prepare();
            return m;
        } catch (Exception e) {
            m.release();
            throw e;
        }
    }

    private void reproducir(String modo) {
        String nombre = MODO_SIRENA.equals(modo) ? "vm_sirena" : "vm_alarma_medicina";
        int res = getResources().getIdentifier(nombre, "raw", getPackageName());
        MediaPlayer m = null;
        if (res != 0) {
            try {
                m = preparar(true, res);
            } catch (Exception e) {
                m = null;
            }
        }
        if (m == null) {
            try {
                m = preparar(false, 0);    // sonido de alarma predeterminado del teléfono
            } catch (Exception e) {
                m = null;
            }
        }
        if (m != null) {
            try {
                m.start();
                mp = m;
            } catch (Exception e) {
                m.release();
            }
        }
    }

    private void subirVolumen(boolean maximo) {
        AudioManager am = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
        if (am == null) return;
        int[] flujos = maximo
                ? new int[]{AudioManager.STREAM_ALARM, AudioManager.STREAM_MUSIC}
                : new int[]{AudioManager.STREAM_ALARM};
        for (int flujo : flujos) {
            try {
                int max = am.getStreamMaxVolume(flujo);
                int actual = am.getStreamVolume(flujo);
                int meta = maximo ? max : Math.max(1, Math.round(max * 0.8f));
                if (actual < meta) {
                    previo.put(flujo, actual);
                    fijado.put(flujo, meta);
                    am.setStreamVolume(flujo, meta, 0);
                }
            } catch (Exception e) {
                // "No molestar" u otro bloqueo: suena con el volumen que ya tenga
            }
        }
    }

    private void restaurarVolumen() {
        if (previo.size() == 0) return;
        AudioManager am = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
        if (am != null) {
            for (int i = 0; i < previo.size(); i++) {
                int flujo = previo.keyAt(i);
                try {
                    // Solo se devuelve si la persona no lo movió mientras sonaba
                    if (am.getStreamVolume(flujo) == fijado.get(flujo)) am.setStreamVolume(flujo, previo.valueAt(i), 0);
                } catch (Exception e) {
                    // ignorar
                }
            }
        }
        previo.clear();
        fijado.clear();
    }

    private void pedirFoco() {
        if (Build.VERSION.SDK_INT < 26) return;
        try {
            AudioManager am = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
            if (am == null) return;
            foco = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE)
                    .setAudioAttributes(atributosAlarma())
                    .setOnAudioFocusChangeListener(new AudioManager.OnAudioFocusChangeListener() {
                        @Override
                        public void onAudioFocusChange(int cambio) {
                            // la alarma no se detiene si otra app pide el sonido
                        }
                    })
                    .build();
            am.requestAudioFocus(foco);
        } catch (Exception e) {
            foco = null;
        }
    }

    @SuppressWarnings("deprecation")
    private void vibrar() {
        try {
            vibrador = (Vibrator) getSystemService(Context.VIBRATOR_SERVICE);
            if (vibrador == null || !vibrador.hasVibrator()) return;
            long[] patron = {0, 700, 400, 700, 400, 1200, 900};
            if (Build.VERSION.SDK_INT >= 26) {
                vibrador.vibrate(VibrationEffect.createWaveform(patron, 0), atributosAlarma());
            } else {
                vibrador.vibrate(patron, 0, atributosAlarma());
            }
        } catch (Exception e) {
            // sin vibración
        }
    }

    private void pedirWakeLock() {
        try {
            PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
            if (pm == null) return;
            wl = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "vidamayor:alarma");
            wl.acquire(TIEMPO_SIRENA + 30000L);
        } catch (Exception e) {
            wl = null;
        }
    }

    private void liberarSonido() {
        if (mp != null) {
            try {
                mp.stop();
            } catch (Exception e) {
                // ya estaba detenido
            }
            try {
                mp.release();
            } catch (Exception e) {
                // ignorar
            }
            mp = null;
        }
        if (vibrador != null) {
            try {
                vibrador.cancel();
            } catch (Exception e) {
                // ignorar
            }
        }
        if (foco != null && Build.VERSION.SDK_INT >= 26) {
            try {
                AudioManager am = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
                if (am != null) am.abandonAudioFocusRequest(foco);
            } catch (Exception e) {
                // ignorar
            }
            foco = null;
        }
        if (wl != null) {
            try {
                if (wl.isHeld()) wl.release();
            } catch (Exception e) {
                // ignorar
            }
            wl = null;
        }
        restaurarVolumen();
    }

    /* ───────────── Detener ───────────── */

    private void detener(boolean porTiempo, boolean tomada) {
        handler.removeCallbacks(alTiempo);
        String modoPrevio = modoActual;
        boolean eraMedicina = sonando && MODO_MEDICINA.equals(modoActual);
        liberarSonido();
        sonando = false;
        if (Build.VERSION.SDK_INT >= 24) {
            stopForeground(Service.STOP_FOREGROUND_REMOVE);
        } else {
            stopForeground(true);
        }
        if (porTiempo && eraMedicina) {
            notificarAviso(this, "No confirmaste tu medicina", "Abre VidaMayor y toca \"Ya lo tomé\" cuando la tomes.");
        }
        sendBroadcast(new Intent(ACC_FIN).setPackage(getPackageName()));
        VidaAudioPlugin.avisarFin(modoPrevio, tomada);
        stopSelf();
    }
}
