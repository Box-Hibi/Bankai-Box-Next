package box.bankai

import com.google.gson.*
import java.net.*
import java.security.MessageDigest
import java.time.LocalDate
import java.util.concurrent.TimeUnit
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.jsoup.Jsoup

val json = Gson()

fun hash(value: String) =
    MessageDigest.getInstance("SHA-256").digest(value.toByteArray()).toHexString()

data class MediaTrack(val url: String, val language: String)

data class Part(
    val id: String,
    val title: String,
    val video: String = "",
    val pages: List<String> = emptyList(),
    val subtitle: String = "",
    val date: String = "",
    val openingEnd: Int = 0,
    val season: Int = 1,
    val pageList: String = "",
    val memo: String? = null,
    val headers: Map<String, String>? = null,
    val number: Float? = null,
    val subLang: String? = null,
    val subtitles: List<MediaTrack>? = null,
    val audios: List<MediaTrack>? = null,
    val edition: String? = null,
    val byteSize: Long = 0,
    val missingExtras: Boolean = false,
    val webPage: String? = null,
)

data class Work(
    val id: String,
    val title: String,
    val type: String,
    val source: String,
    val cover: String,
    val banner: String,
    val summary: String,
    val tags: List<String>,
    val parts: List<Part>,
    val related: String = "",
    val details: String = "",
    val score: Double = 0.0,
    val memo: String? = null,
    val aliases: List<String>? = null,
    val seasonal: Boolean = false,
    val author: String? = null,
    val reference: String? = null,
    val pendingSeasons: List<Int>? = null,
    val fetchedAt: Long = 0,
) {
    val book
        get() = type in listOf("manga", "manhwa", "manhua", "comic")

    val kind
        get() =
            when (type) {
                "movie" -> "Película"
                "ova" -> "OVA"
                "special" -> "Especial"
                "comic" -> "Lectura"
                else -> type.replaceFirstChar { it.uppercase() }
            }
}

data class Source(
    val id: String,
    val name: String,
    val hosts: List<String>,
    val works: List<Work>,
    val rule: String = "",
    val more: Boolean = false,
)

data class Repo(
    val url: String,
    val name: String,
    val sources: List<Source>,
    val failures: List<String>? = null,
    val retryIndex: String? = null,
)

data class Preview(val url: String, val name: String, val hosts: List<String>, val raw: String)

fun isPublic(ip: InetAddress): Boolean {
    if (
        ip.isAnyLocalAddress ||
            ip.isLoopbackAddress ||
            ip.isLinkLocalAddress ||
            ip.isSiteLocalAddress ||
            ip.isMulticastAddress
    )
        return false
    val b = ip.address.map { it.toInt() and 255 }
    if (b.size == 16) return b[0] in 32..63 && !(b[0] == 32 && b[1] in listOf(1, 2))
    return b[0] in 1..223 &&
        !(b[0] == 100 && b[1] in 64..127) &&
        !(b[0] == 198 && b[1] in 18..19) &&
        !(b[0] == 192 && b[1] == 0)
}

fun checked(s: String, hosts: Collection<String>? = null): HttpUrl {
    require(s.length in 9..4096) { "Enlace inválido" }
    val u = s.toHttpUrl()
    require(
        u.isHttps &&
            u.port == 443 &&
            u.username.isEmpty() &&
            u.password.isEmpty() &&
            u.host.contains('.') &&
            !u.host.endsWith(".local") &&
            !u.host.endsWith(".localhost") &&
            (hosts == null || u.host in hosts)
    ) {
        "Dominio no autorizado. Revisa los permisos del repositorio."
    }
    if (u.host.all { it.isDigit() || it == '.' }) require(isPublic(InetAddress.getByName(u.host)))
    return u
}

internal object BankaiDns {
    val names=listOf("Cloudflare","Google","AdGuard","Quad9")
    private val endpoints=listOf("cloudflare-dns.com","dns.google","dns.adguard-dns.com","dns.quad9.net")
    private val ips=listOf("1.1.1.1","8.8.8.8","94.140.14.14","9.9.9.9")
    @Volatile var selected:Dns=Dns.SYSTEM
    fun applySettings(prefs:android.content.SharedPreferences){
        configure(prefs.getBoolean("doh",false),prefs.getInt("resolver",0))
    }
    private var current:Pair<Boolean,Int>?=null
    @Synchronized fun configure(on:Boolean,index:Int){
        val i=index.coerceIn(0,3)
        if(current==(on to i))return
        selected=if(!on)Dns.SYSTEM else
            okhttp3.dnsoverhttps.DnsOverHttps.Builder()
                .client(OkHttpClient.Builder().callTimeout(10,TimeUnit.SECONDS).build())
                .url(("https://"+endpoints[i]+"/dns-query").toHttpUrl())
                .bootstrapDnsHosts(InetAddress.getByName(ips[i])).build()
        current=on to i
    }
}

