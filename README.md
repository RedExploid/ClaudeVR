# Ventanal

App para Meta Quest que abre [claude.ai](https://claude.ai) en su propia ventana, sin pasar por el navegador ni necesitar un PC.

> **App no oficial.** No está hecha, respaldada ni revisada por Anthropic. «Claude» es una marca de Anthropic y aquí solo se menciona para decir qué web abre. La app solo muestra la web oficial: necesitas tu propia cuenta y se aplican sus condiciones.

## Qué hace

- Mantiene tu sesión iniciada.
- Permite usar el micrófono, subir archivos y guardar descargas.
- Abre en el navegador los enlaces a otras webs.

La app no tiene servidor propio ni recopila datos. La sesión se guarda en el visor.

## Instalar

1. Activa el [modo desarrollador](https://developers.meta.com/vr/documentation/android-apps/enable-developer-mode/) del visor.
2. Descarga `Ventanal.apk` desde [este enlace](../../raw/main/Ventanal.apk).
3. Abre el archivo descargado en el visor y pulsa «Instalar»: el instalador de paquetes del propio visor es suficiente. También puedes hacerlo desde un PC con `adb install Ventanal.apk`.
4. Ábrelo desde la biblioteca, en «Orígenes desconocidos». Se llama «Ventanal».

Está pensado para Quest 3. El manifiesto también incluye Quest 2, Quest Pro y Quest 3S, donde no se ha probado.

Si tenías la versión anterior, llamada «Claude», desinstálala: Ventanal se instala como una app distinta y tendrás que volver a iniciar sesión.

## Iniciar sesión

Los botones de Google y Apple no funcionan dentro de la app, porque solo permiten entrar desde un navegador. Escribe el correo de tu cuenta, pulsa «Continue with email», abre el enlace en el móvil y [escribe en el visor el código](https://support.claude.com/en/articles/13189465-log-in-to-your-claude-account) que aparezca.

## Compilar

Necesitas Java 17 o posterior y el SDK de Android 36.

```sh
./gradlew testDebugUnitTest
CLAVE_KEYSTORE=/ruta/a/tu.keystore CLAVE_ALIAS=tu-alias CLAVE_CONTRASENA=… ./gradlew assembleRelease
```

La clave de firma del APK publicado no está en el repositorio. Un APK firmado con otra clave no puede actualizar al publicado: hay que desinstalarlo antes.
La versión `debug` abre `http://localhost:8000/` para probar contra una página local.
