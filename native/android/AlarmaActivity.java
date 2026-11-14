package __PAQUETE__;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Pantalla de alarma: aparece encima del bloqueo cuando suena la alarma o la sirena.
 * No muestra datos de la app (solo el texto del aviso), así que no es necesario desbloquear el teléfono
 * para silenciarla o confirmar la medicina.
 */
public class AlarmaActivity extends Activity {
    private BroadcastReceiver fin;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        if (!AlarmaService.sonando) {          // ya terminó: no dejar una pantalla vieja
            finish();
            return;
        }
        mostrarSobreBloqueo();
        construir(getIntent());
        fin = new BroadcastReceiver() {
            @Override
            public void onReceive(Context c, Intent i) {
                finish();
            }
        };
        IntentFilter f = new IntentFilter(AlarmaService.ACC_FIN);
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(fin, f, Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(fin, f);
        }
    }

    @Override
    protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        setIntent(i);
        construir(i);
    }

    @Override
    protected void onDestroy() {
        if (fin != null) {
            try {
                unregisterReceiver(fin);
            } catch (Exception e) {
                // ya estaba suelto
            }
        }
        super.onDestroy();
    }

    @SuppressWarnings("deprecation")
    private void mostrarSobreBloqueo() {
        if (Build.VERSION.SDK_INT >= 27) {
            setShowWhenLocked(true);
            setTurnScreenOn(true);
        } else {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED | WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON);
        }
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private TextView texto(String t, int sp, boolean negrita, int color) {
        TextView v = new TextView(this);
        v.setText(t);
        v.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        v.setTextColor(color);
        v.setGravity(Gravity.CENTER);
        if (negrita) v.setTypeface(Typeface.DEFAULT_BOLD);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(12);
        v.setLayoutParams(lp);
        return v;
    }

    private Button boton(String t, int fondo, int colorTexto, final Runnable alTocar) {
        Button bt = new Button(this);
        bt.setText(t);
        bt.setAllCaps(false);
        bt.setTextSize(TypedValue.COMPLEX_UNIT_SP, 24);
        bt.setTypeface(Typeface.DEFAULT_BOLD);
        bt.setTextColor(colorTexto);
        GradientDrawable g = new GradientDrawable();
        g.setColor(fondo);
        g.setCornerRadius(dp(20));
        bt.setBackground(g);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(88));
        lp.topMargin = dp(18);
        bt.setLayoutParams(lp);
        bt.setOnClickListener(new android.view.View.OnClickListener() {
            @Override
            public void onClick(android.view.View v) {
                alTocar.run();
            }
        });
        return bt;
    }

    private void enviarAlServicio(String accion) {
        try {
            Intent s = new Intent(this, AlarmaService.class);
            s.setAction(accion);
            startService(s);
        } catch (Exception e) {
            // la pantalla se cierra igual
        }
        finish();
    }

    private void abrirApp() {
        Intent i = new Intent(this, MainActivity.class);
        i.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        startActivity(i);
        finish();
    }

    private void construir(Intent in) {
        boolean sirena = in != null && AlarmaService.MODO_SIRENA.equals(in.getStringExtra("modo"));
        String titulo = in != null && in.getStringExtra("titulo") != null ? in.getStringExtra("titulo") : AlarmaService.tituloActual;
        String detalle = in != null && in.getStringExtra("texto") != null ? in.getStringExtra("texto") : AlarmaService.textoActual;

        int fondo = sirena ? 0xFFB71C1C : 0xFFFBF6EE;
        int tinta = sirena ? 0xFFFFFFFF : 0xFF1F2A28;

        LinearLayout raiz = new LinearLayout(this);
        raiz.setOrientation(LinearLayout.VERTICAL);
        raiz.setGravity(Gravity.CENTER);
        raiz.setBackgroundColor(fondo);
        raiz.setPadding(dp(24), dp(24), dp(24), dp(24));

        raiz.addView(texto(sirena ? "🚨" : "💊", 64, false, tinta));
        raiz.addView(texto(titulo, 30, true, tinta));
        raiz.addView(texto(detalle, 22, false, tinta));

        if (sirena) {
            raiz.addView(boton("Detener sirena", 0xFFFFFFFF, 0xFFB71C1C, new Runnable() {
                @Override
                public void run() {
                    enviarAlServicio(AlarmaService.ACC_SILENCIAR);
                }
            }));
        } else {
            raiz.addView(boton("Ya la tomé", 0xFF2E7D74, 0xFFFFFFFF, new Runnable() {
                @Override
                public void run() {
                    enviarAlServicio(AlarmaService.ACC_TOMADA);
                }
            }));
            raiz.addView(boton("Silenciar", 0xFFDDF0EC, 0xFF22625B, new Runnable() {
                @Override
                public void run() {
                    enviarAlServicio(AlarmaService.ACC_SILENCIAR);
                }
            }));
        }
        raiz.addView(boton("Abrir VidaMayor", sirena ? 0x33FFFFFF : 0x00000000, tinta, new Runnable() {
            @Override
            public void run() {
                abrirApp();
            }
        }));
        setContentView(raiz);
    }
}
