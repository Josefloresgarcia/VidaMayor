// Ajusta el proyecto Android que crea `cap add android`:
//  1) permisos que necesita VidaMayor (avisos, alarmas exactas, ubicación, micrófono, alarma y sirena)
//  2) pantalla siempre vertical
//  3) ícono blanco para las notificaciones (ic_stat_vidamayor)
//  4) código nativo: alarma de medicinas con la app cerrada, sirena de emergencia y volumen
//     (native/android/*.java) + sus dos sonidos (assets/sonidos/*.wav)
//  5) notificaciones push: deja listo el plugin de Google Services (solo se activa si existe google-services.json)
// Es seguro ejecutarlo más de una vez.
import { readFile, writeFile, mkdir, readdir, copyFile } from 'node:fs/promises';
import { existsSync } from 'node:fs';
import { join } from 'node:path';
import { fileURLToPath } from 'node:url';

const raizProyecto = fileURLToPath(new URL('../', import.meta.url));
const androidDir = join(raizProyecto, 'android');
const root = join(androidDir, 'app', 'src', 'main');
const manifestPath = join(root, 'AndroidManifest.xml');

if (!existsSync(manifestPath)) {
  console.error('No encuentro android/app/src/main/AndroidManifest.xml. Ejecuta primero: npx cap add android');
  process.exit(1);
}

const config = JSON.parse(await readFile(join(raizProyecto, 'capacitor.config.json'), 'utf8'));
const paquete = config.appId;                       // mx.vidamayor.app
if (!/^[a-z][a-z0-9_]*(\.[a-z][a-z0-9_]*)+$/i.test(paquete || '')) {
  console.error('capacitor.config.json: appId no es válido:', paquete);
  process.exit(1);
}

let xml = await readFile(manifestPath, 'utf8');

/* ── 1) Permisos ── */
const permisos = [
  'android.permission.INTERNET',
  'android.permission.POST_NOTIFICATIONS',
  'android.permission.SCHEDULE_EXACT_ALARM',
  'android.permission.USE_EXACT_ALARM',
  'android.permission.RECEIVE_BOOT_COMPLETED',
  'android.permission.VIBRATE',
  'android.permission.ACCESS_COARSE_LOCATION',
  'android.permission.ACCESS_FINE_LOCATION',
  'android.permission.RECORD_AUDIO',                        // notas de voz del chat
  'android.permission.MODIFY_AUDIO_SETTINGS',
  'android.permission.FOREGROUND_SERVICE',                  // alarma y sirena con la app cerrada
  'android.permission.FOREGROUND_SERVICE_MEDIA_PLAYBACK',
  'android.permission.USE_FULL_SCREEN_INTENT',              // pantalla de alarma sobre el bloqueo
  'android.permission.WAKE_LOCK',
];

const faltan = permisos.filter((p) => !xml.includes(`"${p}"`));
if (faltan.length) {
  const lineas = faltan.map((p) => `    <uses-permission android:name="${p}" />`).join('\n');
  xml = xml.replace('</manifest>', `\n    <!-- VidaMayor -->\n${lineas}\n</manifest>`);
  console.log('Permisos agregados:', faltan.length);
}

// El micrófono no es obligatorio: así la app también se instala en teléfonos sin micrófono
if (!xml.includes('android.hardware.microphone')) {
  xml = xml.replace('</manifest>', '\n    <uses-feature android:name="android.hardware.microphone" android:required="false" />\n</manifest>');
  console.log('Micrófono declarado como opcional');
}

/* ── 2) Pantalla vertical (antes de agregar la pantalla de alarma, para que solo afecte a MainActivity) ── */
if (!/android:screenOrientation=/.test(xml)) {
  xml = xml.replace(/<activity\b/, '<activity\n            android:screenOrientation="portrait"');
  console.log('Orientación vertical activada');
}

/* ── 4a) Componentes de la alarma y la sirena en el manifiesto ── */
if (!xml.includes(`${paquete}.AlarmaService`)) {
  const componentes = `
        <!-- VidaMayor: alarma de medicinas y sirena de emergencia -->
        <receiver android:name="${paquete}.AlarmaReceiver" android:exported="false" />
        <receiver android:name="${paquete}.ArranqueReceiver" android:exported="true">
            <intent-filter>
                <action android:name="android.intent.action.BOOT_COMPLETED" />
                <action android:name="android.intent.action.MY_PACKAGE_REPLACED" />
            </intent-filter>
        </receiver>
        <service
            android:name="${paquete}.AlarmaService"
            android:exported="false"
            android:foregroundServiceType="mediaPlayback" />
        <activity
            android:name="${paquete}.AlarmaActivity"
            android:exported="false"
            android:launchMode="singleInstance"
            android:excludeFromRecents="true"
            android:taskAffinity=""
            android:showWhenLocked="true"
            android:turnScreenOn="true"
            android:theme="@android:style/Theme.DeviceDefault.Light.NoActionBar" />
`;
  if (!xml.includes('</application>')) {
    console.error('El AndroidManifest.xml no tiene </application>: no puedo agregar la alarma.');
    process.exit(1);
  }
  xml = xml.replace('</application>', `${componentes}    </application>`);
  console.log('Alarma y sirena agregadas al manifiesto');
}

