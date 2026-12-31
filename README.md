# Reproductor de Música Coche Universal v2.0 (Android 4.1.2 a Android 14/15+)

Reproductor ligero, 100% offline y diseñado en modo horizontal con escalado automático para cualquier pantalla (móviles compactos, smartphones modernos, pantallas Android de coche y tablets de 7" a 12"+).

## Novedades de la versión 2.0
- **Compatibilidad Universal (`minSdk 16` + `targetSdk 34`):**
  - Funciona en el **Samsung GT-I8260 (Android 4.1.2 Jelly Bean)** mediante firma **V1 (JAR Signature)** y aislamiento de clases para máquina virtual Dalvik.
  - Se instala y funciona sin bloqueos en **Android 13, 14, 15+** mediante firma **V2**, permisos granulares en tiempo de ejecución (`READ_MEDIA_AUDIO`) y reproducción por `ContentUris` compatible con *Scoped Storage*.
- **Escalado automático en 4 niveles de pantalla:**
  - `values` (`sw320dp`): Móviles compactos de 4" - 4.7" (Samsung GT-I8260).
  - `values-sw360dp`: Smartphones actuales de 5.5" - 6.8".
  - `values-sw600dp`: Tablets de 7" - 8.5" y radios Android 2-DIN de coche.
  - `values-sw720dp`: Tablets grandes de 10" - 12"+.
- **Integración Bluetooth mejorada:** En móviles Android 5.0+ activa además `MediaSession` nativo para enviar el título de la canción y artista a la pantalla de la radio del coche (AVRCP), manteniendo `MediaButtonReceiver` clásico en Android 4.1.2.
- **Pantalla siempre encendida (`FLAG_KEEP_SCREEN_ON`)** y **100% offline** (sin permiso de Internet).
