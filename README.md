# Bankai Box

Android 8 o posterior. Este proyecto conserva el icono del gato y se instala en paralelo a las ediciones anteriores. El identificador de prueba es `com.boxhibi.bankai.next.preview`.

## Compilación
GitHub Actions ejecuta el flujo Android con Java 17, Gradle 8.11.1 y SDK 36 al actualizar main. Se puede iniciar manualmente desde Actions. En local, ejecutar `python3 tools/catalog.py` antes de `gradle -PbankaiTrial=true :app:assembleDebug`.

La compilación de prueba genera una clave efímera. Para actualizaciones persistentes, configurar los secretos BANKAI_NEXT_CERT_SHA256, BANKAI_NEXT_KEYSTORE_BASE64, BANKAI_NEXT_STORE_PASSWORD, BANKAI_NEXT_KEY_ALIAS y BANKAI_NEXT_KEY_PASSWORD. Conservar la clave privada fuera de GitHub y del código fuente.

## Datos
El catálogo local deriva de Anime Offline Database de manami-project. Ver los avisos de app/src/main/assets y el script de generación. El Worker de cloud/worker.mjs sirve la temporada actual desde Jikan, AniList o Bangumi y mantiene una caché de una hora. No recibe búsquedas, cuentas ni historial. Las fichas pueden carecer de episodios. Disponibilidad, idiomas y calidad dependen del proveedor. El lector carga una fuente de manga a la vez. Las extensiones verificadas por huella se ejecutan en otro proceso con los mismos permisos de la aplicación.

El historial y los favoritos se guardan en el dispositivo. El APK de prueba se encuentra en los artefactos de la ejecución de Android durante 30 días.
