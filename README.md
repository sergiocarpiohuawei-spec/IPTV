# CarpioTV

Reproductor IPTV para Android (móvil, Android 10+), escrito en Kotlin + Jetpack Compose + Media3/ExoPlayer.

## Funciones
- Varias listas: **URL M3U/M3U8** o **Xtream Codes** (servidor, usuario, contraseña).
- Detección automática: si pegas una URL M3U de un servidor Xtream, ofrece convertirla.
- Selector de listas con última actualización y caducidad (Xtream).
- Info de la cuenta Xtream: estado, caducidad, conexiones.
- Carpetas según la lista, búsqueda en carpeta o global. Base de datos local para listas muy grandes.
- Reproductor: mini reproductor en vertical, pantalla completa inmersiva al girar, deslizar arriba/abajo para cambiar de canal dentro de la carpeta, relación de aspecto (Ajustar/Rellenar/Zoom), Picture-in-Picture, reconexión automática.
- Ajustes: tamaño de buffer; formato TS/HLS por lista Xtream.

## Instalar
Descarga `apk/CarpioTV-0.6.apk` en el móvil e instálalo (permite "orígenes desconocidos").

## Compilar
Android Studio, o `./gradlew assembleRelease` con el SDK de Android configurado.

## Enviar a TV
- **Fire TV**: instala el mismo APK en el Fire TV (por ejemplo con la app *Downloader*). En la tele la app funciona sola con el mando (abre tus listas). Para recibir canales del móvil, entra en *modo receptor* (icono arriba). Para copiar las listas del móvil a la tele, pulsa en el móvil el icono de subir (Enviar listas a la TV) con CarpioTV abierto en la tele.
- **TV LG / Smart TV DLNA**: aparecen solas en la lista de "Enviar a TV" si están en la misma wifi.
