# Guía: avisos *push* (emergencias y mensajes con la app cerrada)

Con esta guía, cuando alguien de la familia **pida ayuda** o **mande un mensaje**, a los demás teléfonos les llega un aviso aunque VidaMayor esté cerrada. Es **opcional**: sin estos pasos la app funciona igual (la alarma de medicinas y la sirena **no** necesitan nada de esto).

> **Cuánto cuesta:** nada. Firebase Cloud Messaging es gratis y la función cabe en el plan gratuito de Supabase.
> **Cuánto tardas:** unos 25 minutos la primera vez.
> **Qué necesitas:** una cuenta de Google, tu proyecto de Supabase (ya lo tienes) y tu repositorio de GitHub.

## Cómo funciona (en una frase)

La base de datos de Supabase detecta una alerta o un mensaje nuevo → llama a una función (`enviar-push`) → la función le pide a **Firebase** que avise a los teléfonos → Firebase lo entrega aunque la app esté cerrada.

```
 Teléfono de María ──(pide ayuda)──▶ Supabase ──▶ función enviar-push ──▶ Firebase ──▶ Teléfono de Carlos
```

Por privacidad, el aviso **no incluye el texto del mensaje**: solo dice quién escribió.

---

## Paso 1 · Crear el proyecto en Firebase

1. Entra a <https://console.firebase.google.com> con tu cuenta de Google.
2. **Crear un proyecto** (o *Add project*) → nombre: `VidaMayor` → puedes desactivar Google Analytics → **Crear proyecto**.
3. En la pantalla del proyecto pulsa el ícono de **Android** (*Add app → Android*).
4. En **Nombre del paquete de Android** escribe exactamente: `mx.vidamayor.app` (sin espacios, con minúsculas). El apodo es opcional. Pulsa **Registrar app**.
5. Pulsa **Descargar google-services.json**. Guarda el archivo. En los siguientes pasos de Firebase pulsa *Siguiente* hasta terminar (no hay nada más que instalar: el proyecto ya lo trae).

## Paso 2 · Guardar `google-services.json` en GitHub (como secreto)

Así el APK se compila con tu Firebase sin que el archivo quede público.

1. En tu repositorio de GitHub: **Settings → Secrets and variables → Actions → New repository secret**.
2. **Name:** `GOOGLE_SERVICES_JSON`
3. **Secret:** abre el archivo `google-services.json` con el Bloc de notas, copia **todo** su contenido y pégalo.
4. **Add secret**.

> Si en el paso 1 escribiste otro nombre de paquete, la compilación se detiene con un mensaje que lo explica (*"Ese google-services.json es de otra app…"*).

## Paso 3 · Sacar la "cuenta de servicio" de Firebase

Es la llave con la que la función de Supabase puede mandar avisos.

1. En Firebase: ícono de engrane ⚙ → **Configuración del proyecto → Cuentas de servicio**.
2. Pulsa **Generar nueva clave privada → Generar clave**. Se descarga un archivo `.json`.
3. **Guárdalo y no lo compartas ni lo subas a GitHub.** Cualquiera con ese archivo puede mandar avisos a tu app.

## Paso 4 · Crear la función en Supabase

1. En Supabase: **Edge Functions → Deploy a new function → Via Editor**.
2. Nombre de la función: `enviar-push` (exactamente así).
3. Borra el código de ejemplo y pega **todo** el contenido del archivo `supabase/functions/enviar-push/index.ts` de este proyecto. Pulsa **Deploy**.
4. Abre la función → **Details** (o *Settings*) y **apaga** la opción **Verify JWT** (*"Enforce JWT verification"*). Es necesario: quien la llama es la base de datos, y se identifica con una contraseña propia (paso 5).

*(Si prefieres la terminal: `npx supabase functions deploy enviar-push --no-verify-jwt --project-ref TU_REF`.)*

## Paso 5 · Los dos secretos de la función

Inventa una **contraseña larga** (mínimo 16 letras o números, por ejemplo `vm-Kq83xLp29Zt7Rw41`). Se usa en este paso y en el siguiente: debe ser **la misma**.

