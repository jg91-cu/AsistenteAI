# AsistenteAI

Aplicación Android de asistente de inteligencia artificial **híbrida** (local sin conexión + nube) construida con Kotlin y Jetpack Compose.

## Descargar APK

[![Descargar APK](https://img.shields.io/badge/Descargar-AsistenteAI.apk-2E7D32?style=for-the-badge&logo=android&logoColor=white)](https://github.com/jg91-cu/AsistenteAI/releases/latest/download/AsistenteAI.apk)

Enlace directo: `https://github.com/jg91-cu/AsistenteAI/releases/latest/download/AsistenteAI.apk`

> **Nota:** La descarga estará disponible en cuanto el flujo **Build Signed APK** termine en verde por primera vez en la pestaña **Actions**. Si el repositorio es privado, inicia sesión en GitHub antes de abrir el enlace.

## ¿Qué es esta APK y para qué sirve?

**AsistenteAI** es un asistente personal todo-en-uno para Android que combina modelos de IA locales (ejecutados directamente en el teléfono) con proveedores en la nube mediante tus propias API keys:

- **Modelos locales sin conexión (GGUF):** descarga, importa y ejecuta modelos de chat y visión en el dispositivo, con recomendación automática según la memoria RAM y hardware de tu equipo.
- **Proveedores en la nube (OpenAI, Anthropic, Gemini, DeepSeek, Kimi, OpenRouter, Ollama, LM Studio y endpoints personalizados):** incluye selección automática del mejor modelo disponible (con opción manual) y **rotación diaria de múltiples API keys de respaldo** cuando una alcanza su límite de cuota.
- **Asistente de voz:** reconocimiento de voz integrado offline (`sherpa-onnx`) o mediante Android/Google, además de activación en segundo plano.
- **Visión y documentos:** analiza imágenes y documentos adjuntos (PDF y otros archivos de texto) dentro del chat.
- **Plugins y acciones del dispositivo:**
  - **Super Permisos:** busca archivos de audio y video en varias carpetas y subcarpetas locales con botones para reproducirlos externamente o buscar/reproducir en YouTube, además de controles rápidos con botones interactivos en el chat (linterna, conectividad y abrir apps).
  - **Google Workspace, ETECSA y Banca Remota:** integraciones opcionales configurables desde el panel de plugins.
- **Memoria e instrucciones personalizadas:** guarda preferencias y reglas para adaptar las respuestas del asistente.

## Historial de cambios

Cada vez que se sincronizan cambios con `main`, GitHub Actions compila una nueva APK firmada y publica en la sección **[Releases](https://github.com/jg91-cu/AsistenteAI/releases/latest)** el **historial de cambios** extraído automáticamente de los mensajes de sincronización (commits).
