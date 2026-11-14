// ═══════════════════════════════════════════════════════════════════
//  VidaMayor · Función "enviar-push" (Supabase Edge Function)
//
//  La base de datos la llama cuando hay una alerta de emergencia o un mensaje nuevo
//  (ver "5b. Avisos push" en supabase/esquema.sql). Esta función le pasa el aviso a Firebase
//  (FCM), que es quien lo entrega al teléfono aunque la app esté cerrada.
//
//  Secretos que necesita (Supabase → Edge Functions → Secrets):
//    FCM_CUENTA    el archivo JSON de la "cuenta de servicio" de Firebase, completo
//    PUSH_SECRETO  la misma contraseña que pusiste en la tabla push_config
//  (SUPABASE_URL y SUPABASE_SERVICE_ROLE_KEY los pone Supabase solo; se usan para borrar
//   teléfonos que ya no existen.)
//
//  Cómo publicarla: ver GUIA-PUSH.md. Importante: se publica SIN verificar JWT
//  (--no-verify-jwt), porque quien la llama es la base de datos y se identifica con PUSH_SECRETO.
// ═══════════════════════════════════════════════════════════════════

const ALCANCE = 'https://www.googleapis.com/auth/firebase.messaging';
const URL_TOKEN = 'https://oauth2.googleapis.com/token';
const MAX_TOKENS = 25;

type Cuenta = { client_email: string; private_key: string; project_id: string };
type Aviso = { tipo: 'emergencia' | 'mensaje'; tokens: string[]; titulo: string; texto: string; tag?: string };

let cuenta: Cuenta | null = null;
let acceso: { valor: string; vence: number } | null = null;

const json = (cuerpo: unknown, status = 200) =>
  new Response(JSON.stringify(cuerpo), { status, headers: { 'Content-Type': 'application/json' } });

const b64url = (datos: Uint8Array | string) => {
  const bytes = typeof datos === 'string' ? new TextEncoder().encode(datos) : datos;
  let s = '';
  for (const b of bytes) s += String.fromCharCode(b);
  return btoa(s).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
};

/** Compara dos textos sin que el tiempo de respuesta delate cuántas letras coinciden */
function iguales(a: string, b: string): boolean {
  const x = new TextEncoder().encode(a), y = new TextEncoder().encode(b);
  let d = x.length ^ y.length;
  for (let i = 0; i < Math.max(x.length, y.length); i++) d |= (x[i] ?? 0) ^ (y[i] ?? 0);
  return d === 0;
}

function leerCuenta(): Cuenta {
  if (cuenta) return cuenta;
  const crudo = Deno.env.get('FCM_CUENTA');
  if (!crudo) throw new Error('Falta el secreto FCM_CUENTA');
  const c = JSON.parse(crudo);
  if (!c.client_email || !c.private_key || !c.project_id) throw new Error('FCM_CUENTA no parece una cuenta de servicio de Firebase');
  cuenta = c as Cuenta;
  return cuenta;
}

/** Pide a Google un permiso temporal (1 hora) firmando un JWT con la llave de la cuenta de servicio */
async function tokenDeAcceso(): Promise<string> {
  const ahora = Math.floor(Date.now() / 1000);
  if (acceso && acceso.vence - 60 > ahora) return acceso.valor;
  const c = leerCuenta();
  const pem = c.private_key.replace(/-----(BEGIN|END) PRIVATE KEY-----/g, '').replace(/\s+/g, '');
  const der = Uint8Array.from(atob(pem), (ch) => ch.charCodeAt(0));
  const llave = await crypto.subtle.importKey('pkcs8', der, { name: 'RSASSA-PKCS1-v1_5', hash: 'SHA-256' }, false, ['sign']);
  const cuerpo = b64url(JSON.stringify({ alg: 'RS256', typ: 'JWT' })) + '.' +
    b64url(JSON.stringify({ iss: c.client_email, scope: ALCANCE, aud: URL_TOKEN, iat: ahora, exp: ahora + 3600 }));
  const firma = new Uint8Array(await crypto.subtle.sign('RSASSA-PKCS1-v1_5', llave, new TextEncoder().encode(cuerpo)));
  const r = await fetch(URL_TOKEN, {
    method: 'POST',
    headers: { 'Content-Type': 'application/x-www-form-urlencoded' },
    body: new URLSearchParams({ grant_type: 'urn:ietf:params:oauth:grant-type:jwt-bearer', assertion: cuerpo + '.' + b64url(firma) }),
  });
  const d = await r.json().catch(() => ({}));
  if (!r.ok || !d.access_token) throw new Error('Google no dio permiso: ' + (d.error_description || d.error || r.status));
  acceso = { valor: d.access_token, vence: ahora + Number(d.expires_in || 3600) };
  return acceso.valor;
}

