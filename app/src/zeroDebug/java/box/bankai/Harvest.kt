package box.bankai
import android.app.Activity
import android.os.Bundle
import java.io.File
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
class Harvest:Activity(){
 override fun onCreate(state:Bundle?){
  super.onCreate(state)
  CoroutineScope(SupervisorJob()+Dispatchers.IO).launch{
   val folder=File(filesDir,"index").apply{mkdirs()}
   val sources=assets.open("directory.json").bufferedReader().use{json.fromJson(it,Array<Extension>::class.java)}
   val lock=Semaphore(3)
   sources.filter{!it.mixed}.sortedBy{if(it.name in listOf("Jkanime","MANGA Plus by SHUEISHA","Webtoons.com","MonosChinos","AnimeAV1","InManga"))0 else 1}.map{ext->launch{
    lock.withPermit{
     val output=File(folder,hash(ext.pkg)+".json")
     val rows=linkedMapOf<String,Work>()
     fun save(){output.writeText(json.toJson(rows.values))}
     try{withTimeout(55000){
      val p=CatalogPort.connect(application,ext).first{it.lang.startsWith("es")}
      val popular=p.list("",1).works.filter(::safe).take(60)
      for(w in popular)rows[w.id]=w
      save()
      if(p.hasLatest)runCatching{p.list("",1,true).works.filter(::safe).take(35).forEach{rows[it.id]=it}}
      if(ext.anime && ext.name in listOf("Jkanime","MonosChinos","Katanime","AnimeLatinoHD")){
       for(q in listOf("Naruto","One Piece","Solo Leveling")){
        runCatching{p.list(q,1).works.firstOrNull{baseName(it.title)==canonical(q)&&safe(it)}?.let{rows[it.id]=it}}
       }
      }
      save()
      val ranked=rows.values.sortedBy{if(baseName(it.title) in setOf("naruto","one piece","solo leveling"))0 else 1}
      val day=(System.currentTimeMillis()/43200000L).toInt()
      val start=(day*6)%ranked.size.coerceAtLeast(1)
      val rotated=ranked.drop(start)+ranked.take(start)
      for(w in (ranked.take(4)+rotated.take(6)).distinctBy{it.id}){
       ensureActive()
       val full=runCatching{p.details(w)}.getOrNull()?:continue
       if(safe(full)&&full.parts.isNotEmpty())rows[w.id]=full else rows.remove(w.id)
       save()
      }
     }}catch(_:Exception){}finally{save()}
    }
   }}.joinAll()
   File(folder,"done").writeText("OK")
  }
 }
}