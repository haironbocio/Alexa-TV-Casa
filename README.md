# Alexa Android TV Controller (`com.alexatv.controller`)

Sistema completo para controlar un TV Box Android mediante comandos de voz desde un **Amazon Echo Dot**, compuesto por:

- **Aplicación Android (`android-app/`):** Kotlin + Jetpack Compose + Material Design 3 + Foreground Service persistente (`WSS`) + `AccessibilityService` + `MediaSession` + actualizaciones automáticas periódicas verificadas por SHA-256 desde GitHub.
- **Backend HTTPS/WSS (`backend/`):** Python 3.11 + FastAPI + SQLite + WebSocket persistente + verificación criptográfica oficial de Amazon Alexa (`ask-sdk-webservice-support`).
- **Amazon Alexa Custom Skill (`alexa-skill/`):** Interaction Models en español (`es-ES`, `es-MX`, `es-US`) y handlers ASK SDK Python.
- **Despliegue 24/7 (`Dockerfile`):** Listo para desplegar el backend en la nube (Railway, Fly.io o VPS) sin depender de un PC encendido.

## Documentación paso a paso
- [Análisis de arquitectura y limitaciones Android 13](documentation/01-arquitectura-y-limitaciones-android13.md)
- [Instalación de APK, permisos y actualizaciones](documentation/02-instalacion-apk-y-permisos-android13.md)
- [Despliegue del backend HTTPS y Alexa Skill](documentation/03-despliegue-backend-y-alexa.md)
- [Plan de pruebas y diagnóstico](documentation/04-plan-de-pruebas-y-diagnostico.md)

## Seguridad
Este repositorio **no incluye** claves secretas, archivos `.env`, bases de datos SQLite ni keystores. Configura siempre `ADMIN_API_KEY`, `PAIRING_SECRET` y `ALEXA_SKILL_ID` mediante variables de entorno en tu servidor.
