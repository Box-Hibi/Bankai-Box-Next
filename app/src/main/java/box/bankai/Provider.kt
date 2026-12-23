@file:Suppress("DEPRECATION")

package box.bankai

import eu.kanade.tachiyomi.animesource.AnimeSource
import eu.kanade.tachiyomi.animesource.model.*
import eu.kanade.tachiyomi.animesource.online.AnimeHttpSource
import eu.kanade.tachiyomi.source.Source as MangaSource
import eu.kanade.tachiyomi.source.model.SChapter
import eu.kanade.tachiyomi.source.model.SManga
import eu.kanade.tachiyomi.source.online.HttpSource
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.*
import okhttp3.Headers
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

val Work.external
    get() = source.startsWith("ext:")

private fun String?.memoObject() = Json.parseToJsonElement(this ?: "{}").jsonObject

private fun String?.secureUrl() = runCatching { checked(orEmpty()).toString() }.getOrDefault("")

private fun Long.dateString() =
    if (this <= 0) ""
    else Instant.ofEpochMilli(this).atZone(ZoneId.systemDefault()).toLocalDate().toString()

private fun Headers?.forMedia() =
    listOf("Referer", "Origin", "User-Agent", "Accept-Language")
        .mapNotNull { k -> this?.get(k)?.let { k to it } }
        .toMap()

val audioOptions = listOf("Castellano", "Español latino", "Japonés")

fun languageCode(name: String): String {
    val s = name.lowercase().replace('_', '-')
    val words = canonical(s).split(' ').toSet()
    return when {
        "es-419" in s ||
            "es-mx" in s ||
            words.any { it in listOf("latino", "latina", "latam", "lat") } -> "es-419"
        "es-es" in s || words.any { it in listOf("castellano", "españa", "castilian", "cast") } ->
            "es-ES"
        "日本語" in s || words.any { it in listOf("japones", "japanese", "jpn", "japon", "ja") } ->
            "ja"
        "español" in s || "spanish" in s || "es" in words -> "es"
        else -> ""
    }
}

fun audioRank(name: String, preferred: Int): Int {
    val code = languageCode(name)
    return if (code.isEmpty() || code == "es") 1
    else if (code == listOf("es-ES", "es-419", "ja").getOrNull(preferred)) 0 else 2
}

private val episodeNumber = Regex("""(?i)(?:episodio|episode|cap[ií]tulo|chapter|cap|ep|ch|[0-9]e)\.?\s*[:#-]?\s*([0-9]+(?:[.,][0-9]+)?)""")
private val numeral = Regex("""[0-9]+(?:[.,][0-9]+)?""")

fun Part.ordinal(): Float? =
    number?.takeIf { it.isFinite() && it >= 0 }
        ?: episodeNumber.findAll(title).lastOrNull()?.groupValues?.get(1)?.replace(',', '.')?.toFloatOrNull()
        ?: numeral.find(title)?.value?.replace(',', '.')?.toFloatOrNull()

fun ordered(parts: List<Part>): List<Part> =
    parts.sortedWith(compareBy<Part> { it.season }.thenBy { it.ordinal() ?: Float.MAX_VALUE })

// Preserve previously stored part IDs and skip parallel translations when progressing.
fun Work.following(p: Part): Part? {
    val at = parts.indexOfFirst { it.id == p.id }
    if (at < 0) return null
    val remaining =
        parts.drop(at + 1).dropWhile {
            p.edition != null &&
                p.ordinal() != null &&
                it.ordinal() == p.ordinal() &&
                it.season == p.season
        }
    val next = remaining.firstOrNull() ?: return null
    return if (p.edition == null || next.ordinal() == null) next
    else
        remaining
            .takeWhile { it.ordinal() == next.ordinal() && it.season == next.season }
            .firstOrNull { it.edition == p.edition } ?: next
}

internal fun Work.seenAll(marks: Map<String,Mark>): Boolean {
    val editions = parts.filter { it.edition != null && it.ordinal()!=null && marks[it.id]?.finished==true }
        .map { it.season to it.ordinal() }.toSet()
    return parts.isNotEmpty() && pendingSeasons.isNullOrEmpty() && parts.all {
        marks[it.id]?.finished==true || (it.edition!=null && (it.season to it.ordinal()) in editions)
    }
}
internal fun Work.progressTarget(marks: Map<String,Mark>): Part? {
    val furthest = parts.lastOrNull { marks.containsKey(it.id) } ?: return null
    if (marks[furthest.id]?.finished!=true) return furthest
    return following(furthest) ?: furthest
}
fun videoKind(m: SAnime): String {
    val labels = m.getGenres().orEmpty().map(::canonical)
    val name = canonical(m.title)
    return when {
        labels.any { it in listOf("movie", "pelicula", "film", "映画") } ||
            name.endsWith(" movie") ||
            name.startsWith("pelicula ") -> "movie"
        "ona" in labels || name.endsWith(" ona") -> "ona"
        labels.any { it in listOf("ova", "oad") } || name.endsWith(" ova") -> "ova"
        labels.any { it in listOf("special", "especial", "specials") } ||
            name.endsWith(" especial") -> "special"
        else -> "anime"
    }
}