val client =
    OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .dns(
            object : Dns {
                override fun lookup(hostname: String): List<InetAddress> =
                    BankaiDns.selected.lookup(hostname).filter(::isPublic).ifEmpty {
                        throw UnknownHostException("Dirección no pública")
                    }
            }
        )
        .addInterceptor { chain ->
            checked(chain.request().url.toString())
            chain.proceed(chain.request())
        }
        .build()

fun restricted(hosts: List<String>) =
    client
        .newBuilder()
        .addInterceptor { chain ->
            checked(chain.request().url.toString(), hosts)
            chain.proceed(chain.request())
        }
        .build()

fun Response.limited(): String {
    val bytes =
        checkNotNull(body).byteStream().use { stream ->
            val result = java.io.ByteArrayOutputStream()
            val buf = ByteArray(16384)
            while (true) {
                val n = stream.read(buf)
                if (n < 0) break
                require(result.size() + n <= 5_000_000) { "El documento supera 5 MB" }
                result.write(buf, 0, n)
            }
            result.toByteArray()
        }
    return bytes.toString(Charsets.UTF_8)
}

fun fetch(url: String, hosts: List<String>? = null): String {
    val req = Request.Builder().url(checked(url, hosts)).build()
    return client.newCall(req).execute().use {
        require(it.isSuccessful) {
            "HTTP " + it.code + ". Usa el enlace HTTPS directo, sin redirecciones."
        }
        it.limited()
    }
}

private fun JsonObject.str(k: String, def: String = "") = get(k)?.asString?.trim() ?: def

private fun JsonObject.need(k: String) =
    str(k).also { require(it.isNotBlank()) { "Falta el campo $k" } }

private fun JsonObject.list(k: String, limit: Int) =
    (getAsJsonArray(k) ?: JsonArray()).also { require(it.size() <= limit) }

private fun JsonObject.link(k: String, h: List<String>) =
    str(k).let { if (it.isEmpty()) "" else checked(it, h).toString() }

private fun JsonObject.domains(base: String) =
    (listOf(checked(base).host) +
            list("hosts", 24).map {
                val host = it.asString.lowercase()
                require(checked("https://$host/").host == host)
                host
            })
        .distinct()

object Engine {
    fun preview(url: String, raw: String): Preview {
        checked(url)
        val root = JsonParser.parseString(raw).asJsonObject
        require(root.str("schema") == "1") { "Se requiere un índice Bankai con schema 1" }
        val sources = root.list("sources", 32)
        require(sources.size() > 0)
        val hosts = sources.flatMap { it.asJsonObject.domains(url) }.distinct()
        return Preview(url, root.need("name").take(90), hosts, raw)
    }

    fun load(
        p: Preview,
        previous: Repo? = null,
        retryOnly: Boolean = false,
        read: (String, List<String>) -> String = ::fetch,
    ): Repo {
        val rawSources = JsonParser.parseString(p.raw).asJsonObject.getAsJsonArray("sources")
        check(rawSources.map { it.asJsonObject.need("id") }.distinct().size == rawSources.size()) {
            "Fuentes duplicadas"
        }
        val failures = mutableListOf<String>()
        val items =
            rawSources.mapNotNull { raw ->
                val s = raw.asJsonObject
                val id = hash(p.url + "#" + s.need("id"))
                val h = s.domains(p.url)
                val name = s.need("name").take(80)
                val old =
                    previous?.sources?.firstOrNull { it.id == id && it.hosts.toSet() == h.toSet() }
                if (retryOnly && old != null && name !in previous.failures.orEmpty())
                    return@mapNotNull old
                try {
                    val rule = s.getAsJsonObject("html")
                    require(listOf("html", "catalog", "items").count { s.has(it) } == 1)
                    val works =
                        if (rule != null) {
                            val url = checked(rule.need("url"), h).toString()
                            val doc = Jsoup.parse(read(url, h), url)
                            doc.select(selector(rule, "card")).take(800).map { card ->
                                val link =
                                    checked(
                                            card.selectFirst("a[href]")?.absUrl("href")
                                                ?: card.absUrl("href"),
                                            h,
                                        )
                                        .toString()
                                val cover = card.selectFirst("img[src]")?.absUrl("src").orEmpty()
                                if (cover.isNotEmpty()) checked(cover, h)
                                val title =
                                    card
                                        .selectFirst(selector(rule, "title"))
                                        ?.text()
                                        .orEmpty()
                                        .ifBlank { card.text() }
                                Work(
                                    hash(id + link),
                                    title.take(180),
                                    type(rule),
                                    id,
                                    cover,
                                    "",
                                    "",
                                    emptyList(),
                                    emptyList(),
                                    details = link,
                                )
                            }
                        } else {
                            val external = s.link("catalog", h)
                            val data =
                                if (external.isBlank()) s
                                else JsonParser.parseString(read(external, h)).asJsonObject
                            data.list("items", 2500).map { parseWork(it.asJsonObject, id, h) }
                        }
                    require(works.distinctBy { it.id }.size == works.size) { "Obras duplicadas" }
                    Source(id, name, h, works, rule?.toString().orEmpty())
                } catch (e: java.util.concurrent.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (rawSources.size() == 1 && old == null) throw e
                    failures += name
                    old
                }
            }
        require(items.isNotEmpty()) { "Ningún catálogo respondió. Vuelve a intentarlo." }
        return Repo(p.url, p.name, items, failures, p.raw.takeIf { failures.isNotEmpty() })
    }

