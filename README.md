# Bankai Box

Android 8 o posterior. Este proyecto conserva el icono del gato y comparte identificador de prueba con Bankai Box 2.0. Exporta una copia de seguridad antes de desinstalar una prueba anterior. El identificador de prueba es `com.boxhibi.bankai.next.preview`.

## Compilación
GitHub Actions ejecuta el flujo Android con Java 17, Gradle 8.11.1 y SDK 36 al actualizar main. Se puede iniciar manualmente desde Actions. En local, ejecutar `python3 tools/catalog.py` antes de `gradle -PbankaiTrial=true :app:assembleDebug`.

La compilación de prueba genera una clave efímera. Para actualizaciones persistentes, configurar los secretos BANKAI_NEXT_CERT_SHA256, BANKAI_NEXT_KEYSTORE_BASE64, BANKAI_NEXT_STORE_PASSWORD, BANKAI_NEXT_KEY_ALIAS y BANKAI_NEXT_KEY_PASSWORD. Conservar la clave privada fuera de GitHub y del código fuente.

## Datos
El catálogo local deriva de Anime Offline Database de manami-project. Ver los avisos de app/src/main/assets y el script de generación. El Worker de cloud/worker.mjs sirve la temporada actual desde Jikan, AniList o Bangumi y mantiene una caché de una hora. No recibe búsquedas, cuentas ni historial. Las fichas pueden carecer de episodios. Disponibilidad, idiomas y calidad dependen del proveedor. El lector consulta primero el índice, permite seleccionar una colección y limita a dos las búsquedas simultáneas. El dispositivo solicita los capítulos o episodios por identificador y resuelve las páginas y el video en el origen. La precarga usa redes sin coste medido de forma predeterminada.

## Catálogo compartido
GitHub Actions ejecuta index.yml cada doce horas en un emulador sin cuentas. Procesa las primeras páginas de novedades y populares y consulta el detalle de una selección por fuente. El publicador usa OIDC de GitHub para identificarse ante la función bankai-publish. Supabase aplica permisos de solo lectura al acceso público. Cloudflare Workers consulta esa base de datos, guarda los listados en KV y sirve la caché. Si la recopilación no contiene una obra, Android sigue consultando las extensiones disponibles. El servicio no almacena video, páginas de lectura, cookies ni credenciales de reproducción.

El Worker desplegado utiliza el enlace INDEX de Workers KV. El código de la función de publicación y la migración están en cloud. El repositorio solo contiene la clave pública de lectura. La actualización de los servicios desplegados se hace por separado del APK.

## Extensiones
 Las extensiones verificadas por huella se ejecutan en otro proceso con los mismos permisos de la aplicación.

El historial y los favoritos se guardan en el dispositivo. El APK de prueba se encuentra en los artefactos de la ejecución de Android durante 30 días.