/* ── 4b) Avisos push (Firebase): ícono y canal por omisión de las notificaciones que llegan con la app cerrada ── */
if (!xml.includes('com.google.firebase.messaging.default_notification_channel_id')) {
  const meta = `
        <!-- VidaMayor: avisos push -->
        <meta-data android:name="com.google.firebase.messaging.default_notification_icon" android:resource="@drawable/ic_stat_vidamayor" />
        <meta-data android:name="com.google.firebase.messaging.default_notification_channel_id" android:value="vm-mensajes" />
`;
  xml = xml.replace('</application>', `${meta}    </application>`);
  console.log('Valores de los avisos push agregados al manifiesto');
}

await writeFile(manifestPath, xml);

/* ── 3) Ícono de notificación: corazón blanco (Android lo tiñe con iconColor) ── */
const drawableDir = join(root, 'res', 'drawable');
await mkdir(drawableDir, { recursive: true });
const icono = `<?xml version="1.0" encoding="utf-8"?>
<vector xmlns:android="http://schemas.android.com/apk/res/android"
    android:width="24dp"
    android:height="24dp"
    android:viewportWidth="24"
    android:viewportHeight="24">
    <path
        android:fillColor="#FFFFFFFF"
        android:pathData="M12,21.35l-1.45,-1.32C5.4,15.36 2,12.28 2,8.5 2,5.42 4.42,3 7.5,3c1.74,0 3.41,0.81 4.5,2.09C13.09,3.81 14.76,3 16.5,3 19.58,3 22,5.42 22,8.5c0,3.78 -3.4,6.86 -8.55,11.54L12,21.35z" />
</vector>
`;
await writeFile(join(drawableDir, 'ic_stat_vidamayor.xml'), icono);
console.log('Ícono de notificación creado');

/* ── 4b) Código nativo (Java) y sonidos ── */
const origenJava = join(raizProyecto, 'native', 'android');
const destinoJava = join(root, 'java', ...paquete.split('.'));
await mkdir(destinoJava, { recursive: true });
let copiados = 0;
for (const f of (await readdir(origenJava)).filter((n) => n.endsWith('.java'))) {
  const codigo = (await readFile(join(origenJava, f), 'utf8')).replaceAll('__PAQUETE__', paquete);
  await writeFile(join(destinoJava, f), codigo);       // MainActivity.java se reemplaza: registra el plugin VidaAudio
  copiados++;
}
console.log('Código nativo copiado:', copiados, 'archivos en', paquete);

const origenSonidos = join(raizProyecto, 'assets', 'sonidos');
const destinoRaw = join(root, 'res', 'raw');
await mkdir(destinoRaw, { recursive: true });
for (const f of (await readdir(origenSonidos)).filter((n) => n.endsWith('.wav'))) {
  await copyFile(join(origenSonidos, f), join(destinoRaw, f));
}
console.log('Sonidos copiados a res/raw');

/* ── 5) Notificaciones push: Google Services (solo se activa si existe app/google-services.json) ── */
const rootGradle = join(androidDir, 'build.gradle');
if (existsSync(rootGradle)) {
  let g = await readFile(rootGradle, 'utf8');
  if (!g.includes('com.google.gms:google-services')) {
    const nuevo = g.replace(/(classpath\s+['"]com\.android\.tools\.build:gradle:[^'"]+['"])/, `$1\n        classpath 'com.google.gms:google-services:4.4.4'`);
    if (nuevo !== g) { await writeFile(rootGradle, nuevo); console.log('google-services agregado a build.gradle'); }
    else console.warn('AVISO: no pude agregar google-services a android/build.gradle; las notificaciones push podrían no activarse.');
  }
}
const appGradle = join(androidDir, 'app', 'build.gradle');
if (existsSync(appGradle)) {
  let g = await readFile(appGradle, 'utf8');
  if (!g.includes('com.google.gms.google-services')) {
    g += `
// Notificaciones push: solo se activa si existe app/google-services.json (ver GUIA-PUSH.md)
try {
    def servicesJSON = file('google-services.json')
    if (servicesJSON.text) {
        apply plugin: 'com.google.gms.google-services'
    }
} catch(Exception e) {
    logger.info("google-services.json not found, google-services plugin not applied. Push Notifications won't work")
}
`;
    await writeFile(appGradle, g);
    console.log('Bloque de google-services agregado a app/build.gradle');
  }
}
