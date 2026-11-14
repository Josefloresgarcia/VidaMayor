package __PAQUETE__;

import android.os.Bundle;

import com.getcapacitor.BridgeActivity;

public class MainActivity extends BridgeActivity {
    @Override
    public void onCreate(Bundle savedInstanceState) {
        registerPlugin(VidaAudioPlugin.class);   // alarma de medicinas, sirena y volumen (ver VidaAudioPlugin.java)
        super.onCreate(savedInstanceState);
    }
}
