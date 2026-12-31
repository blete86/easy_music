# EasyMusic — Reproductor de Coche Universal (Android 4.1.2 a Android 15/16+)

![EasyMusic Banner](branding/EasyMusic_banner_logo.png)

**EasyMusic** es un reproductor musical ligero, 100 % offline y diseñado en modo horizontal con botones de gran tamaño para el salpicadero del coche.

## Iconos y Logos incluidos
- **Iconos clásicos (`mipmap-mdpi` a `mipmap-xxxhdpi`):** `ic_launcher.png` e `ic_launcher_round.png` listos para Android 4.1.2 (Samsung GT-I8260 usa `hdpi` 72×72 px) hasta móviles QHD+.
- **Icono adaptativo moderno (`mipmap-anydpi-v26`):** `ic_launcher_foreground.png` + `ic_launcher_background.xml` para Android 8.0 a Android 16+.
- **Logo horizontal integrado en cabecera (`drawable-*/logo_easymusic.png`):** Mostrado en la tarjeta superior del salpicadero en todas las densidades.
- **Carpeta `branding/`:** Incluye `EasyMusic_icon_512.png` y `EasyMusic_banner_logo.png` en alta resolución.

## Características principales
- **Compatibilidad universal (`minSdk 16` + `targetSdk 34`):** Firma dual **V1 (JAR)** + **V2** para instalarse tanto en el Samsung Galaxy Core GT-I8260 como en móviles y tablets con Android actual.
- **Escalado automático en 4 tamaños de pantalla:** Móviles compactos (`values`), smartphones actuales (`values-sw360dp`), tablets de 7"-8.5" / radios 2-DIN (`values-sw600dp`) y tablets de 10"-12"+ (`values-sw720dp`).
- **Pantalla siempre encendida** (`FLAG_KEEP_SCREEN_ON`) mientras la app está en uso.
- **Seguridad al volante:** Pausa automática al apagar el coche o desconectar el Bluetooth, soporte de mandos del volante (AVRCP) y envío de título/artista a la pantalla del coche.
