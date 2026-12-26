# Proxy compartido en Cloudflare Worker (AsistenteAI)

Este Worker permite que la app funcione en países con restricciones (como Cuba) reenviando las peticiones HTTPS de los proveedores de IA en streaming, **sin guardar ni registrar** API keys ni mensajes.

## 1. Generar la clave secreta interna
Crea una clave larga aleatoria (por ejemplo en PowerShell):
```powershell
[Convert]::ToBase64String((1..32 | ForEach-Object { Get-Random -Maximum 256 }))
```
Guárdala en un lugar seguro: la pondrás **una vez en Cloudflare** y **una vez en GitHub Secrets**. No la subas nunca al código del repositorio.

## 2. Crear y desplegar el Worker en Cloudflare
1. Entra a https://dash.cloudflare.com y ve a **Workers & Pages → Create → Create Worker**.
2. Ponle un nombre (ej. `asistenteai-proxy`) y pulsa **Deploy**.
3. Pulsa **Edit code**, borra el contenido de ejemplo, pega el contenido de `cloudflare-worker/worker.js` y pulsa **Deploy**.
4. Copia la URL asignada, por ejemplo: `https://asistenteai-proxy.tu-subdominio.workers.dev`
5. Ve a **Settings → Variables and Secrets → Add**:
   - Tipo: **Secret**
   - Nombre: `PROXY_APP_SECRET`
   - Valor: la clave generada en el paso 1.
   - Guarda/despliega.
6. *(Opcional)* Si más adelante quieres permitir un host extra de IA sin editar el código, añade una variable de texto `EXTRA_ALLOWED_HOSTS` separada por comas (ej. `api.otro-proveedor.com`).
7. Comprueba en tu navegador `https://tu-worker.workers.dev/health` → debe responder `{"ok":true,"service":"asistenteai-proxy"}`.

## 3. Añadir los secretos en GitHub (para que no aparezcan en el código público)
En tu repositorio **jg91-cu/AsistenteAI → Settings → Secrets and variables → Actions → New repository secret**, añade:
- `PROXY_WORKER_URL` → `https://asistenteai-proxy.tu-subdominio.workers.dev` (sin `/` al final)
- `PROXY_APP_SECRET` → la misma clave exacta que pusiste en Cloudflare

## 4. Recompilar el APK
1. En GitHub, ve a **Actions → Build Signed APK → Run workflow** (o haz push a `main`).
2. Instala el nuevo `AsistenteAI.apk`.
3. Listo: el enrutamiento funciona **de forma automática** sin que el usuario tenga que activar nada (las APIs con bloqueo regional usan el Worker; DeepSeek, Kimi y modelos locales van directos y solo cambian al Worker si devuelven un bloqueo por país).

## 5. Recomendación de protección extra en Cloudflare
En tu panel de Cloudflare → **Security → WAF / Rate limiting rules**, añade una regla sencilla (por ejemplo máx. 60 peticiones/minuto por IP) para evitar abusos sobre el cupo gratuito diario (100.000 peticiones/día).

## 6. *(Opcional)* Activar generación de imágenes **gratis** con Cloudflare Workers AI
Sin tarjeta ni API key adicional, Cloudflare ofrece **10.000 Neurons gratis al día** (~20–50 imágenes FLUX.1-schnell diarias):
1. En tu Worker → **Settings → Bindings → Add → Workers AI**.
2. Nombre de variable (Variable name): `AI`.
3. Guarda y despliega el `worker.js` actualizado.
Si no activas este binding, la app usará automáticamente el endpoint gratuito de **Pollinations.ai** como respaldo sin costo.
