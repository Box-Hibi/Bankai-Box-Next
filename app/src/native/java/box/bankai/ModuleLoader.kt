package box.bankai

import android.app.Application
import dalvik.system.InMemoryDexClassLoader
import eu.kanade.tachiyomi.animesource.AnimeSource
import eu.kanade.tachiyomi.animesource.AnimeSourceFactory
import eu.kanade.tachiyomi.source.Source as MangaSource
import eu.kanade.tachiyomi.source.SourceFactory
import java.io.*
import java.nio.ByteBuffer
import java.util.zip.ZipInputStream
import okhttp3.*
import uy.kohesive.injekt.api.*

object ModuleLoader {
    private fun InputStream.bounded(max: Int): ByteArray {
        val result = ByteArrayOutputStream()
        val buf = ByteArray(16384)
        while (true) {
            val n = read(buf)
            if (n < 0) break
            require(result.size() + n <= max)
            result.write(buf, 0, n)
        }
        return result.toByteArray()
    }

    // The directory is a signed app asset. Network responses and user indices cannot set pins.
    private fun bytes(app: Application, e: Extension): ByteArray {
        val file = File(app.filesDir, "modules/" + e.digest)
        val limit = 8_000_000
        if (file.isFile && file.length() <= limit)
            file.readBytes().let { if (Host.verified(it, e.digest)) return it }
        val request =
            Request.Builder()
                .url(checked(e.url, listOf("github.com", "raw.githubusercontent.com")))
                .build()
        val bytes =
            mediaClient.newCall(request).execute().use { response ->
                if (response.code == 404 || response.code == 410) throw ModuleMissing()
                check(response.isSuccessful) { "Esta versión de la fuente ya no está disponible" }
                response.body.byteStream().bounded(limit)
            }
        check(Host.verified(bytes, e.digest)) { "La fuente cambió. Se canceló la activación." }
        file.parentFile?.mkdirs()
        file.writeBytes(bytes)
        return bytes
    }

    fun load(app: Application, e: Extension): List<Provider> {
        val code =
            ZipInputStream(bytes(app, e).inputStream()).use { zip ->
                while (checkNotNull(zip.nextEntry).name != "classes.dex") zip.closeEntry()
                zip.bounded(16_000_000)
            }
        val loader = InMemoryDexClassLoader(ByteBuffer.wrap(code), app.classLoader)
        return e.entry
            .split(';')
            .flatMap { path ->
                val cl = if (path.startsWith(".")) e.pkg + path else path
                when (val x = loader.loadClass(cl).getDeclaredConstructor().newInstance()) {
                    is AnimeSourceFactory -> x.createSources()
                    is SourceFactory -> x.createSources()
                    else -> listOf(x)
                }
            }
            .mapNotNull { node ->
                when (node) {
                    is AnimeSource -> Provider(e, node.id, node.name, node.lang, anime = node)
                    is MangaSource -> Provider(e, node.id, node.name, node.language, book = node)
                    else -> null
                }
            }
            .let { list ->
                list
                    .filter {
                        it.lang.substringBefore('-') in listOf("es", "ja", "all", "mul", "und")
                    }
                    .ifEmpty { list.take(1) }
            }
            .distinctBy { it.id }
            .also { check(it.isNotEmpty()) }
    }
}
