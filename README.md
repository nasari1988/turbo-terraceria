# Navegador Videos

Navegador para Android con bloqueo de anuncios que detecta los videos de cualquier página y permite descargarlos.

## Cómo usarlo

1. Abre la página del video (escribe la dirección arriba o comparte el enlace a la app).
2. Reproduce el video unos segundos.
3. Toca **Videos (n)**, elige el video y toca **Descargar**.
4. El archivo queda en la carpeta **Descargas** del teléfono.

## Funciones

- Bloqueo de anuncios y ventanas emergentes (lista integrada y lista de StevenBlack, que se actualiza cada semana).
- Detecta videos mp4, webm, mkv y mov, y transmisiones HLS (.m3u8). Las transmisiones HLS se unen en un solo archivo y se admite el cifrado AES-128.
- Modo escritorio, pantalla completa y un menú para ver tus descargas.

No puede bajar videos con DRM ni el formato DASH (.mpd). En esos casos, usa la grabación de pantalla.

## Compilación

GitHub Actions compila la app con cada push a esta rama y publica `NavegadorVideos.apk` en Releases.
