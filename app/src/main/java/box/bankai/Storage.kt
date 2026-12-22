package box.bankai

import android.content.*
import android.net.Uri
import android.util.AtomicFile
import androidx.work.*
import java.io.*
import kotlinx.coroutines.*
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody

data class Mark(
    val work: String = "",
    val position: Long = 0,
    val length: Long = 0,
    val finished: Boolean = false,
    val time: Long = 0,
) {
    val ratio
        get() =
            if (finished) 1f else (position.toFloat() / length.coerceAtLeast(1)).coerceIn(0f, 1f)
}

data class Star(val on: Boolean = false, val time: Long = 0)

// Display-only references. Never deserialize remote Work objects, network headers or file paths.
data class Bookmark(val title: String, val source: String, val kind: String, val time: Long)

private val safeId = Regex("[a-f0-9]{64}")

fun History.pending(known: Set<String>): List<Work> {
    val byWork = marks.entries.groupBy { it.value.work }
    return (stars.filterValues { it.on }.keys + byWork.keys).mapNotNull { id ->
        if (!safeId.matches(id) || id in known) return@mapNotNull null
        val b = refs.orEmpty()[id]
        val latest = byWork[id].orEmpty().maxByOrNull { it.value.time }
        val parts = latest?.let { listOf(Part(it.key, "Último avance")) }.orEmpty()
        Work(
            id,
            b?.title?.take(180) ?: "Obra pendiente · " + id.take(8),
            b?.kind ?: "anime",
            "pending:$id",
            "",
            "",
            b?.source.orEmpty().take(120),
            emptyList(),
            parts,
        )
    }
}

fun History.checkRemote(): History {
    require(schema == 1)
    require(stars.keys.all { safeId.matches(it) })
    require(
        marks.all { (id, m) ->
            safeId.matches(id) && safeId.matches(m.work) && m.position >= 0 && m.length >= 0
        }
    )
    require(
        refs.orEmpty().all { (k, b) ->
            safeId.matches(k) &&
                b.title.length <= 180 &&
                b.source.length <= 120 &&
                b.kind in
                    listOf("manga", "comic", "manhwa", "manhua", "anime", "movie", "special", "ova")
        }
    )
    return this
}

data class History(
    val stars: Map<String, Star> = emptyMap(),
    val marks: Map<String, Mark> = emptyMap(),
    val schema: Int = 1,
    val refs: Map<String, Bookmark>? = null,
) {
    fun merge(other: History): History {
        require(other.schema == 1)
        val stars2 = stars.toMutableMap()
        val marks2 = marks.toMutableMap()
        val refs2 = refs.orEmpty().toMutableMap()
        other.stars.forEach { (k, v) ->
            val a = stars2[k]
            if (a == null || v.time > a.time || (v.time == a.time && !v.on)) stars2[k] = v
        }
        val order =
            compareBy<Mark> { it.time }
                .thenBy { it.finished }
                .thenBy { it.position }
                .thenBy { it.length }
                .thenBy { it.work }
        other.marks.forEach { (k, v) ->
            val a = marks2[k]
            if (a == null || order.compare(v, a) > 0) marks2[k] = v
        }
        val cmp =
            compareBy<Bookmark> { it.time }
                .thenBy { it.title }
                .thenBy { it.source }
                .thenBy { it.kind }
        other.refs.orEmpty().forEach { (k, v) ->
            if (refs2[k]?.let { cmp.compare(it, v) < 0 } != false) refs2[k] = v
        }
        return History(stars2, marks2, refs = refs2.ifEmpty { null })
    }
}

fun History.payload(): ByteArray {
    val bytes = json.toJson(this).toByteArray(Charsets.UTF_8)
    require(bytes.size <= 5_000_000) { "Tu historial supera 5 MB. Se conserva la copia local." }
    return bytes
}