fun Provider.inScope(source: String, wantBook: Boolean?) =
    (source.isBlank() || id == source) && (wantBook == null || wantBook == isBook)

fun validPage(link: String, base: String?): String {
    if (link.isBlank()) return ""
    val absolute = link.toHttpUrlOrNull()
    if (absolute != null) return absolute.toString().secureUrl()
    val origin = base?.toHttpUrlOrNull() ?: return ""
    val resolved = origin.resolve(link) ?: return ""
    return if (resolved.host == origin.host) resolved.toString().secureUrl() else ""
}

data class Stream(val name: String, val resolve: suspend () -> Part)

class Provider(
    val ext: Extension,
    val sourceId: Long,
    val name: String,
    val lang: String,
    val anime: AnimeSource? = null,
    val book: MangaSource? = null,
    private val remote: CatalogPort? = null,
) {
    val isBook get()=if(remote!=null)!ext.anime else book!=null
    val hasLatest get()=remote?.latest ?: runCatching{anime?.supportsLatest ?: book?.supportsLatest ?: false}.getOrDefault(false)
    val id = "ext:" + ext.pkg + ":" + sourceId
    val label =
        when (lang.substringBefore('-')) {
            "es" -> "$name · ES"
            "ja" -> "$name · JP"
            else -> name
        }

    private fun art(link:String?):String {
        val value=link.orEmpty().trim()
        if(value.isBlank())return ""
        if(value.startsWith("//"))return ("https:"+value).secureUrl()
        if(value.startsWith("http://"))return ("https://"+value.removePrefix("http://")).secureUrl()
        if(value.startsWith("https://"))return value.secureUrl()
        return validPage(value,(anime as? AnimeHttpSource)?.baseUrl ?: (book as? HttpSource)?.baseUrl)
    }

    private fun bookType(m: SManga): String {
        val text = m.genres.joinToString(" ").lowercase()
        return when (m.originalLanguage?.substringBefore('-')) {
            "ko" -> "manhwa"
            "zh" -> "manhua"
            "ja" -> "manga"
            else ->
                when {
                    "manhwa" in text -> "manhwa"
                    "manhua" in text -> "manhua"
                    "manga" in text -> "manga"
                    else -> "comic"
                }
        }
    }

    suspend fun list(q: String, page: Int, latest:Boolean=false): Source {
        remote?.let{return it.list(q,page,latest)}
        val more: Boolean
        val items =
            if (anime != null) {
                val result =
                    if(latest)anime.getLatestUpdates(page)
                    else if (q.isBlank()) anime.getPopularAnime(page)
                    else anime.getSearchAnime(page, q, anime.getFilterList())
                more = result.hasNextPage
                result.animes.map { m ->
                    Work(
                        hash(id + "|" + m.url),
                        m.title,
                        videoKind(m),
                        id,
                        art(m.thumbnail_url),
                        art(m.background_url),
                        m.description.orEmpty(),
                        m.getGenres().orEmpty()+statusTag(m.status),
                        emptyList(),
                        details = m.url,
                        memo = m.memo.toString(),
                        author = m.author,
                        seasonal = m.fetch_type == FetchType.Seasons,
                    )
                }
            } else {
                val b = checkNotNull(book)
                val result =
                    if(latest)b.getLatestUpdates(page)
                    else if (q.isBlank()) b.getPopularManga(page)
                    else b.getSearchManga(page, q, b.getFilterList())
                more = result.hasNextPage
                result.mangas.map { m ->
                    Work(
                        hash(id + "|" + m.url),
                        m.title,
                        bookType(m),
                        id,
                        art(m.thumbnail_url),
                        art(m.banner),
                        m.description.orEmpty(),
                        m.genres,
                        emptyList(),
                        details = m.url,
                        memo = m.memo.toString(),
                        aliases = m.altTitles,
                        author = m.author,
                        reference =
                            m.trackers[SManga.Tracker.MyAnimeList]?.toLongOrNull()?.let {
                                "mal:$it"
                            },
                    )
                }
            }
        return Source(
            id,
            label,
            emptyList(),
            items.filter { it.title.isNotBlank() && it.details.isNotBlank() }.distinctBy { it.id },
            more = more,
        )
    }

    suspend fun details(w: Work, retrySeason: Int? = null): Work {
        remote?.let{return it.details(w,retrySeason)}
        if (anime != null) {
            val item =
                SAnime.create().apply {
                    url = w.details
                    title = w.title
                    memo = w.memo.memoObject()
                    thumbnail_url = w.cover
                    if (w.seasonal) fetch_type = FetchType.Seasons
                }
            val parts =
                w.parts.filter { retrySeason != null && it.season != retrySeason }.toMutableList()
            val missing =
                w.pendingSeasons
                    .orEmpty()
                    .filter { retrySeason != null && it != retrySeason }
                    .toMutableList()
            suspend fun load(s: SAnime, season: Int, full: Boolean): SAnime {
                val r = anime.getAnimeEpisodeUpdate(s, emptyList(), full, true)
                parts +=
                    r.episodes.map { ep ->
                        Part(
                            hash(w.id + "|" + season + "|" + ep.url),
                            ep.name.ifBlank { "Episodio " + ep.episode_number },
                            date = ep.date_upload.dateString(),
                            season = season,
                            pageList = ep.url,
                            memo = ep.memo.toString(),
                            number = ep.episode_number.takeIf { it.isFinite() },
                        )
                    }
                return r.anime
            }
            val m =
                if (w.seasonal) {
                    val r = anime.getAnimeSeasonUpdate(item, emptyList(), true, true)
                    r.seasons.asReversed().forEachIndexed { i, season ->
                        val n = season.season_number.toInt().takeIf { it > 0 } ?: i + 1
                        if (retrySeason != null && retrySeason != n) return@forEachIndexed
                        val count = parts.size
                        try {
                            withTimeoutOrNull(18000) { load(season, n, false) }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            /* retain last known entries below */
                        }
                        if (parts.size == count) {
                            missing += n
                            parts += w.parts.filter { it.season == n }
                        }
                    }
                    r.anime
                } else load(item, 1, true)
            return w.copy(
                parts = ordered(parts.distinctBy { it.id }),
                fetchedAt = System.currentTimeMillis(),
                pendingSeasons = missing.distinct().sorted(),
                author = m.author ?: w.author,
                type = videoKind(m).takeUnless { it == "anime" } ?: w.type,
                banner = art(m.background_url).ifEmpty { w.banner },
                cover = art(m.thumbnail_url).ifEmpty { w.cover },
                summary = m.description ?: w.summary,
                tags = (m.getGenres() ?: w.tags)+statusTag(m.status),
            )
        }
        val item =
            SManga.create().apply {
                url = w.details
                title = w.title
                memo = w.memo.memoObject()
                thumbnail_url = w.cover
            }
        val r = checkNotNull(book).getMangaUpdate(item, emptyList(), true, true)
        val m = r.manga()
        val chapters = r.chapters()
        val seen = mutableSetOf<Pair<String, String>>()
        val usedUrls = mutableSetOf<String>()
        val oldByEdition = w.parts.associateBy { it.pageList to it.edition.orEmpty() }
        val oldById = w.parts.associateBy { it.id }
        val parts =
            chapters.mapNotNull { ch ->
                val team = ch.scanlators.joinToString(", ").ifBlank { ch.scanlator.orEmpty() }
                val edition =
                    listOf(ch.language.orEmpty(), team)
                        .filter { it.isNotBlank() }
                        .joinToString(" · ")
                if (!seen.add(ch.url to edition)) return@mapNotNull null
                val legacy = hash(w.id + "|" + ch.url)
                val old = oldByEdition[ch.url to edition]
                val primary = oldById[legacy]?.edition
                val first = if (primary == null) usedUrls.add(ch.url) else primary == edition
                val id = old?.id ?: if (first) legacy else hash(legacy + "|" + edition)
                Part(
                    id,
                    ch.name.ifBlank { "Capítulo " + ch.chapter_number },
                    date = ch.date_upload.dateString(),
                    pageList = ch.url,
webPage = validPage(ch.url,(book as? HttpSource)?.baseUrl).ifBlank { null },
                    memo = ch.memo.toString(),
                    number = ch.chapter_number.takeIf { it.isFinite() },
                    edition = edition.ifBlank { null },
                )
            }
        return w.copy(
            type = bookType(m).takeUnless { it == "comic" } ?: w.type,
            parts = ordered(parts),
            fetchedAt = System.currentTimeMillis(),
            author = m.author ?: w.author,
            reference =
                m.trackers[SManga.Tracker.MyAnimeList]?.toLongOrNull()?.let { "mal:$it" }
                    ?: w.reference,
            banner = art(m.banner).ifEmpty { w.banner },
            cover = art(m.thumbnail_url).ifEmpty { w.cover },
            summary = m.description ?: w.summary,
            tags = m.genres.ifEmpty { w.tags },
            aliases = m.altTitles.ifEmpty { w.aliases.orEmpty() },
        )
    }

    suspend fun pages(p: Part): Part {
        remote?.let{return it.pages(p)}
        val b = checkNotNull(book)
        val ch =
            SChapter.create().apply {
                url = p.pageList
                name = p.title
                memo = p.memo.memoObject()
                p.number?.let { chapter_number = it }
            }
        val origin = (b as? HttpSource)?.baseUrl
        val base = validPage(ch.url, origin).ifBlank { origin.orEmpty() }
        val pages =
            coroutineScope { b.getPageList(ch).chunked(3).flatMap { batch -> batch.map { page -> async(Dispatchers.IO) {
                try {
                    val link =
                        page.imageUrl?.takeIf { it.isNotBlank() }
                            ?: (b as? HttpSource)?.getImageUrl(page).orEmpty()
                    validPage(link, base)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    ""
                }
            } }.awaitAll() } }
        check(pages.any { it.isNotBlank() }) { "No hay imágenes disponibles en este capítulo" }
        return p.copy(
            pages = pages,
            pageList = "",
            headers = (b as? HttpSource)?.headers.forMedia(),
        )
    }

    suspend fun streams(
        p: Part,
        preferred: Int = 0,
        onReady: suspend (List<Stream>) -> Unit = {},
    ): List<Stream> {
        remote?.let{return it.streams(p,preferred,onReady)}
        val a = checkNotNull(anime)
        val ep =
            SEpisode.create().apply {
                url = p.pageList
                name = p.title
                memo = p.memo.memoObject()
                p.number?.let { episode_number = it }
            }
        val hosts =
            try {
                a.getHosterList(ep)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                emptyList()
            }
        fun option(label: String, video: Video): Stream =
            Stream(
                listOf(label, video.videoTitle)
                    .filter { it.isNotBlank() && it != Hoster.NO_HOSTER_LIST }
                    .distinct()
                    .joinToString(" · ")
                    .ifBlank { "Reproducir" }
            ) {
                val v = if (a is AnimeHttpSource) checkNotNull(a.resolveVideo(video)) else video
                fun tracks(rows: List<Track>) =
                    rows
                        .mapNotNull { t ->
                            t.url
                                .secureUrl()
                                .takeIf { it.isNotEmpty() }
                                ?.let {
                                    MediaTrack(it, languageCode(t.lang).ifBlank { t.lang.take(45) })
                                }
                        }
                        .distinct()
                val subs =
                    tracks(v.subtitleTracks).sortedBy {
                        audioRank(it.language, if (preferred == 1) 1 else 0)
                    }
                val sounds = tracks(v.audioTracks).sortedBy { audioRank(it.language, preferred) }
                p.copy(
                    video = checked(v.videoUrl).toString(),
                    subtitle = subs.firstOrNull()?.url.orEmpty(),
                    subLang = subs.firstOrNull()?.language,
                    subtitles = subs,
                    audios = sounds,
                    pageList = "",
                    headers = (v.headers ?: (a as? AnimeHttpSource)?.headers).forMedia(),
                )
            }
        val options = mutableListOf<Stream>()
        channelFlow {
                val slots = Semaphore(3)
                hosts.sortedBy { audioRank(it.hosterName,preferred) }.forEach { h ->
                    launch(Dispatchers.IO) {
                        slots.withPermit {
                            val videos =
                                try {
                                    h.videoList?.takeIf { it.isNotEmpty() }
                                        ?: withTimeoutOrNull(9500) { a.getVideoList(h) }.orEmpty()
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (_: LinkageError) {
                                    emptyList()
                                } catch (_: Exception) {
                                    emptyList()
                                }
                            if (videos.isNotEmpty()) send(videos.map { option(h.hosterName, it) })
                        }
                    }
                }
            }
            .collect {
                options.addAll(it)
                if (hosts.size > 1 || options.size > 1)
                    onReady(options.sortedBy { video -> audioRank(video.name, preferred) })
            }
        return options
            .ifEmpty { a.getVideoList(ep).map { option("", it) } }
            .also { check(it.isNotEmpty()) { "Sin vídeos disponibles en esta fuente" } }
    }
}

internal fun statusTag(status:Int)=when(status){
    SAnime.ONGOING->listOf("En emisión")
    SAnime.COMPLETED,SAnime.PUBLISHING_FINISHED->listOf("Finalizado")
    SAnime.ON_HIATUS->listOf("Pausado")
    else->emptyList()
}
