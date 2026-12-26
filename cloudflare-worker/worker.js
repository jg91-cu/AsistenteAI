// Cloudflare Worker proxy compartido para AsistenteAI
// - No guarda ni imprime (console.log) API keys, cabeceras ni mensajes.
// - Solo acepta peticiones firmadas con HMAC-SHA256 usando env.PROXY_APP_SECRET.
// - Solo reenvía a una lista blanca estricta de APIs de IA por HTTPS.
// - Devuelve respuestas en streaming (SSE) tal cual y preserva códigos HTTP (ej. 429).

const DEFAULT_ALLOWED_HOSTS = new Set([
  "api.openai.com",
  "api.anthropic.com",
  "generativelanguage.googleapis.com",
  "api.deepseek.com",
  "api.moonshot.ai",
  "api.moonshot.cn",
  "openrouter.ai",
  "api.groq.com",
  "api.mistral.ai",
  "api.x.ai",
  "api.cohere.com",
  "api.perplexity.ai",
  "api.together.xyz",
  "api.fireworks.ai",
  "api.cerebras.ai",
  "api.siliconflow.cn",
  "api.siliconflow.com",
  "image.pollinations.ai",
]);

const ALLOWED_METHODS = new Set(["GET", "POST"]);
const FORWARDED_HEADERS = [
  "authorization",
  "content-type",
  "x-api-key",
  "anthropic-version",
  "accept",
  "http-referer",
  "x-title",
];
const MAX_CLOCK_SKEW_SECONDS = 300; // ±5 minutos

export default {
  async fetch(request, env) {
    const reqUrl = new URL(request.url);

    // Comprobación rápida de estado (sin exponer secretos ni configuración)
    if (request.method === "GET" && reqUrl.pathname === "/health") {
      return jsonResponse({ ok: true, service: "asistenteai-proxy", serverTimeSec: Math.floor(Date.now() / 1000) }, 200);
    }

    if (!ALLOWED_METHODS.has(request.method)) {
      return jsonResponse({ error: "Método no permitido." }, 405);
    }

    const secret = (env.PROXY_APP_SECRET || "").trim();
    if (!secret) {
      return jsonResponse({ error: "PROXY_APP_SECRET no está configurado en el Worker." }, 500);
    }

    // Generación gratuita de imágenes con Cloudflare Workers AI (requiere binding opcional `AI`).
    if (request.method === "POST" && reqUrl.pathname === "/image") {
      return handleWorkersAiImage(request, env, secret);
    }

    const targetRaw = (request.headers.get("X-Proxy-Target") || "").trim();
    const timestampRaw = (request.headers.get("X-Proxy-Timestamp") || "").trim();
    const signatureHex = (request.headers.get("X-Proxy-Signature") || "").trim().toLowerCase();

    if (!targetRaw || !timestampRaw || !signatureHex) {
      return jsonResponse({ error: "Faltan cabeceras de autorización del proxy." }, 401);
    }

    const timestampSec = Number(timestampRaw);
    const nowSec = Math.floor(Date.now() / 1000);
    if (!Number.isInteger(timestampSec) || Math.abs(nowSec - timestampSec) > MAX_CLOCK_SKEW_SECONDS) {
      return jsonResponse({
        error: "Marca de tiempo inválida o expirada. Verifica la hora del teléfono.",
        serverTimeSec: nowSec,
      }, 401);
    }

    const targetUrl = parseAllowedTargetUrl(targetRaw, env.EXTRA_ALLOWED_HOSTS);
    if (!targetUrl) {
      return jsonResponse({ error: "Destino no permitido por la lista blanca del proxy." }, 403);
    }

    const expectedHex = await computeHmacSha256Hex(
      secret,
      `${timestampRaw}:${request.method}:${targetRaw}`
    );
    if (!timingSafeEqualHex(signatureHex, expectedHex)) {
      return jsonResponse({ error: "Firma del proxy inválida." }, 401);
    }

    const outHeaders = new Headers();
    for (const headerName of FORWARDED_HEADERS) {
      const value = request.headers.get(headerName);
      if (value) outHeaders.set(headerName, value);
    }

    const init = {
      method: request.method,
      headers: outHeaders,
      redirect: "manual",
    };
    if (request.method === "POST") {
      init.body = request.body;
    }

    try {
      const upstream = await fetch(targetUrl.toString(), init);
      const responseHeaders = new Headers();
      const contentType = upstream.headers.get("content-type");
      if (contentType) responseHeaders.set("content-type", contentType);
      responseHeaders.set("cache-control", "no-store");

      return new Response(upstream.body, {
        status: upstream.status,
        statusText: upstream.statusText,
        headers: responseHeaders,
      });
    } catch (_) {
      return jsonResponse({ error: "No se pudo conectar con el proveedor de IA desde el Worker." }, 502);
    }
  },
};