fun sync(
    url: String,
    user: String,
    password: String,
    local: History,
    transport: Call.Factory = client,
): History {
    val endpoint = checked(url.trimEnd('/') + "/bankai-v1.json")
    require(user.isNotBlank() && password.isNotBlank())
    val base =
        Request.Builder()
            .url(endpoint)
            .header("Authorization", Credentials.basic(user, password, Charsets.UTF_8))
    val merged =
        transport.newCall(base.get().build()).execute().use { result ->
            when (result.code) {
                404 -> {
                    base.header("If-None-Match", "*")
                    local
                }
                200 -> {
                    val etag =
                        requireNotNull(result.header("ETag")) { "El servidor debe admitir ETag" }
                    base.header("If-Match", etag)
                    val raw = result.limited()
                    val root = com.google.gson.JsonParser.parseString(raw).asJsonObject
                    require(
                        root.get("schema")?.asInt == 1 && root.has("marks") && root.has("stars")
                    )
                    local.merge(json.fromJson(raw, History::class.java).checkRemote())
                }
                else -> error("No se pudo leer la cuenta (HTTP " + result.code + ")")
            }
        }
    val upload = merged.payload().toRequestBody("application/json".toMediaType())
    transport.newCall(base.put(upload).build()).execute().use {
        require(it.isSuccessful) {
            if (it.code == 412) "El progreso cambió. Sincroniza de nuevo."
            else "Error al guardar (HTTP " + it.code + ")"
        }
    }
    return merged
}

fun File.writeJson(value: Any) {
    parentFile?.mkdirs()
    val atom = AtomicFile(this)
    val out = atom.startWrite()
    try {
        out.write(json.toJson(value).toByteArray())
        atom.finishWrite(out)
    } catch (e: Exception) {
        atom.failWrite(out)
        throw e
    }
}

inline fun <reified T> File.readJson(): T =
    json.fromJson(AtomicFile(this).readFully().toString(Charsets.UTF_8), T::class.java)

fun Context.repoFile(url: String) = File(filesDir, "repos/" + hash(url))

fun Context.offline(id: String) = File(filesDir, "saved/$id")

fun Context.downloadIndex(): List<Work> =
    File(filesDir, "saved")
        .listFiles()
        .orEmpty()
        .mapNotNull { runCatching { File(it, "work.json").readJson<Work>() }.getOrNull() }
        .filter { it.source != "local" && it.parts.size == 1 }
        .sortedWith(
            compareBy<Work> { canonical(it.title) }
                .thenBy { it.id }
                .thenBy { it.parts.first().season }
                .thenBy { it.parts.first().ordinal() ?: Float.MAX_VALUE }
                .thenBy { it.parts.first().title }
        )

fun Part.filesPresent(): Boolean {
    val links = if (pages.isNotEmpty()) pages else listOf(video)
    return links.all { path ->
        runCatching {
                val uri = java.net.URI(path)
                if (uri.scheme != "file") return@runCatching false
                val f = File(uri)
                f.isFile &&
                    f.canRead() &&
                    f.length() > 0 &&
                    (pages.isNotEmpty() || byteSize <= 0 || f.length() == byteSize)
            }
            .getOrDefault(false)
    }
}

fun Context.saved() = downloadIndex().filter { it.parts.single().filesPresent() }

fun Context.jobFile(id: String) = File(filesDir, "jobs/$id")

data class JobSpec(val work: Work, val hosts: List<String>)

fun Context.enqueue(w: Work, p: Part, hosts: List<String>) {
    jobFile(p.id).writeJson(JobSpec(w.copy(parts = listOf(p)), hosts))
    val job =
        OneTimeWorkRequestBuilder<SaveWorker>()
            .setInputData(workDataOf("id" to p.id))
            .setInitialDelay(downloadDelay(getSharedPreferences("bankai",0).getInt("downloadHour",-1),java.util.Calendar.getInstance()),java.util.concurrent.TimeUnit.MILLISECONDS)
            .setConstraints(
                Constraints.Builder().setRequiredNetworkType(if(getSharedPreferences("bankai",0).getBoolean("wifi",false))NetworkType.UNMETERED else NetworkType.CONNECTED).build()
            )
            .addTag("bankai")
            .addTag("part-" + p.id)
            .build()
    WorkManager.getInstance(this).enqueueUniqueWork(p.id, ExistingWorkPolicy.KEEP, job)
}

internal fun downloadDelay(hour:Int,now:java.util.Calendar):Long {
    if(hour !in 0..23 || now.get(java.util.Calendar.HOUR_OF_DAY)==hour)return 0L
    val start=now.clone() as java.util.Calendar
    start.set(java.util.Calendar.HOUR_OF_DAY,hour)
    start.set(java.util.Calendar.MINUTE,0)
    start.set(java.util.Calendar.SECOND,0)
    start.set(java.util.Calendar.MILLISECOND,0)
    if(start.before(now))start.add(java.util.Calendar.DAY_OF_YEAR,1)
    return start.timeInMillis-now.timeInMillis
}

