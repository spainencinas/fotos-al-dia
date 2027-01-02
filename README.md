# Fotos al día

App Android (11 o más) que deja iguales los álbumes elegidos del móvil y una carpeta de OneDrive personal, permite archivar fotos en otras carpetas de OneDrive sin descargarlas y las busca por persona.

**Descarga:** https://github.com/spainencinas/fotos-al-dia/raw/main/fotos-al-dia.apk

- En OneDrive: `Fotos de móviles/<móvil>/<álbum>` (el nombre del álbum, sin la ruta del móvil) y `Fotos de móviles/Papelera/<móvil>/<álbum>`.
- Lo borrado en Cámara y WhatsApp pasa a esa papelera. Lo único que la app puede borrar en OneDrive es lo que lleva allí un año (`Graph.borraCaducada`).
- El reconocimiento de caras se hace entero en el móvil. Caras, nombres y grupos no salen de él, salvo en la copia cifrada que haga el usuario.
- Con una carpeta compartida por otra persona, la app entra con la cuenta propia y trabaja solo dentro de esa carpeta (`Graph.comparte`).
- Las miniaturas y listas ya vistas se guardan en la memoria privada de la app (hasta 400 MB) y se borran al cambiar de cuenta.
- Guardar hablando: usa el dictado del móvil, y el audio lo trata ese servicio. La app no pide el micrófono y solo recibe el texto, que entiende en el móvil (`Ordenes.java`).
- Se conecta a Microsoft (cuenta y OneDrive del usuario) y a GitHub, solo para buscar versiones nuevas. Sin servidor propio ni estadísticas.
- Configuración y sesión (cifrada con Android Keystore) se quedan en el móvil. El identificador de Microsoft no va en el código.

## Para desarrollar

- Motor: `Motor.java` y `Cola.java`. Personas: `Caras.java`, `Reconocedor.java`, `Indice.java`, `Buscador.java` y `Mejores.java`.
- Pruebas contra un OneDrive simulado: `pruebas/Pruebas.java`.
- Historial de cada sincronización: `Historial.java` y las tablas `sesiones` y `movimientos` de `Memoria.java`. Solo en el móvil, 90 días.
- Compilar: `VERSION=20 ANDROID_JAR=… JAR_RECURSOS=… LLAVE=… CLAVE_LLAVE=… app/compilar.sh`. Sin lambdas.
- Publicar: subir `fotos-al-dia.apk` y `version.txt` a `main`, con la misma llave de firma. La llave no se sube nunca.

## De otros

OpenCV 4.8.1 (Apache 2.0), modelo YuNet (MIT), modelo SFace (Apache 2.0) y libc++ (Apache 2.0 con excepción LLVM). Licencias en `app/terceros/licencias`.
