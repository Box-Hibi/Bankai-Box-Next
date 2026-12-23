package box.bankai

import com.google.gson.JsonElement
import com.google.gson.JsonParser
import okhttp3.Request
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import java.util.concurrent.TimeUnit

internal data class WebChapter(val title:String,val pages:List<String>)
internal object UniversalReader {
    private val reader="[id*=reader], [class*=reader], .reading-content, .chapter-content, .page-break, .chapter-images, [data-page], [class*=webtoon], .manga-page"
    private val noise=Regex("""(?i)(^|[ /_.-])(avatar|logo|icons?|ads?|banner|sponsor|placeholder|pixel|tracking|spinner|loader|emoji|thumb|thumbnail)([ /_.-]|$)""")
    private val image=Regex("""(?i)\.(png|webp|avif|jpe?g|gif)(?:[?#]|$)""")
    private val background=Regex("""(?i)url\(\s*['"]?([^'")]+)""")
    private val attr=listOf("data-original","data-src","data-lazy-src","data-url","data-image","data-actualsrc","data-echo","data-cfsrc","data-full","data-lazy","data-original-src","data-lazyload","data-page-url","data-image-url","src")
    private val candidates="img, picture, [data-srcset], [style*=background], a[href], "+attr.dropLast(1).joinToString(", "){"[$it]"}
    private val network=client.newBuilder().callTimeout(10,TimeUnit.SECONDS).build()

    fun load(link:String,selector:String="",avif:Boolean=true):WebChapter {
        var url=checked(link.trim())
        repeat(4){
            network.newCall(Request.Builder().url(url).header("Accept","text/html, application/json, image/*").build()).execute().use{response->
                if(response.isRedirect){
                    url=checked(requireNotNull(url.resolve(response.header("Location").orEmpty())).toString())
                }else{
                    require(response.isSuccessful){"HTTP "+response.code}
                    val type=response.header("Content-Type").orEmpty()
                    if(type.startsWith("image/"))return WebChapter(url.host,listOf(url.toString()))
                    return parse(url.toString(),response.limited(),selector,avif)
                }
            }
        }
        error("Demasiadas redirecciones")
    }

    fun parse(link:String,raw:String,selector:String="",avif:Boolean=true):WebChapter {
        val origin=checked(link)
        val doc=Jsoup.parse(raw,link)
        val base=doc.selectFirst("base[href]")?.attr("href")?.let{origin.resolve(it)}?.takeIf{it.host==origin.host}?:origin
        fun normalize(value:String):String?{
            val v=value.trim()
            if(v.isEmpty() || v.length>4096 || v.startsWith("#"))return null
            val url=base.resolve(v)?:return null
            if(noise.containsMatchIn(url.encodedPath) || url.encodedPath.endsWith(".svg",true))return null
            return runCatching{checked(url.newBuilder().fragment(null).build().toString()).toString()}.getOrNull()
        }
        fun best(set:String):String?=set.split(',').asSequence().mapNotNull{
            val parts=it.trim().split(Regex("\\s+"))
            if(!avif && parts.first().substringBefore("?").endsWith(".avif",true))return@mapNotNull null
            val url=normalize(parts.first())?:return@mapNotNull null
            val weight=parts.getOrNull(1)?.dropLast(1)?.toFloatOrNull()?:1f
            url to weight
        }.maxByOrNull{it.second}?.first
        fun extract(el:Element):String? {
            if(el.tagName()=="a")return el.attr("href").takeIf{image.containsMatchIn(it) && el.selectFirst("img,picture")==null}?.let(::normalize)
            if(el.tagName()=="picture"){
                for(src in el.select("source")){
                    if(!avif && (src.attr("type").contains("avif") || src.attr("srcset").contains(".avif")))continue
                    best(src.attr("data-srcset"))?.let{return it}
                    best(src.attr("srcset"))?.let{return it}
                }
                return el.selectFirst("img")?.let{extract(it)}
            }
            for(k in listOf("data-srcset","srcset"))best(el.attr(k))?.let{return it}
            for(k in attr)normalize(el.attr(k))?.let{return it}
            return background.find(el.attr("style"))?.groupValues?.get(1)?.let(::normalize)
        }
        val custom=selector.trim()
        require(custom.length<=120 && custom.none{it in "(){};\\@"}){"Usa un selector CSS simple"}
        doc.select("nav, footer, header, aside, .ad, .ads, .advertisement, .comments, .avatar, .recommendations, [hidden]").remove()
        val roots=if(custom.isNotEmpty())doc.select(custom) else doc.select(reader)
        val scoped=roots.isNotEmpty()
        val nodes=if(scoped)roots.select(candidates) else doc.select(candidates)
        val html=linkedSetOf<String>()
        if(custom.isEmpty() || scoped)for(node in nodes){
            if(node.parent()?.let{it.tagName()=="picture" && it in nodes}==true)continue
            if(noise.containsMatchIn(node.className()+" "+node.id()))continue
            if(listOf("width","height").any{(node.attr(it).toIntOrNull()?:999) in 1..48})continue
            extract(node)?.let{html.add(it)}
            if(html.size>=500)break
        }
        val embedded=linkedSetOf<String>()
        fun walk(x:JsonElement,depth:Int,inside:Boolean){
            if(depth>12 || embedded.size>=500)return
            when{
                x.isJsonArray->x.asJsonArray.take(500).forEach{walk(it,depth+1,inside)}
                x.isJsonObject->x.asJsonObject.entrySet().take(150).forEach{(key,value)->
                    val k=key.lowercase()
                    if(value.isJsonObject || value.isJsonArray || inside && k in listOf("image","url","src","imageurl","contenturl"))
                        walk(value,depth+1,k in listOf("pages","images","pagelist","chapterimages") || inside)
                }
                inside && x.isJsonPrimitive && x.asJsonPrimitive.isString->{
                    val value=x.asString
                    if(image.containsMatchIn(value) || value.startsWith("https://") || value.startsWith("/"))normalize(value)?.let{embedded.add(it)}
                }
            }
        }
        if(custom.isEmpty()){
            val json=if(raw.trimStart().startsWith("{") || raw.trimStart().startsWith("["))listOf(raw)
                else doc.select("script[type=application/json],script[type=application/ld+json]").take(12).map{it.data()}
            json.filter{it.length<1500000}.forEach{body->
                runCatching{val root=JsonParser.parseString(body);walk(root,0,root.isJsonArray && body===raw)}
            }
        }
        val pages=if(custom.isEmpty() && embedded.size>html.size && (!scoped || html.isEmpty()))embedded else html
        return WebChapter(doc.title().ifBlank{origin.host}.take(140),pages.toList())
    }
}