/** El mensaje tal como lo pide FCM v1. Las emergencias usan el canal con sonido de sirena. */
function armarMensaje(a: Aviso, token: string) {
  const urgente = a.tipo === 'emergencia';
  return {
    message: {
      token,
      notification: { title: a.titulo, body: a.texto },
      data: { tipo: a.tipo },
      android: {
        priority: 'HIGH',
        ttl: urgente ? '600s' : '3600s',
        notification: {
          channel_id: urgente ? 'vm-emergencia' : 'vm-mensajes',
          icon: 'ic_stat_vidamayor',
          color: urgente ? '#C62828' : '#2E7D74',
          tag: a.tag || a.tipo,
          visibility: 'PUBLIC',
          ...(urgente ? { sound: 'vm_sirena', notification_priority: 'PRIORITY_MAX', default_vibrate_timings: true } : {}),
        },
      },
    },
  };
}

/** ¿FCM dice que ese teléfono ya no existe (app desinstalada, token viejo)? Solo con esa respuesta exacta se borra. */
function tokenMuerto(d: any): boolean {
  const detalles = (d && d.error && d.error.details) || [];
  return detalles.some((x: any) => x && x.errorCode === 'UNREGISTERED');
}

async function limpiar(tokens: string[]): Promise<number> {
  const base = Deno.env.get('SUPABASE_URL'), clave = Deno.env.get('SUPABASE_SERVICE_ROLE_KEY');
  if (!base || !clave || !tokens.length) return 0;
  try {
    const lista = tokens.map((t) => '"' + t.replace(/["\\]/g, '') + '"').join(',');
    const r = await fetch(`${base}/rest/v1/dispositivos?token=in.(${encodeURIComponent(lista)})`, {
      method: 'DELETE',
      headers: { apikey: clave, Authorization: `Bearer ${clave}`, Prefer: 'return=minimal' },
    });
    return r.ok ? tokens.length : 0;
  } catch { return 0; }
}

export async function manejar(req: Request): Promise<Response> {
  if (req.method !== 'POST') return json({ error: 'metodo' }, 405);
  const esperado = Deno.env.get('PUSH_SECRETO') || '';
  const recibido = req.headers.get('x-push-secreto') || '';
  if (esperado.length < 16 || !iguales(recibido, esperado)) return json({ error: 'no_autorizado' }, 401);

  let a: Aviso;
  try { a = await req.json(); } catch { return json({ error: 'json' }, 400); }
  const tokens = Array.isArray(a.tokens) ? [...new Set(a.tokens.filter((t) => typeof t === 'string' && t.length >= 20 && t.length <= 4096))].slice(0, MAX_TOKENS) : [];
  if (!['emergencia', 'mensaje'].includes(a.tipo) || !tokens.length || typeof a.titulo !== 'string' || typeof a.texto !== 'string') {
    return json({ error: 'datos' }, 400);
  }
  const aviso: Aviso = { tipo: a.tipo, tokens, titulo: a.titulo.slice(0, 80), texto: a.texto.slice(0, 200), tag: typeof a.tag === 'string' ? a.tag.slice(0, 64) : undefined };

  let permiso: string;
  try { permiso = await tokenDeAcceso(); }
  catch (e) { console.error('push:', (e as Error).message); return json({ error: 'google' }, 502); }
  const proyecto = leerCuenta().project_id;

  let enviados = 0, fallidos = 0;
  const muertos: string[] = [];
  await Promise.all(tokens.map(async (t) => {
    try {
      const r = await fetch(`https://fcm.googleapis.com/v1/projects/${proyecto}/messages:send`, {
        method: 'POST',
        headers: { Authorization: `Bearer ${permiso}`, 'Content-Type': 'application/json' },
        body: JSON.stringify(armarMensaje(aviso, t)),
      });
      if (r.ok) { enviados++; return; }
      const d = await r.json().catch(() => ({}));
      fallidos++;
      if (tokenMuerto(d)) muertos.push(t);
      else console.error('push: FCM respondió', r.status, JSON.stringify(d).slice(0, 300));
    } catch (e) { fallidos++; console.error('push:', (e as Error).message); }
  }));
  const limpiados = await limpiar(muertos);
  return json({ enviados, fallidos, limpiados });
}

Deno.serve(manejar);