class SaveWorker(val ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result =
        withContext(Dispatchers.IO) {
            val id = inputData.getString("id") ?: return@withContext Result.failure()
            val dest = ctx.offline(id)
            val tmp = File(ctx.cacheDir, "resume-$id")
            var retry = false
            try {
                tmp.mkdirs()
                val job = ctx.jobFile(id).readJson<JobSpec>()
                val w = job.work
                val p = w.parts.single()
                val links = if (w.book) p.pages else listOf(p.video)
                suspend fun download(link: String, name: String, step: Int): String {
                    val output = File(tmp, name)
                    val fingerprint = File(tmp, "$name.done")
                    val partial = File(tmp, "$name.part")
                    val validator = File(tmp, "$name.etag")
                    val key = hash(link)
                    val final = Uri.fromFile(File(dest, name)).toString()
                    if (
                        output.length() > 0 &&
                            fingerprint.isFile &&
                            fingerprint.readText() == "$key:${output.length()}"
                    )
                        return final
                    val tag =
                        if (validator.isFile)
                            validator.readLines().let {
                                if (it.firstOrNull() == key) it.getOrNull(1) else null
                            }
                        else null
                    val offset = if (!tag.isNullOrBlank()) partial.length() else 0L
                    val req =
                        Request.Builder()
                            .url(checked(link, job.hosts))
                            .apply {
                                if (link != w.cover) p.headers?.forEach { (k, v) -> header(k, v) }
                                header("Accept-Encoding", "identity")
                                if (offset > 0) {
                                    header("Range", "bytes=$offset-")
                                    header("If-Range", checkNotNull(tag))
                                }
                            }
                            .build()
                    (if (w.external) mediaClient else client).newCall(req).execute().use { res ->
                        if (res.code == 416) {
                            partial.delete()
                            validator.delete()
                            throw IOException("Rango vencido")
                        }
                        if (res.code >= 500 || res.code == 429)
                            throw IOException("Servidor ocupado")
                        require(res.isSuccessful)
                        val append = res.code == 206
                        val range = res.header("Content-Range").orEmpty()
                        if (
                            append &&
                                (offset <= 0 ||
                                    !range.startsWith("bytes $offset-") ||
                                    res.header("ETag")?.let { it != tag } == true)
                        ) {
                            partial.delete()
                            validator.delete()
                            throw IOException("Rango no válido")
                        }
                        val b = checkNotNull(res.body)
                        val kind = b.contentType()?.toString().orEmpty().lowercase()
                        require(
                            listOf("mpegurl", "dash+xml", "text/html", "application/json").none {
                                it in kind
                            }
                        )
                        val size =
                            if (append)
                                range.substringAfterLast('/').toLongOrNull()
                                    ?: error("Tamaño desconocido")
                            else b.contentLength()
                        val limit = if (w.book || step < 0) 40_000_000L else 6_000_000_000L
                        require(size <= limit)
                        if(size>0) require(tmp.usableSpace > size-(if(append)offset else 0L)+32_000_000L) { "Espacio insuficiente" }
                        if (!append) {
                            partial.delete()
                            validator.delete()
                            res.header("ETag")
                                ?.takeIf { it.startsWith('"') }
                                ?.let { validator.writeText(key + "\n" + it) }
                        }
                        var count = if (append) offset else 0L
                        val baseBytes=count
                        val started=android.os.SystemClock.elapsedRealtime()
                        var last = -1
                        b.byteStream().use { stream ->
                            FileOutputStream(partial, append).use { out ->
                                val buf = ByteArray(65536)
                                while (true) {
                                    ensureActive()
                                    val n = stream.read(buf)
                                    if (n < 0) break
                                    count += n
                                    require(count <= limit)
                                    out.write(buf, 0, n)
                                    if (step >= 0) {
                                        val pct =
                                            ((step * 100L +
                                                    if (size > 0) count * 100 / size else 0) /
                                                    links.size)
                                                .toInt()
                                                .coerceIn(0, 99)
                                        if (pct > last) {
                                            val elapsed=(android.os.SystemClock.elapsedRealtime()-started).coerceAtLeast(1)
                                            val bps=(count-baseBytes)*1000L/elapsed
                                            val eta=if(bps>0 && size>count && !w.book)" · "+((size-count)/bps)+" s" else ""
                                            setProgress(workDataOf("pct" to pct,"rate" to (""+(bps/1024)+" KiB/s"+eta)))
                                            last = pct
                                        }
                                    }
                                }
                            }
                        }
                        if (count == 0L || size >= 0 && count != size)
                            throw IOException("Descarga incompleta")
                    }
                    if(w.book && step>=0){
                        val bounds=android.graphics.BitmapFactory.Options().apply{inJustDecodeBounds=true}
                        android.graphics.BitmapFactory.decodeFile(partial.path,bounds)
                        if(bounds.outWidth<=0 || bounds.outHeight<=0){
                            partial.delete();validator.delete()
                            throw IOException("Página dañada")
                        }
                    }
                    check(partial.renameTo(output))
                    validator.delete()
                    fingerprint.writeText("$key:${output.length()}")
                    return final
                }
                val paths =
                    links.mapIndexed { i, url ->
                        download(url, if (w.book) "$i.img" else "video.mp4", i)
                    }
                suspend fun optional(url: String, name: String): String =
                    try {
                        download(url, name, -1)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        ""
                    }
                suspend fun extras(list: List<MediaTrack>, sub: Boolean): List<MediaTrack> =
                    list.mapIndexedNotNull { i, t ->
                        val suffix = t.url.substringBefore('?').substringAfterLast('.').lowercase()
                        val ext =
                            if (sub)
                                suffix.takeIf { it in listOf("srt", "vtt", "ssa", "ass", "ttml", "dfxp") }
                                    ?: "vtt"
                            else "m4a"
                        optional(t.url, (if (sub) "sub" else "audio") + "$i.$ext")
                            .takeIf { it.isNotBlank() }
                            ?.let { t.copy(url = it) }
                    }
                val original =
                    p.subtitles.orEmpty().ifEmpty {
                        if (p.subtitle.isBlank()) emptyList()
                        else listOf(MediaTrack(p.subtitle, p.subLang ?: "es"))
                    }
                val subs = extras(original, true)
                val audio = extras(p.audios.orEmpty(), false)
                val part =
                    if (w.book) p.copy(pages = paths, pageList = "", headers = null, memo = null)
                    else
                        p.copy(
                            video = paths.first(),
                            subtitle = subs.firstOrNull()?.url.orEmpty(),
                            subLang = subs.firstOrNull()?.language,
                            subtitles = subs,
                            audios = audio,
                            pageList = "",
                            headers = null,
                            memo = null,
                            byteSize = File(tmp, "video.mp4").length(),
                            missingExtras =
                                subs.size < original.size || audio.size < p.audios.orEmpty().size,
                        )
                val cover =
                    if (w.book) paths.first()
                    else if (w.cover.isNotBlank()) optional(w.cover, "cover.img") else ""
                ensureActive()
                File(tmp, "work.json")
                    .writeJson(
                        w.copy(
                            parts = listOf(part),
                            cover = cover,
                            banner = "",
                            details = "",
                            memo = null,
                        )
                    )
                tmp.listFiles()
                    .orEmpty()
                    .filter { it.extension in listOf("done", "part", "etag") }
                    .forEach { it.delete() }
                dest.parentFile?.mkdirs()
                if (dest.exists()) {
                    val good =
                        runCatching {
                                File(dest, "work.json")
                                    .readJson<Work>()
                                    .parts
                                    .single()
                                    .filesPresent()
                            }
                            .getOrDefault(false)
                    if (good) {
                        tmp.deleteRecursively()
                        return@withContext Result.success()
                    }
                    dest.deleteRecursively()
                }
                check(tmp.renameTo(dest))
                Result.success()
            } catch (e: CancellationException) {
                retry = true
                throw e
            } catch (e: IOException) {
                retry = runAttemptCount < 2
                if (retry) Result.retry() else Result.failure()
            } catch (_: Exception) {
                Result.failure()
            } finally {
                if (!retry) ctx.jobFile(id).delete()
            }
        }
}
