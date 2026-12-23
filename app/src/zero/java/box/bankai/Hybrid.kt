package box.bankai

import com.google.gson.JsonObject
import java.net.URLEncoder
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.*

internal object Hybrid {
    private val permits=Semaphore(2)
    private val cache=android.util.LruCache<String,JsonObject>(120)
    suspend fun info(id:String):JsonObject? {
        if(!id.matches(Regex("mal:[0-9]+")))return null
        cache.get(id)?.let{return it}
        return permits.withPermit{
            cache.get(id)?.let{return@withPermit it}
            withContext(Dispatchers.IO){
                try{
                    val row=json.fromJson(fetch("https://api.jikan.moe/v4/anime/"+id.substringAfter(':')),JsonObject::class.java).getAsJsonObject("data")
                    cache.put(id,row)
                    delay(450)
                    row
                }catch(c:CancellationException){throw c}catch(_:Exception){null}
            }
        }
    }
    fun cover(row:JsonObject?)=runCatching{row?.getAsJsonObject("images")?.getAsJsonObject("jpg")?.get("large_image_url")?.asString}.getOrNull()
    fun root(manifest:String):String {
        val url=checked(manifest)
        require(url.encodedPath.endsWith("/manifest.json") && url.query==null)
        return url.toString().substringBeforeLast("/manifest.json")
    }
    private fun read(url:String)=json.fromJson(fetch(url),JsonObject::class.java)
    fun catalog(s:Show,manifest:String):Work? {
        if(s.year<=0 || manifest.isBlank())return null
        val api="https://v3-cinemeta.strem.io"
        val movie=s.format.lowercase() in listOf("movie","película")
        val type=if(movie)"movie" else "series"
        val q=URLEncoder.encode(s.title,"UTF-8").replace("+","%20")
        val rows=read("$api/catalog/$type/top/search=$q.json").getAsJsonArray("metas")
        val aliases=s.aliases.split('|')+canonical(s.title)
        val row=rows.map{it.asJsonObject}.singleOrNull{canonical(it.get("name")?.asString.orEmpty()) in aliases && it.get("releaseInfo")?.asString?.take(4)==s.year.toString()}?:return null
        val id=row.get("imdb_id")?.asString?:row.get("id").asString
        require(id.matches(Regex("tt[0-9]+")))
        val meta=read("$api/meta/$type/$id.json").getAsJsonObject("meta")
        val parts=if(movie)listOf(Part(hash(id),s.title,pageList=id,number=1f)) else meta.getAsJsonArray("videos").mapNotNull{
            val v=it.asJsonObject
            val n=v.get("episode")?.asInt?:return@mapNotNull null
            if(v.get("season")?.asInt!=1 || n<1 || (s.count>0 && n>s.count))return@mapNotNull null
            Part(hash("$id:1:$n"),"Episodio $n",pageList="$id:1:$n",number=n.toFloat())
        }.sortedBy{it.number}
        return Work(hash(manifest+id),s.title,type,"addon:"+hash(manifest),s.art,"",meta.get("description")?.takeUnless{it.isJsonNull}?.asString.orEmpty(),emptyList(),parts)
    }
    fun streams(w:Work,p:Part,manifest:String):List<Stream>{
        require(w.source=="addon:"+hash(manifest) && p.pageList.matches(Regex("tt[0-9]+(:1:[0-9]+)?")))
        return read(root(manifest)+"/stream/"+w.type+"/"+p.pageList+".json").getAsJsonArray("streams").take(24).mapNotNull{
            val row=it.asJsonObject
            val url=runCatching{checked(row.get("url").asString).toString()}.getOrNull()?:return@mapNotNull null
            Stream(row.get("name")?.asString.orEmpty()+" "+hash(url).take(8)){p.copy(video=url)}
        }
    }

    fun manga(work:Work,ch:Part):Part?{
        val n=ch.number?.takeIf{it.isFinite() && it>0}?.toString()?.removeSuffix(".0")
            ?:Regex("""(?i)^(?:chapter|capítulo|capitulo|#)\s*0*([1-9][0-9]*(?:\.[0-9]+)?)(?:\s|$)""").find(ch.title.trim())?.groupValues?.get(1)?:return null
        val api="https://api.mangadex.org"
        val title=URLEncoder.encode(work.title,"UTF-8")
        val list=read("$api/manga?title=$title&limit=20&contentRating[]=safe&contentRating[]=suggestive")
        if(list.get("total").asInt>20)return null
        val series=list.getAsJsonArray("data").map{it.asJsonObject}.singleOrNull{row->
            val a=row.getAsJsonObject("attributes")
            a.getAsJsonObject("title").entrySet().any{canonical(it.value.asString)==canonical(work.title)}
        }?:return null
        val id=series.get("id").asString
        require(id.matches(Regex("[0-9a-f-]{36}")))
        val feed=read("$api/manga/$id/feed?translatedLanguage[]=es-la&translatedLanguage[]=es&chapter=$n&includeExternalUrl=0&limit=10")
        val hit=feed.getAsJsonArray("data").map{it.asJsonObject}.firstOrNull{
            val a=it.getAsJsonObject("attributes")
            a.get("chapter").asString.toDoubleOrNull()==n.toDoubleOrNull() && a.get("pages").asInt>0 && a.get("translatedLanguage").asString in setOf("es","es-la")
        }?:return null
        val cid=hit.get("id").asString
        require(cid.matches(Regex("[0-9a-f-]{36}")))
        val response=read("$api/at-home/server/$cid?forcePort443=true")
        val root=checked(response.get("baseUrl").asString).toString().trimEnd('/')
        val chapter=response.getAsJsonObject("chapter")
        val folder=chapter.get("hash").asString
        val pages=chapter.getAsJsonArray("data").take(500).map{checked("$root/data/$folder/"+it.asString).toString()}
        if(pages.isEmpty())return null
        return ch.copy(pages=pages,headers=null,edition="bankai-dex")
    }
}