En Supabase: **Edge Functions → Secrets** (o *Manage secrets*) → agrega:

| Nombre | Valor |
|---|---|
| `FCM_CUENTA` | Todo el contenido del archivo `.json` del **paso 3** (ábrelo con el Bloc de notas, copia todo y pégalo) |
| `PUSH_SECRETO` | Tu contraseña larga |

## Paso 6 · Actualizar la base de datos y conectarla con la función

1. Supabase → **SQL Editor** → *New query* → pega **todo** `supabase/esquema.sql` (la versión nueva) → **Run**. (Es seguro repetirlo: no borra nada.)
   - Si sale un aviso que dice *"No se pudo activar pg_net"*, ve a **Database → Extensions**, busca **pg_net**, actívala y vuelve a ejecutar el script.
2. En el mismo editor, otra consulta nueva. Cambia las dos partes marcadas y pulsa **Run**:

```sql
insert into public.push_config (id, url, secreto)
values (
  1,
  'https://TU-PROYECTO.supabase.co/functions/v1/enviar-push',   -- tu "Project URL" + /functions/v1/enviar-push
  'TU-CONTRASEÑA-LARGA'                                           -- la misma del paso 5
)
on conflict (id) do update set url = excluded.url, secreto = excluded.secreto;
```

## Paso 7 · Compilar el APK nuevo

1. Sube los archivos nuevos a GitHub (el proyecto completo, **sin** reemplazar tu `www/nube-config.js`).
2. En **Actions → Compilar APK**, espera la palomita verde. En el paso *"Firebase para los avisos push"* debe decir **"Firebase configurado: este APK tendrá avisos push."**
3. Descarga el APK e instálalo en **los dos teléfonos**. Si Android no deja actualizar encima, desinstala la versión vieja primero (tus datos de la nube se conservan; los del teléfono no).

## Paso 8 · Probarlo

1. En cada teléfono abre la app. Al conectarse a la familia pide permiso de **notificaciones**: pulsa **Permitir**.
2. Cierra la app del familiar (deslízala fuera de las apps recientes).
3. En el teléfono de la persona pulsa **EMERGENCIA → Sí, pedir ayuda**. Al familiar le debe llegar **"¡Emergencia!"** en unos segundos.
4. Manda un mensaje por el chat: al otro teléfono le llega *"Te envió un mensaje"*.

---

## Si algo falla

| Síntoma | Qué revisar |
|---|---|
| Nunca llega nada | 1) ¿El teléfono tiene permiso de notificaciones (Ajustes → Apps → VidaMayor → Notificaciones)? 2) ¿La app se compiló con el secreto `GOOGLE_SERVICES_JSON`? (mira el paso de Actions) 3) ¿Se conectó a la familia **después** de instalar el APK nuevo? |
| En Supabase → SQL Editor: `select * from net._http_response order by created desc limit 5;` | Muestra la respuesta de la función. **401** = la contraseña de `push_config` y `PUSH_SECRETO` no son iguales. **502** = `FCM_CUENTA` mal copiada. **404** = la URL de `push_config` está mal. |
| `select count(*) from public.dispositivos;` da 0 | Los teléfonos no se registraron: falta el permiso, o la app se compiló sin Firebase. |
| Edge Functions → `enviar-push` → **Logs** | Ahí aparece el motivo si Firebase rechaza un aviso. |
| Llega tarde o no llega con el teléfono guardado mucho tiempo | Pasa en algunas marcas (Xiaomi, Huawei, Samsung, Oppo…): Ajustes → Batería → VidaMayor → **Sin restricciones**, y activa el *inicio automático*. Ayuda: <https://dontkillmyapp.com> |

## Límites (dilos con honestidad en la presentación)

- Los avisos *push* son de **mejor esfuerzo**: casi siempre llegan en segundos, pero Android o la marca del teléfono pueden retrasarlos.
- El sonido del aviso de emergencia en el teléfono del **familiar** es el de una notificación (suena con el volumen de notificaciones que él tenga). La **sirena a todo volumen** suena en el teléfono de **quien pide ayuda**.
- No funciona en iPhone (la app es solo Android).
- Cada familia puede registrar hasta 20 teléfonos.
