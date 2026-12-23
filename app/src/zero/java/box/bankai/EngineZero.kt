package box.bankai

import android.app.Application
import androidx.lifecycle.*
import androidx.compose.runtime.*
import androidx.work.*
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.sync.*
import kotlinx.coroutines.flow.*
import java.io.File
import java.util.concurrent.ConcurrentHashMap

data class Episode(val work:Work,val part:Part)
data class SourceVideo(val show:Show,val episode:Episode,val data:Part,val identity:String,val language:Int)
data class Progress(val show:Show,val key:String,val title:String,val position:Long,val duration:Long,val done:Boolean,val stamp:Long)

class EngineZero(val app:Application):AndroidViewModel(app){
    val prefs=app.getSharedPreferences("sora",0)
    var page by mutableIntStateOf(0)
    var filter by mutableStateOf("")
    var ready by mutableStateOf(false)
    var issue by mutableStateOf("")
    var size by mutableLongStateOf(0)
    var genres by mutableStateOf(listOf<String>())
    var rails by mutableStateOf<Map<String,List<Show>>>(emptyMap())
    var fresh by mutableStateOf(listOf<Show>())
    var live by mutableStateOf(listOf<Show>())
    var dubs by mutableStateOf(listOf<Show>())
    var focus by mutableStateOf<Show?>(null)
    var choices by mutableStateOf(listOf<Work>())
    var looking by mutableStateOf(false)
    var opening by mutableStateOf(false)
    var playError by mutableStateOf("")
    var video by mutableStateOf<SourceVideo?>(null)
    var defaultLanguage by mutableIntStateOf(prefs.getInt("audio",1))
    var language by mutableIntStateOf(defaultLanguage)
    var quality by mutableIntStateOf(prefs.getInt("quality",0))
    var auto by mutableStateOf(prefs.getBoolean("auto",true))
    var preload by mutableStateOf(prefs.getBoolean("preload",true))
    var wifi by mutableStateOf(prefs.getBoolean("wifi",true))
    var saved by mutableStateOf(listOf<Work>())
    var downloads by mutableIntStateOf(0)
    var fav by mutableStateOf(readSaved("fav",Show::class.java))
    var progress by mutableStateOf(readSaved("history",Progress::class.java).sortedByDescending{it.stamp})
    private fun <T> readSaved(name:String,clazz:Class<T>)=app.getSharedPreferences(name,0).all.values.mapNotNull{runCatching{json.fromJson(it as String,clazz)}.getOrNull()}
    private val clients=ConcurrentHashMap<String,Provider>()
    private val index=ConcurrentHashMap<String,List<Work>>()
    private val connecting=ConcurrentHashMap<String,Mutex>()
    private val slots=Semaphore(3)
    private var entries=emptyList<Extension>()
    private var atlas:Atlas?=null
    private var route:Job?=null
    private var starting:Job?=null
    private val warmed=ConcurrentHashMap<String,Pair<Long,SourceVideo>>()
    private val history=app.getSharedPreferences("history",0)
    private val rejected=mutableSetOf<String>()
    private var failures=0
    private var generation=0
    val episodes get()=choices.flatMap{w->w.parts.map{Episode(w,it)}}.distinctBy{episodeKey(it.part)}
        .sortedWith(compareBy<Episode>{it.part.season}.thenBy{it.part.ordinal()?:Float.MAX_VALUE})
    fun config(){prefs.edit().putInt("audio",defaultLanguage).putInt("quality",quality).putBoolean("auto",auto).putBoolean("preload",preload).putBoolean("wifi",wifi).apply()}
    private val shelves=app.getSharedPreferences("shelves",0)
    var grouped by mutableStateOf(readSaved("shelves",Shelf::class.java))
    data class Shelf(val show:Show,val state:String)
    fun assign(s:Show,state:String){
        val other=grouped.filterNot{it.show.id==s.id}
        if(grouped.any{it.show.id==s.id && it.state==state}){
            grouped=other;shelves.edit().remove(s.id).apply()
        }else{
            val entry=Shelf(s,state)
            grouped=listOf(entry)+other;shelves.edit().putString(s.id,json.toJson(entry)).apply()
        }
    }
    var hidden by mutableStateOf(setOf<String>())
    private fun omit(s:Show){hidden=hidden+s.id}
    fun favorite(s:Show){
        val f=app.getSharedPreferences("fav",0).edit()
        if(fav.any{it.id==s.id}){fav=fav.filterNot{it.id==s.id};f.remove(s.id)}
        else{fav=listOf(s)+fav;f.putString(s.id,json.toJson(s))}
        f.apply()
    }
    fun rememberTime(item:SourceVideo,pos:Long,len:Long,ended:Boolean=false){
        if(len<=0 || pos<0)return
        val s=item.show
        if(pos>1000 && grouped.none{it.show.id==s.id && it.state!="Ver después"})assign(s,"Viendo")
        val key=episodeKey(item.episode.part)
        val record=Progress(s,key,episodeName(item.episode.part),pos,len,ended || pos>=len-1500,System.currentTimeMillis())
        history.edit().putString(s.id,json.toJson(record)).apply()
        progress=listOf(record)+progress.filterNot{it.show.id==s.id}
    }
    data class Reading(val id:String,val title:String,val cover:String,val chapter:String,val label:String,val position:Int,val total:Int,val stamp:Long)
    private val readingStore=app.getSharedPreferences("readings",0)
    var readings by mutableStateOf(readSaved("readings",Reading::class.java).sortedByDescending{it.stamp})
    var resumeBook by mutableStateOf<Reading?>(null)
    private fun saveReading(r:Reading){
        readingStore.edit().putString(r.id,json.toJson(r)).apply()
        val edit=prefs.edit().putString("read:"+r.id,r.chapter).putLong("seen:"+r.id,r.stamp)
        if(r.total>0)edit.putInt("page:"+r.id+":"+r.chapter,r.position)
        edit.apply()
    }
    fun noteReading(w:Work,p:Part,pos:Int=0,total:Int=0){
        val r=Reading(w.id,w.title,w.cover,p.id,p.title,pos,total,System.currentTimeMillis())
        saveReading(r)
        readings=listOf(r)+readings.filterNot{it.id==w.id}
    }
    fun removeReading(r:Reading){
        readingStore.edit().remove(r.id).apply()
        val edit=prefs.edit().remove("read:"+r.id).remove("seen:"+r.id)
        prefs.all.keys.filter{it.startsWith("page:"+r.id+":")}.forEach{edit.remove(it)}
        edit.apply()
        readings=readings.filterNot{it.id==r.id}
    }
    data class Backup(val version:Int,val favorites:List<Show>,val records:List<Progress>,val readings:List<Reading>?=null)
    fun transfer(uri:android.net.Uri,restore:Boolean){
        if(uri.scheme!="content")return
        viewModelScope.launch{
            val store=app.contentResolver
            val snapshot=Backup(2,fav,progress,readings)
            if(!restore){
                val ok=attempt(60000){
                    val bytes=json.toJson(snapshot).toByteArray()
                    require(bytes.size<=8000000)
                    checkNotNull(store.openOutputStream(uri,"wt")).use{it.write(bytes)}
                    true
                }
                issue=if(ok==true)"Copia guardada" else "No se pudo guardar la copia"
                return@launch
            }
            val copy=attempt(60000){
                val bytes=java.io.ByteArrayOutputStream()
                checkNotNull(store.openInputStream(uri)).use{input->
                    val buf=ByteArray(8192)
                    while(true){
                        val n=input.read(buf)
                        if(n<0)break
                        require(bytes.size()+n<=8000000)
                        bytes.write(buf,0,n)
                    }
                }
                val b=json.fromJson(bytes.toString("UTF-8"),Backup::class.java)
                require(b.version in 1..2 && b.records.size+b.favorites.size+b.readings.orEmpty().size<=10000)
                val key=Regex("[0-9a-f]{64}")
                require(b.readings.orEmpty().all{
                    it.id.matches(key) && it.chapter.matches(key) && it.title.length in 1..1000 &&
                    it.label.length<=1500 && it.cover.length<=4096 && (it.cover.isBlank()||it.cover.startsWith("https://")) &&
                    it.total in 0..100000 && it.position in 0 until maxOf(it.total,1) && it.stamp>0
                })
                for(s in b.favorites+b.records.map{it.show}){
                    require(s.id.length in 1..512 && s.title.length in 1..500 && s.aliases.length<=50000 && s.format.length<=90 && s.status.length<=120 && s.tags.length<=8000)
                    require(s.art.isBlank() || s.art.startsWith("https://"))
                }
                require(b.records.all{it.title.length<=1000 && it.key.length<=1000 && it.position in 0..it.duration && it.stamp>0})
                b
            }
            if(copy==null){issue="No se pudo leer la copia de Bankai Box";return@launch}
            val merged=(readings+copy.readings.orEmpty()).sortedByDescending{it.stamp}.distinctBy{it.id}
            merged.filterNot{it in readings}.forEach(::saveReading)
            readings=merged
            fav=(fav+copy.favorites).distinctBy{it.id}
            progress=(progress+copy.records).sortedByDescending{it.stamp}.distinctBy{it.show.id}
            val f=app.getSharedPreferences("fav",0).edit()
            val h=history.edit()
            val items=fav
            val records=progress
            withContext(Dispatchers.IO){
                items.forEach{f.putString(it.id,json.toJson(it))}
                records.forEach{h.putString(it.show.id,json.toJson(it))}
                f.apply();h.apply()
            }
            issue="Biblioteca restaurada"
        }
    }
    fun clearHistory(){
        history.edit().clear().apply();progress=emptyList()
        readingStore.edit().clear().apply();readings=emptyList()
        val edit=prefs.edit()
        prefs.all.keys.filter{it.startsWith("seen:")||it.startsWith("read:")||it.startsWith("page:")}.forEach{edit.remove(it)}
        edit.apply()
    }
    suspend fun find(q:String,g:String,k:String,status:String,year:String,limit:Int):List<Show>{
        val extra=videoIndex
        return withContext(Dispatchers.IO){
            val rows=atlas?.find(q,g,k,status,year,limit).orEmpty()
            if(q.isBlank() || listOf(g,k,status,year).any{it.isNotBlank()})return@withContext rows
            val pattern=canonical(q)
            val more=extra.filter{canonical(it.title).contains(pattern)}.take(40).map{w->
                (atlas?.match(w)?:w.asShow()).also{link(it,w)}
            }
            (rows+more).distinctBy{it.id}.sortedByDescending{canonical(it.title)==pattern}.take(limit)
        }
    }
    private suspend fun <T> attempt(ms:Long=12000,block:suspend()->T):T?=try{
        withTimeoutOrNull(ms){withContext(Dispatchers.IO){block()}}
    }catch(e:CancellationException){throw e}catch(_:Exception){null}
    var season by mutableStateOf(listOf<Show>())
    var libraries by mutableStateOf(listOf<Extension>())
    var comics by mutableStateOf(emptyList<Work>())
    private var videoIndex=emptyList<Work>()
    private val api="https://bankai-catalog.boxhibi-bankai.workers.dev/v3/"
    private fun normalize(w:Work)=w.copy(related=w.related.orEmpty(),details=w.details.orEmpty(),tags=w.tags.orEmpty(),parts=w.parts.orEmpty(),summary=w.summary.orEmpty(),banner=w.banner.orEmpty(),cover=w.cover.orEmpty())
    private suspend fun cloud(path:String)=attempt(12500){
        json.fromJson(fetch(api+path),Array<Work>::class.java).map(::normalize).filter{it.id.matches(Regex("[a-f0-9]{64}")) && it.source.startsWith("ext:") && safe(it)}
    }.orEmpty()
    var confirmed by mutableStateOf(listOf<Show>())
    var immersive by mutableStateOf(false)
    var genreToken by mutableStateOf(0)
    fun browseGenre(g:String){if(focus!=null)back();filter=g;genreToken++;page=1}
    private val profiles=android.util.LruCache<String,Pair<Long,Work>>(12)
    suspend fun cloudDetail(w:Work):Work?{
        profiles.get(w.id)?.let{if(System.currentTimeMillis()-it.first<900000)return it.second}
        return cloud("work/"+w.id).firstOrNull{it.id==w.id && it.source==w.source && it.parts.isNotEmpty()}?.also{profiles.put(w.id,System.currentTimeMillis() to it)}
    }
    private suspend fun pull(kind:String){
        val f=File(app.filesDir,"bankai-"+kind+".json")
        suspend fun use(input:List<Work>){
            val rows=if(kind=="book")input else input.filterNot{it.source.contains("donghua",true)||it.tags.any{t->t.contains("donghua",true)}}
            if(rows.isEmpty())return
            if(kind=="book"){comics=rows.filter{w->libraries.any{w.source.startsWith("ext:"+it.pkg+":")}};return}
            videoIndex=rows
            val mix=rows.sortedByDescending{it.reference=="indexed"}.groupBy{it.source}.values.take(14)
            val top=(0..5).flatMap{i->mix.mapNotNull{it.getOrNull(i)}}
            val indexed=cards(rows.filter{it.reference=="indexed"}).distinctBy{it.id}
            confirmed=indexed
            live=(indexed+cards(top)).distinctBy{it.id}.sortedByDescending{it.year>=2021}
            if(canWarm())viewModelScope.launch{
                for(w in rows.filter{it.reference=="indexed"}.take(3))cloudDetail(w)
            }
            fresh=cards(top.take(30)).distinctBy{it.id}
            dubs=cards(rows.filter{it.source.contains("latino")||langOf(it.title)==1}).distinctBy{it.id}
        }
        use(attempt{f.readJson<Array<Work>>().map(::normalize)}.orEmpty())
        if(!f.exists() || System.currentTimeMillis()-f.lastModified()>900000){
            val remote=cloud(kind)
            if(remote.isNotEmpty()){use(remote);attempt{f.writeJson(remote)}}
        }
    }
    fun canWarm()=preload && (!wifi || app.getSystemService(android.net.ConnectivityManager::class.java)?.isActiveNetworkMetered==false)
    private var pending:Pair<String,Deferred<SourceVideo?>>?=null
    fun prime(s:Show,e:Episode){
        val lang=language
        val id=key(s,e,lang)
        if(pending?.first==id && pending?.second?.isActive==true)return
        pending?.second?.cancel()
        pending=id to viewModelScope.async{prepare(s,e,lang)}
    }
    suspend fun library(ext:Extension)=attempt(25000){connect(ext).first{it.isBook && it.lang.startsWith("es")}}
    init{
        viewModelScope.launch{
            libraries=attempt{app.assets.open("directory.json").bufferedReader().use{json.fromJson(it,Array<Extension>::class.java).filter{!it.anime && !it.mixed}}}.orEmpty()
            launch{pull("book")}
            val f=File(app.filesDir,"season-v3.json")
            season=attempt{f.readJson<Array<Show>>().toList()}.orEmpty()
            if(season.isEmpty() || System.currentTimeMillis()-f.lastModified()>3600000L){
                val update=attempt(18000){json.fromJson(fetch("https://bankai-catalog.boxhibi-bankai.workers.dev/v1/season"),Array<Show>::class.java).take(25)}
                if(!update.isNullOrEmpty()){season=update;attempt{f.writeJson(update)}}
            }
        }
        viewModelScope.launch{
            entries=withContext(Dispatchers.IO){app.assets.open("anime.json").bufferedReader().use{json.fromJson(it,Array<Extension>::class.java).toList()}}
            val db=attempt(30000){Atlas(app)}
            atlas=db
            if(db!=null){
                size=withContext(Dispatchers.IO){db.size}
                rails=mapOf("Imprescindibles" to find("","","TV","","",22))
                ready=true
                genres=withContext(Dispatchers.IO){db.genres()}
                for((label,genre,kind,status) in listOf(listOf("Ahora en emisión","","TV","En emisión"),listOf("Isekai","Isekai","",""),listOf("Romance","Romance","",""),listOf("Fantasía","Fantasía","",""),listOf("Cine de anime","","Película",""),listOf("Acción","Acción","",""),listOf("Comedia","Comedia","",""))){
                    rails=rails+(label to find("",genre,kind,status,"",20))
                }
            }else{ready=true;issue="No se abrió el índice local. Reinicia para reintentar."}
            pull("anime")
            if(videoIndex.isEmpty())reload()
        }
        viewModelScope.launch {
            refreshDownloads()
            WorkManager.getInstance(app).getWorkInfosByTagFlow("bankai").collect{jobs->
                downloads=jobs.count{!it.state.isFinished}
                if(jobs.any{it.state.isFinished})refreshDownloads()
            }
        }
    }
    private suspend fun refreshDownloads(){saved=withContext(Dispatchers.IO){runCatching{app.saved()}.getOrDefault(emptyList())}}
    private suspend fun connect(ext:Extension):List<Provider> = connecting.getOrPut(ext.pkg){Mutex()}.withLock{
        clients.values.filter{it.ext.pkg==ext.pkg}.ifEmpty{
            CatalogPort.connect(app,ext).also{rows->rows.forEach{clients[it.id]=it}}
        }
    }
    private fun link(s:Show,w:Work){
        index.compute(s.id){_,before->(before.orEmpty()+w).distinctBy{it.id}.take(18)}
    }
    private suspend fun cards(rows:List<Work>):List<Show> = withContext(Dispatchers.IO){
        rows.filter(::safe).take(50).map{work->(atlas?.match(work)?:work.asShow()).also{link(it,work)}}
    }
    fun reload(){
        val current=++generation
        if(videoIndex.isNotEmpty())viewModelScope.launch{pull("book");pull("anime")}
        entries.filter{it.name in listOf("Jkanime","MonosChinos","AnimeLatinoHD","SoloLatino","Katanime")}.forEach{e->
            viewModelScope.launch{
                val p=slots.withPermit{attempt{connect(e).firstOrNull()}}?:return@launch
                val rows=slots.withPermit{attempt{p.list("",1).works}}.orEmpty()
                val shows=cards(rows)
                if(current!=generation)return@launch
                live=(live+shows).distinctBy{it.id}
                val dubbed=cards(rows.filter{langOf(it.title)==1 || e.name in listOf("SoloLatino","AnimeLatinoHD")})
                dubs=(dubs+dubbed).distinctBy{it.id}
                if(p.hasLatest){
                    val updates=slots.withPermit{attempt{p.list("",1,true).works}}.orEmpty()
                    fresh=(fresh+cards(updates)).distinctBy{it.id}
                }
            }
        }
    }
    fun open(s:Show,deep:Boolean=false){
        route?.cancel()
        pending?.second?.cancel();pending=null
        starting?.cancel()
        focus=s;choices=emptyList();looking=true;opening=false;playError="";rejected.clear()
        language=prefs.getInt("lang:"+s.id,prefs.getInt("audio",1))
        route=viewModelScope.launch{
            val names=(listOf(baseName(s.title))+s.aliases.split('|')).filter{it.isNotBlank()}.toSet()
            val candidates=(index[s.id].orEmpty()+withContext(Dispatchers.Default){videoIndex.filter{baseName(it.title) in names}}).distinctBy{it.id}
            val ranked=entries.sortedBy{ext->
                if(prefs.getLong("cool:"+ext.pkg,0)>System.currentTimeMillis())return@sortedBy 9
                if(prefs.getString("last:"+s.id+":"+language,"")==ext.pkg)return@sortedBy -1
                when{candidates.any{it.source.startsWith("ext:"+ext.pkg+":")}->0
                    language==1 && ext.name in listOf("AnimeLatinoHD","SoloLatino")->1
                    ext.name in listOf("Jkanime","MonosChinos","Katanime")->2
                    else->3}
            }
            val cache=File(app.filesDir,"shows/"+hash(s.id))
            fun publish(w:Work){
                if(focus?.id==s.id && w.parts.isNotEmpty() && safe(w) && !w.source.contains("donghua",true)){
                    choices=(choices.filterNot{it.id==w.id}+w).sortedBy{audioRank(it.title,language)}
                }
            }
            candidates.forEach(::publish)
            val old=attempt{if(cache.length() in 1L..4000000L && System.currentTimeMillis()-cache.lastModified()<21600000)cache.readJson<Array<Work>>().map(::normalize) else emptyList()}.orEmpty()
            if(!deep){
                old.forEach(::publish)
                if(old.isEmpty() && candidates.isNotEmpty()){
                    candidates.sortedByDescending{it.reference=="indexed"}.take(3).forEach{w->launch{
                        val cached=withTimeoutOrNull(2300){cloudDetail(w)}
                        if(cached!=null)publish(cached)
                    }}
                }
            }
            try{
                val lanes=Semaphore(3)
                ranked.map{ext->launch{
                    lanes.withPermit{
                        if(!deep && (choices.size>=3 && choices.any{langOf(it.title)==language} || video!=null || warmed.keys.any{it.startsWith(s.id+"|")}))return@withPermit
                        val hits=attempt(11000){
                            val p=connect(ext).firstOrNull()?:return@attempt emptyList<Work>()
                            val local=candidates.filter{it.source==p.id}
                            val found=if(!deep && local.isNotEmpty())local else {
                                val terms=listOf(s.title.substringBefore(" (").take(80),s.aliases.split('|').firstOrNull{it.length>3 && it!=canonical(s.title) && it.first().isLetter() && it.first().code<128}.orEmpty())
                                var rows=emptyList<Work>()
                                for(term in terms.filter{it.isNotBlank()}.distinct().take(2)){
                                    rows=p.list(term,1).works.filter{safe(it) && baseName(it.title) in names}
                                    if(rows.isNotEmpty())break
                                }
                                rows
                            }
                            found.sortedBy{audioRank(it.title,language)}.take(3)
                        }.orEmpty()
                        for(w in hits){
                            val p=clients[w.source]?:continue
                            val full=attempt(12000){p.details(w)}?:continue
                            ensureActive()
                            publish(full)
                        }
                    }
                }}.joinAll()
                val copy=choices.take(5)
                if(copy.isEmpty())omit(s) else hidden=hidden-s.id
                if(copy.isNotEmpty())attempt{cache.writeJson(copy)}
            }finally{if(isActive)looking=false}
        }
    }
    fun back(){
        if(video!=null){video=null;return}
        if(opening){starting?.cancel();opening=false;return}
        starting?.cancel();opening=false
        if(focus!=null){pending?.second?.cancel();pending=null;route?.cancel();focus=null;choices=emptyList();looking=false}
        else {page=0;filter=""}
    }
    private fun key(s:Show,e:Episode,lang:Int)=s.id+"|"+episodeKey(e.part)+"|"+lang
    private suspend fun resolve(s:Show,e:Episode,lang:Int,skip:Set<String>,available:List<Work> = choices):SourceVideo?{
        val offered=available.flatMap{w->w.parts.firstOrNull{episodeKey(it)==episodeKey(e.part)}?.let{listOf(Episode(w,it))}.orEmpty()}.ifEmpty{if(available.isEmpty())listOf(e) else emptyList()}
            .sortedBy{ep->if(skip.any{it.startsWith(ep.work.id+"|")})100 else if(lang==1 && clients[ep.work.source]?.ext?.name in listOf("SoloLatino","AnimeLatinoHD"))0 else audioRank(ep.work.title,lang)}
        return withTimeoutOrNull(37000){
            offered.take(8).chunked(3).firstNotNullOfOrNull{batch->
                val winner=CompletableDeferred<SourceVideo?>()
                val race=viewModelScope.launch { channelFlow<SourceVideo>{
                    for(ep in batch)launch(Dispatchers.IO){
                        attempt(11500){
                            val provider=clients[ep.work.source]?:connect(entries.first{ep.work.source.startsWith("ext:"+it.pkg+":")}).first{it.id==ep.work.source}
                            val seen=mutableSetOf<Stream>()
                            var sent=false
                            suspend fun test(rows:List<Stream>){
                                if(sent)return
                                for(option in rows.sortedBy{audioRank(it.name,lang)}){
                                    val identity=ep.work.id+"|"+option.name+"|"+ep.part.id
                                    if(identity in skip || !seen.add(option))continue
                                    val data=attempt(4500){option.resolve()}?:continue
                                    if(data.video.isBlank())continue
                                    val actual=langOf(option.name).takeIf{it>=0} ?: langOf(ep.work.title)
                                    val priority=actual==lang || data.audios.orEmpty().any{langOf(it.language)==lang} ||
                                        (lang==1 && provider.ext.name in listOf("AnimeLatinoHD","SoloLatino"))
                                    if(!priority)delay(if(actual<0)300 else 650)
                                    send(SourceVideo(s,ep,data,identity,lang));sent=true;return
                                }
                            }
                            val rows=provider.streams(ep.part,lang){test(it)}
                            test(rows)
                        }
                    }
                }.collect{winner.complete(it)};winner.complete(null) }
                try {winner.await()}finally{race.cancel()}
            }
        }
    }
    private suspend fun resolveLive(s:Show,e:Episode,lang:Int,skip:Set<String>):SourceVideo?=withTimeoutOrNull(18000){
        val output=Channel<SourceVideo?>(Channel.UNLIMITED)
        val tried=java.util.Collections.newSetFromMap(java.util.IdentityHashMap<Work,Boolean>())
        val running=mutableListOf<Job>()
        var pendingCount=0
        try{
            while(isActive){
                val more=choices.filter{it !in tried && it.parts.any{p->episodeKey(p)==episodeKey(e.part)}}.toMutableList()
                if(tried.isEmpty() && more.none{it.id==e.work.id})more.add(e.work)
                if(more.isNotEmpty() && pendingCount<2){
                    tried.addAll(more)
                    pendingCount++
                    running+=launch{output.trySend(resolve(s,e,lang,skip,more))}
                }
                if(pendingCount==0 && !looking)break
                val answer=withTimeoutOrNull(350){output.receiveCatching()}
                if(answer!=null){
                    pendingCount--
                    val ready=answer.getOrNull()
                    if(ready!=null)return@withTimeoutOrNull ready
                }
            }
            null
        }finally{running.forEach{it.cancel()};output.close()}
    }
    fun play(s:Show,e:Episode,retry:Boolean=false,download:Boolean=false){
        starting?.cancel()
        if(!retry){rejected.clear();failures=0}
        val lang=language
        opening=true;playError=""
        starting=viewModelScope.launch{
            try{
                val id=key(s,e,lang)
                val task=pending?.takeIf{it.first==id}?.second
                if(task!=null && task.isActive && !retry)withTimeoutOrNull(2500){task.join()}
                pending?.second?.cancel();pending=null
                val cached=warmed.remove(id)?.takeIf{System.currentTimeMillis()-it.first<240000}?.second
                val item=if(cached!=null && cached.identity !in rejected)cached else resolveLive(s,e,lang,rejected.toSet())
                if(item==null){omit(s);android.util.Log.i("BankaiPlayback","Ediciones consultadas: "+choices.size);playError="Este episodio no respondió. Prueba otro episodio o vuelve a buscar.";return@launch}
                if(download){
                    if(item.data.video.substringBefore('?').endsWith(".m3u8") || item.data.video.contains(".mpd"))issue="Este video solo permite reproducción en línea."
                    else {
                        val started=attempt{app.enqueue(item.episode.work,item.data,emptyList());true}
                        issue=if(started==true)"Descarga solicitada" else "No se pudo guardar este enlace"
                    }
                }else{
                    prefs.edit().putInt("lang:"+s.id,lang).apply()
                    video=item
                }
            }finally{if(isActive)opening=false}
        }
    }
    fun healthy(item:SourceVideo){
        hidden=hidden-item.show.id
        val pkg=clients[item.episode.work.source]?.ext?.pkg?:return
        prefs.edit().putString("last:"+item.show.id+":"+item.language,pkg).remove("cool:"+pkg).apply()
    }
    fun fail(session:SourceVideo,item:SourceVideo=session){
        if(video!==session)return
        video=null
        if(item.identity=="local"){issue="Archivo no disponible";return}
        clients[item.episode.work.source]?.ext?.pkg?.let{prefs.edit().putLong("cool:"+it,System.currentTimeMillis()+300000).apply()}
        rejected+=item.identity
        if(++failures<=2)play(item.show,item.episode,true) else playError="No se pudo iniciar el video. Prueba otra edición."
    }
    fun local(w:Work){
        val p=w.parts.single()
        video=SourceVideo(w.asShow(),Episode(w,p),p,"local",language)
    }
    fun after(item:SourceVideo):Episode? {
        val all=episodes
        val i=all.indexOfFirst{episodeKey(it.part)==episodeKey(item.episode.part)}
        return if(i<0)null else all.getOrNull(i+1)
    }
    suspend fun prepare(s:Show,e:Episode,lang:Int):SourceVideo?{
        val id=key(s,e,lang)
        warmed[id]?.takeIf{System.currentTimeMillis()-it.first<240000}?.let{return it.second}
        val item=resolve(s,e,lang,emptySet())?:return null
        if(warmed.size>4)warmed.clear()
        warmed[id]=System.currentTimeMillis() to item
        return item
    }
    override fun onCleared(){atlas?.close()}
}
