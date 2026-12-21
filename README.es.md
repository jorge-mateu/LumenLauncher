<p align="center"><img src=".github/icon.svg" width="96" height="96" alt=""></p>

<h1 align="center">Lumen Launcher</h1>

<p align="center">
  Tus apps de la tele en mosaico, un dock con las favoritas y nada más.<br>
  Las apps aparecen en unos 0,35 s en una Sony BRAVIA. Para Android TV y Fire TV; la interfaz está en castellano.
</p>

<p align="center"><a href="README.md">English</a> · <b>Español</b></p>

## Funciones

- **Mosaico**: el banner de TV de cada app, o su icono si no tiene. Las apps fijadas van en el dock.
- **Menú de cada app** (mantén OK o pulsa Menú): mover, fijar en el dock o quitar de él, ocultar
  y desinstalar las apps que hayas instalado tú. Desde el mismo menú puedes volver a mostrar
  las apps ocultas.
- **Cabecera**: Ajustes, **Fuentes** (las entradas de la tele, como HDMI) y el estado de la red
  (cable, Wi‑Fi o sin conexión), que abre los ajustes de red.
- **Arranque rápido**: las apps aparecen en unos 0,35 s en una Sony BRAVIA (Android 9). Dibuja
  la última pantalla directamente desde el disco antes de consultar
  al sistema, y el launcher arranca durante la animación de inicio (direct boot). Consulta
  [BENCHMARKS.md](BENCHMARKS.md).
- **Atrás vuelve al inicio**: un servicio de accesibilidad opcional hace que Atrás vuelva a
  Lumen desde apps que lo ignoran, como la TV en directo o AirScreen.
- **Texto de alto contraste**: respeta el ajuste de Android con superficies opacas y contorneadas.

## Descargar

Baja el APK de tu dispositivo desde la [página de versiones](https://github.com/jorge-mateu/LumenLauncher/releases) (en **Assets**); la tabla de
abajo indica cuál es. Después sigue los pasos de [Instalar](#instalar).

## Variantes

Una versión por tipo de dispositivo, para que cada APK lleve solo el código que necesita:

| Variante | Dispositivo | APK |
|---|---|---|
| `tcl` | Teles TCL | `LumenLauncher-TCL.apk` |
| `sony` | Teles Sony BRAVIA | `LumenLauncher-Sony.apk` |
| `stick` | Otros sticks Android TV (sin sintonizador) | `LumenLauncher-Stick.apk` |
| `firetv` | Amazon Fire TV (con los ajustes para Fire OS) | `LumenLauncher-FireTV.apk` |

Necesita Android 8.0 (API 26) o superior.

## Compilar

Hace falta JDK 17 o superior y el SDK de Android (`sdk.dir` en `local.properties`).

```
./gradlew test                  # tests unitarios
./gradlew ktlintCheck detekt    # estilo y análisis estático
./gradlew assembleTclRelease    # o assembleSonyRelease, assembleStickRelease, assembleFiretvRelease
```

Los APK quedan en `app/build/outputs/apk/<variante>/release/`.

## Instalar

Con la depuración por ADB activada en las opciones de desarrollador de la tele:

```
scripts/install.sh <ip-de-la-tele>:5555 [apk]
```

Para instalar un APK descargado, pasa su ruta como `[apk]`. Si no le pasas ninguno, el script elige la versión según el fabricante de la tele. Además:

- compila la app a código nativo, lo que reduce en un tercio el tiempo hasta que aparecen las apps;
- concede `WRITE_SECURE_SETTINGS`, para que el servicio de Atrás pueda volver a activarse solo
  después de un cierre forzado;
- en Fire TV, arranca un vigilante que abre Lumen cuando Home lleva al launcher de Amazon
  (en 1 s en vez de 5). Se detiene al reiniciar: vuelve a ejecutar
  `scripts/fire-tv-home.sh <dispositivo>`.

Después pulsa Home y, si la tele pregunta qué pantalla de inicio usar, elige Lumen Launcher.
Para que Atrás vuelva al inicio, activa **Lumen: Atrás vuelve al inicio** en los ajustes de
accesibilidad de la tele.

## Notas

- Probado solo en cuatro aparatos: una TCL C06 (Android 11), una Sony BRAVIA (Android 9), un Xiaomi
  Mi TV Stick y un Fire TV (Fire OS 7). Otros modelos pueden necesitar cambios.
- Instalar solo el APK, sin `scripts/install.sh` por adb, deja fuera la compilación a código nativo
  (arranque más lento hasta que Android perfila la app) y el permiso `WRITE_SECURE_SETTINGS`: sin
  él, tras forzar la detención de Lumen el servicio de Atrás queda apagado hasta que lo actives
  otra vez en los ajustes de accesibilidad. En Fire TV el vigilante de Home también necesita adb.
- Proyecto independiente: sin afiliación ni respaldo de Sony, TCL, Xiaomi, Amazon ni Google. Sus
  nombres son marcas de sus dueños.
- Las versiones release se firman con tu propia clave si existe `keystore.properties` junto a este
  fichero, y con la clave de depuración si no. Crea la clave una vez con
  `keytool -genkeypair -keystore lumen-release.jks -storetype PKCS12 -alias lumen -keyalg RSA -keysize 4096 -validity 10950 -dname "CN=Lumen Launcher"`
  y escribe `keystore.properties` con `storeFile=lumen-release.jks`, `storePassword=`,
  `keyAlias=lumen` y `keyPassword=` (la misma contraseña). Guarda una copia de los dos ficheros en
  un lugar seguro: sin ellos no se instala ninguna actualización sobre una copia firmada con esa
  clave. Un dispositivo con una copia firmada con la clave de depuración necesita antes
  `adb uninstall com.lumen.launcher` una vez, lo que restablece el orden de los tiles.
- Para avisar de una vulnerabilidad, consulta [SECURITY.md](SECURITY.md).

## Licencia

[GPL-3.0](LICENSE). Copyright © 2026 Jorge Mateu.