function parseAllowedTargetUrl(rawUrl, extraHostsRaw) {
  let parsed;
  try {
    parsed = new URL(rawUrl);
  } catch {
    return null;
  }
  if (parsed.protocol !== "https:") return null;
  if (parsed.username || parsed.password) return null;
  if (parsed.port && parsed.port !== "443") return null;

  const host = parsed.hostname.toLowerCase();
  if (isIpOrLocalHost(host)) return null;

  const allowed = new Set(DEFAULT_ALLOWED_HOSTS);
  if (extraHostsRaw && typeof extraHostsRaw === "string") {
    for (const item of extraHostsRaw.split(",")) {
      const clean = item.trim().toLowerCase();
      if (clean && !isIpOrLocalHost(clean)) allowed.add(clean);
    }
  }
  if (!allowed.has(host)) return null;
  return parsed;
}

function isIpOrLocalHost(host) {
  if (host === "localhost" || host.endsWith(".local") || host.includes(":")) return true;
  if (/^\d{1,3}(\.\d{1,3}){3}$/.test(host)) return true;
  return false;
}

async function computeHmacSha256Hex(secret, message) {
  const encoder = new TextEncoder();
  const key = await crypto.subtle.importKey(
    "raw",
    encoder.encode(secret),
    { name: "HMAC", hash: "SHA-256" },
    false,
    ["sign"]
  );
  const sigBuffer = await crypto.subtle.sign("HMAC", key, encoder.encode(message));
  return [...new Uint8Array(sigBuffer)]
    .map((b) => b.toString(16).padStart(2, "0"))
    .join("");
}

function timingSafeEqualHex(a, b) {
  if (a.length !== b.length || a.length === 0) return false;
  let diff = 0;
  for (let i = 0; i < a.length; i++) {
    diff |= a.charCodeAt(i) ^ b.charCodeAt(i);
  }
  return diff === 0;
}

function jsonResponse(data, status) {
  return new Response(JSON.stringify(data), {
    status,
    headers: {
      "content-type": "application/json; charset=utf-8",
      "cache-control": "no-store",
      "x-proxy-server-time": String(Math.floor(Date.now() / 1000)),
    },
  });
}

async function handleWorkersAiImage(request, env, secret) {
  const timestampRaw = (request.headers.get("X-Proxy-Timestamp") || "").trim();
  const signatureHex = (request.headers.get("X-Proxy-Signature") || "").trim().toLowerCase();
  if (!timestampRaw || !signatureHex) {
    return jsonResponse({ error: "Faltan cabeceras de autorización del proxy." }, 401);
  }
  const timestampSec = Number(timestampRaw);
  const nowSec = Math.floor(Date.now() / 1000);
  if (!Number.isInteger(timestampSec) || Math.abs(nowSec - timestampSec) > MAX_CLOCK_SKEW_SECONDS) {
    return jsonResponse({
      error: "Marca de tiempo inválida o expirada. Verifica la hora del teléfono.",
      serverTimeSec: nowSec,
    }, 401);
  }
  const expectedHex = await computeHmacSha256Hex(secret, `${timestampRaw}:POST:/image`);
  if (!timingSafeEqualHex(signatureHex, expectedHex)) {
    return jsonResponse({ error: "Firma del proxy inválida." }, 401);
  }
  if (!env.AI || typeof env.AI.run !== "function") {
    return jsonResponse({ error: "Binding AI no configurado en el Worker." }, 501);
  }

  let prompt = "";
  try {
    const body = await request.json();
    prompt = String(body?.prompt || "").trim();
  } catch {
    return jsonResponse({ error: "JSON inválido." }, 400);
  }
  if (!prompt) {
    return jsonResponse({ error: "Falta el prompt de la imagen." }, 400);
  }

  try {
    const result = await env.AI.run("@cf/black-forest-labs/flux-1-schnell", {
      prompt: prompt.slice(0, 1200),
      num_steps: 4,
    });
    const b64 = result?.image;
    if (!b64 || typeof b64 !== "string") {
      return jsonResponse({ error: "Workers AI no devolvió imagen." }, 502);
    }
    const binary = Uint8Array.from(atob(b64), (c) => c.charCodeAt(0));
    return new Response(binary, {
      status: 200,
      headers: {
        "content-type": "image/jpeg",
        "cache-control": "no-store",
        "x-proxy-server-time": String(Math.floor(Date.now() / 1000)),
      },
    });
  } catch (_) {
    return jsonResponse({ error: "Error ejecutando Workers AI para generar la imagen." }, 502);
  }
}