    private fun type(o: JsonObject) =
        o.need("type").also {
            require(it in listOf("anime", "movie", "ova", "special", "manga", "manhwa", "manhua"))
        }

    private fun selector(r: JsonObject, k: String) =
        r.need(k).also {
            require(it.length <= 100 && Regex("""[a-zA-Z0-9_.# >-]+""").matches(it)) {
                "Selector CSS no permitido"
            }
        }

    private fun parseWork(o: JsonObject, sid: String, h: List<String>): Work {
        val id = hash(sid + "#" + o.need("id"))
        val t = type(o)
        val book = t in listOf("manga", "manhwa", "manhua")
        val parts =
            o.list("parts", 3000).mapIndexed { index, item ->
                val e = item.asJsonObject
                val pages = e.list("pages", 1500).map { checked(it.asString, h).toString() }
                val video = e.link("video", h)
                val date = e.str("date")
                if (date.isNotBlank()) LocalDate.parse(date)
                require(
                    if (book) video.isEmpty() && pages.isNotEmpty()
                    else video.isNotEmpty() && pages.isEmpty()
                )
                Part(
                    hash(id + "#" + e.need("id")),
                    e.str("title", (if (book) "Capítulo " else "Episodio ") + (index + 1))
                        .take(160),
                    video,
                    pages,
                    e.link("subtitle", h),
                    date,
                    e.str("openingEnd", "0").toInt().coerceIn(0, 3600),
                    e.str("season", "1").toInt().coerceIn(1, 1000),
                    number = e.str("number").toFloatOrNull()?.takeIf { it.isFinite() },
                )
            }
        require(parts.isNotEmpty() && parts.distinctBy { it.id }.size == parts.size) {
            "Revisa los episodios o capítulos"
        }
        return Work(
            id,
            o.need("title").take(180),
            t,
            sid,
            o.link("cover", h),
            o.link("banner", h),
            o.str("summary").take(3000),
            o.list("tags", 24).map { it.asString.take(40) },
            ordered(parts),
            o.str("related").take(100),
            score = o.str("score", "0").toDouble().coerceIn(0.0, 10.0),
        )
    }

    // Preserve numbering when markup contains an empty image or an invalid host.
    // Invalid links never reach the image loader.
    private fun imagePath(element: org.jsoup.nodes.Element, hosts: List<String>): String {
        val raw = element.attr("src").ifBlank { element.attr("data-src") }.trim()
        if (raw.isBlank()) return ""
        return try {
            val resolved = element.absUrl(if (element.attr("src").isBlank()) "data-src" else "src")
            checked(resolved, hosts).toString()
        } catch (_: IllegalArgumentException) {
            ""
        }
    }

    fun chapter(p: Part, s: Source, read: (String, List<String>) -> String = ::fetch): Part {
        if (p.pageList.isEmpty()) return p
        val r = JsonParser.parseString(s.rule).asJsonObject
        val doc = Jsoup.parse(read(p.pageList, s.hosts), p.pageList)
        val pages = doc.select(selector(r, "pages")).take(1500).map { imagePath(it, s.hosts) }
        require(pages.any { it.isNotBlank() }) { "No hay páginas válidas en este capítulo" }
        return p.copy(pages = pages, pageList = "")
    }

    fun resolve(w: Work, s: Source, read: (String, List<String>) -> String = ::fetch): Work {
        val r = JsonParser.parseString(s.rule).asJsonObject
        val doc = Jsoup.parse(read(w.details, s.hosts), w.details)
        val parts =
            if (w.book && r.has("chapters")) {
                doc.select(selector(r, "chapters")).take(3000).mapIndexed { i, el ->
                    val link = checked(el.absUrl("href"), s.hosts).toString()
                    Part(
                        hash(w.id + link),
                        el.text().ifBlank { "Capítulo " + (i + 1) },
                        pageList = link,
                    )
                }
            } else if (w.book) {
                val pages =
                    doc.select(selector(r, "pages")).take(1500).map { imagePath(it, s.hosts) }
                require(pages.any { it.isNotBlank() }) { "Sin páginas disponibles" }
                listOf(Part(hash(w.id + "1"), "Leer", pages = pages))
            } else
                doc.select(selector(r, "episodes")).take(3000).mapIndexed { i, el ->
                    val url =
                        checked(el.absUrl(if (el.hasAttr("src")) "src" else "href"), s.hosts)
                            .toString()
                    Part(hash(w.id + url), el.text().ifBlank { "Episodio " + (i + 1) }, url)
                }
        require(parts.isNotEmpty()) { "No se encontraron episodios" }
        return w.copy(
            parts = parts,
            summary =
                doc.selectFirst("meta[name=description]")?.attr("content").orEmpty().take(3000),
        )
    }
}
