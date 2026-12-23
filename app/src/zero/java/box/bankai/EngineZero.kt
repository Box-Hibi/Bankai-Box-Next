package box.bankai

import android.app.Application
import androidx.lifecycle.*
import androidx.compose.runtime.*
import androidx.work.*
import kotlinx.coroutines.*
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
    var latAnime by mutableStateOf(prefs.getBoolean("latAnime",false))
    private var entries=emptyList<Extension>()
    private var atlas:Atlas?=null
    private var route:Job?=null
    private var starting:Job?=null
    private val warmed=ConcurrentHashMap<String,Pair<Long,SourceVideo>>()
    private val history=app.getSharedPreferences("history",0)
    private val rejected=mutableSetOf<String>()
    private var failures=0
    private val checks=Semaphore(2)
    private val linkSlots=Semaphore(6)
    var retryTarget by mutableStateOf<Episode?>(null)
        private set
    var refreshingLinks by mutableStateOf(false)
        private set
    var autoRepair by mutableStateOf(prefs.getBoolean("autoRepair",true))
    var shimmer by mutableStateOf(prefs.getBoolean("shimmer",true))
    private var generation=0
    val episodes get()=choices.flatMap{w->w.parts.map{Episode(w,it)}}.distinctBy{episodeKey(it.part)}
        .sortedWith(compareBy<Episode>{it.part.season}.thenBy{it.part.ordinal()?:Float.MAX_VALUE})
    fun config(){prefs.edit().putBoolean("autoRepair",autoRepair).putBoolean("shimmer",shimmer).putInt("audio",defaultLanguage).putInt("quality",quality).putBoolean("auto",auto).putBoolean("preload",preload).putBoolean("wifi",wifi).apply()}
    fun favorite(s:Show){
        val f=app.getSharedPreferences("fav",0).edit()
        if(fav.any{it.id==s.id}){fav=fav.filterNot{it.id==s.id};f.remove(s.id)}
        else{fav=listOf(s)+fav;f.putString(s.id,json.toJson(s))}
        f.apply()
    }
    fun rememberTime(item:SourceVideo,pos:Long,len:Long,ended:Boolean=false){
        if(len<=0 || pos<0)return
        val s=item.show
        val key=episodeKey(item.episode.part)
        val record=Progress(s,key,item.episode.part.title,pos,len,ended || pos>=len-1500,System.currentTimeMillis())
        history.edit().putString(s.id,json.toJson(record)).apply()
        progress=listOf(record)+progress.filterNot{it.show.id==s.id}
    }
    data class Backup(val version:Int,val favorites:List<Show>,val records:List<Progress>)
    fun transfer(uri:android.net.Uri,restore:Boolean){
        if(uri.scheme!="content")return
        viewModelScope.launch{
            val store=app.contentResolver
            val snapshot=Backup(1,fav,progress)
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
                require(b.version==1 && b.records.size+b.favorites.size<=10000)
                for(s in b.favorites+b.records.map{it.show}){
                    require(s.id.length in 1..512 && s.title.length in 1..500 && s.aliases.length<=50000 && s.format.length<=90 && s.status.length<=120 && s.tags.length<=8000)
                    require(s.art.isBlank() || s.art.startsWith("https://"))
                }
                require(b.records.all{it.title.length<=1000 && it.key.length<=1000 && it.position in 0..it.duration && it.stamp>0})
                b
            }
            if(copy==null){issue="No se pudo leer la copia de Bankai Box";return@launch}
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
    fun clearHistory(){history.edit().clear().apply();progress=emptyList()}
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
    private suspend fun cloud(path:String)=attempt(12500){
        json.fromJson(fetch(api+path),Array<Work>::class.java).filter{it.id.matches(Regex("[a-f0-9]{64}")) && it.source.startsWith("ext:") && !it.source.contains(".mundodonghua:") && safe(it)}
    }.orEmpty()
    suspend fun cloudDetail(w:Work)=cloud("work/"+w.id).firstOrNull{it.id==w.id && it.source==w.source && it.parts.isNotEmpty()}
    private suspend fun pull(kind:String){
        val f=File(app.filesDir,"bankai-"+kind+".json")
        suspend fun use(rows:List<Work>){
            if(rows.isEmpty())return
            
            videoIndex=rows
            val mix=rows.groupBy{it.source}.values.take(14)
            val top=(0..5).flatMap{i->mix.mapNotNull{it.getOrNull(i)}}
            live=cards(top).distinctBy{it.id}
            fresh=cards(top.take(30)).distinctBy{it.id}
            dubs=cards(rows.filter{it.source.contains("latino")||langOf(it.title)==1}).distinctBy{it.id}
        }
        use(attempt{f.readJson<Array<Work>>().toList()}.orEmpty().filterNot{it.source.contains(".mundodonghua:")})
        if(!f.exists() || System.currentTimeMillis()-f.lastModified()>900000){
            val remote=cloud(kind)
            if(remote.isNotEmpty()){use(remote);attempt{f.writeJson(remote)}}
        }
    }
    fun canWarm()=preload && (!wifi || app.getSystemService(android.net.ConnectivityManager::class.java)?.isActiveNetworkMetered==false)
    private var pending:Pair<String,Job>?=null
    fun prime(s:Show,e:Episode){
        val lang=language
        val id=key(s,e,lang)
        if(pending?.first==id && pending?.second?.isActive==true)return
        pending?.second?.cancel()
        pending=id to viewModelScope.launch{scanEpisode(s,e)}
    }
    fun forgetReader(e:Extension){clients.keys.filter{it.startsWith("ext:"+e.pkg+":")}.forEach{clients.remove(it)}}
    suspend fun library(ext:Extension,source:String?=null)=attempt(18000){
        val books=try{connect(ext).filter{it.isBook}}catch(t:Exception){android.util.Log.w("BankaiReader",ext.name+" "+t.javaClass.simpleName+" "+t.message?.takeIf{it.matches(Regex("[A-Za-z]+"))});throw t}
        if(source!=null)books.firstOrNull{it.id==source} else books.firstOrNull{it.lang.startsWith("es")}?:books.firstOrNull()
    }
    init{
        viewModelScope.launch{
            libraries=attempt{LocalSources.list(app)}.orEmpty()
            val f=File(app.filesDir,"season-v3.json")
            season=attempt{f.readJson<Array<Show>>().toList()}.orEmpty()
            if(season.isEmpty() || System.currentTimeMillis()-f.lastModified()>3600000L){
                val update=attempt(18000){json.fromJson(fetch("https://bankai-catalog.boxhibi-bankai.workers.dev/v1/season"),Array<Show>::class.java).take(25)}
                if(!update.isNullOrEmpty()){season=update;attempt{f.writeJson(update)}}
            }
        }
        viewModelScope.launch{
            entries=withContext(Dispatchers.IO){listOf("anime.json","optional-anime.json").flatMap{file->app.assets.open(file).bufferedReader().use{json.fromJson(it,Array<Extension>::class.java).filterNot{e->e.pkg.endsWith(".mundodonghua")}}}}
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
        index.compute(s.id){_,before->(listOf(w)+before.orEmpty()).distinctBy{it.id}.take(18)}
    }
    private suspend fun cards(rows:List<Work>):List<Show> = withContext(Dispatchers.IO){
        rows.filter(::safe).take(50).map{work->(atlas?.match(work)?:work.asShow()).also{link(it,work)}}
    }
    fun reload(){
        val current=++generation
        if(videoIndex.isNotEmpty())viewModelScope.launch{pull("anime")}
        entries.filter{(!it.mixed || latAnime) && it.name in listOf("Jkanime","MonosChinos","AnimeLatinoHD","SoloLatino","Katanime")}.forEach{e->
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
    var addon by mutableStateOf(prefs.getString("addon","").orEmpty())
    private val blocked=mutableStateMapOf<String,Long>()
    fun retryChecks(){blocked.clear()}
    fun recommend(s:Show)=available(s) && !baseName(s.title).startsWith("one piece")
    fun available(s:Show)=s.released() && (blocked[s.id]?:0)<=System.currentTimeMillis()
    fun open(s:Show,deep:Boolean=false){
        route?.cancel()
        pending?.second?.cancel();pending=null
        starting?.cancel()
        retryTarget=null;refreshingLinks=false
        focus=s;choices=emptyList();looking=true;opening=false;playError="";rejected.clear()
        language=defaultLanguage
        route=viewModelScope.launch{
            try{
                collectWorks(s,deep,language){if(focus?.id==s.id)choices=it}
                if(focus?.id==s.id && choices.isEmpty())blocked[s.id]=System.currentTimeMillis()+90000
            }
            finally{if(isActive)looking=false}
        }
    }
    private suspend fun collectWorks(s:Show,deep:Boolean,language:Int,report:(List<Work>)->Unit)=coroutineScope{
        var foundWorks=emptyList<Work>()
            val names=s.keys()
            val candidates=(index[s.id].orEmpty()+withContext(Dispatchers.Default){videoIndex.filter{editionName(it.title) in names}}).distinctBy{it.id}
            val ranked=entries.filter{!it.mixed || latAnime}.sortedBy{ext->
                if(prefs.getLong("cool:"+ext.pkg,0)>System.currentTimeMillis())return@sortedBy 9
                if(prefs.getString("last:"+s.id+":"+language,"")==ext.pkg)return@sortedBy -1
                when{ext.name=="AnimeAv1"->0
                    candidates.any{it.source.startsWith("ext:"+ext.pkg+":")}->0
                    language==1 && ext.name in listOf("AnimeLatinoHD","SoloLatino","LatAnime")->1
                    ext.name in listOf("Jkanime","MonosChinos","Katanime","LatAnime")->2
                    else->3}
            }
            val cache=File(app.filesDir,"shows/"+hash(s.id))
            fun publish(w:Work){
                if(w.parts.isNotEmpty() && safe(w) && !(s.format=="TV" && w.parts.size==1 && s.count>1 && (w.source.contains(".doramasflix:") || w.source.contains(".doramasyt:"))) && (!w.source.contains(".latanime:") || latAnime)){
                    foundWorks=(foundWorks.filterNot{it.id==w.id}+w).sortedBy{audioRank(it.title,language)}
                    report(foundWorks)
                }
            }
            candidates.filter{it.parts.isNotEmpty() && it.source.startsWith("ext:") && (!it.source.contains(".latanime:") || latAnime)}.forEach(::publish)
            val addonJob=launch{attempt(6500){Hybrid.catalog(s,addon)}?.let(::publish)}
            val priorStamp=cache.lastModified()
            val old=attempt{if(cache.length() in 1L..4000000L && System.currentTimeMillis()-cache.lastModified()<604800000)cache.readJson<Array<Work>>().toList() else emptyList()}.orEmpty()
            if(!deep){
                old.filterNot{cached->foundWorks.any{it.id==cached.id} || cached.source.contains(".mundodonghua:") || (cached.source.contains(".latanime:") && !latAnime) || (cached.source.startsWith("addon:") && cached.source!="addon:"+hash(addon))}.forEach(::publish)
                if(foundWorks.isEmpty() && candidates.isNotEmpty())launch{
                    candidates.take(3).map{w->launch{
                        val cached=withTimeoutOrNull(2300){cloudDetail(w)}
                        if(cached!=null && foundWorks.none{it.id==cached.id})publish(cached)
                    }}.joinAll()
                }
            }
            try{
                val slots=Semaphore(5)
                withTimeoutOrNull(if(deep)45000L else 16500L){
                ranked.map{ext->launch{slots.withPermit{
                    if(!deep && foundWorks.size>=5 && ext.name !in listOf("AnimeLatinoHD","SoloLatino","LatAnime"))return@withPermit
                        val hits=attempt(if(deep)18000L else 10500L){
                            val p=connect(ext).firstOrNull()?:return@attempt emptyList<Work>()
                            val local=candidates.filter{it.source==p.id}
                            val found=if(!deep && local.isNotEmpty() && (language!=1 || local.any{langOf(it.title)==1}))local else {
                                val terms=(listOf(when{
                                    "solo leveling temporada 2" in names->"Solo Leveling"
                                    "kaoru hana wa rin to saku" in names->"Kaoru Hana"
                                    else->s.title.substringBefore(" (").substringBefore(":").take(80)
                                },s.title.take(80))+names.filter{it.length>4 && it!=canonical(s.title)}).distinct()
                                var rows=local
                                val queries=if(language==1 && ext.name !in listOf("AnimeLatinoHD","SoloLatino"))listOf(terms.first(),terms.first()+" Latino")+terms.drop(1) else terms
                                for(term in queries.filter{it.isNotBlank()}.distinct().take(if(deep)4 else 2)){
                                    rows=(rows+runCatching{p.list(term,1).works.filter{safe(it) && editionName(it.title) in names}}.getOrDefault(emptyList())).distinctBy{it.id}
                                    ensureActive()
                                    if(rows.isNotEmpty() && (!deep || language!=1 || rows.any{langOf(it.title)==1} || ext.name in listOf("AnimeLatinoHD","SoloLatino")))break
                                }
                                rows
                            }
                            found.sortedBy{audioRank(it.title,language)}.take(3)
                        }.orEmpty()
                        if(language==1 && hits.none{langOf(it.title)==1} && ext.name in listOf("AnimeAv1","Jkanime","MonosChinos","AnimeLatinoHD","SoloLatino","Katanime","LatAnime","VerAnimes")){
                            launch{
                                val extra=attempt(9500){
                                    val src=connect(ext).firstOrNull()?:return@attempt null
                                    val short=when{
                                        "solo leveling temporada 2" in names->"Solo Leveling Season 2"
                                        "kaoru hana wa rin to saku" in names->"Kaoru Hana wa Rin to Saku"
                                        else->s.title.substringBefore(":").take(70)
                                    }
                                    val query=if(ext.name in listOf("AnimeLatinoHD","SoloLatino","LatAnime"))s.aliases.split('|').firstOrNull{it!=canonical(short) && it.length>4 && it.all{c->c.code<128}}?:short else "$short Latino"
                                    val hit=src.list(query,1).works.firstOrNull{w->safe(w) && editionName(w.title) in names && hits.none{it.id==w.id}}?:return@attempt null
                                    src.details(hit)
                                }
                                if(extra!=null)publish(extra)
                            }
                        }
                        for(w in hits){
                            val p=clients[w.source]?:continue
                            if(!deep && w.parts.isNotEmpty() && cache.lastModified()>System.currentTimeMillis()-3600000 && foundWorks.any{it.id==w.id})continue
                            val full=attempt(if(deep)16000L else 7500L){p.details(w)}?:continue
                            ensureActive()
                            publish(full)
                        }
                    }}}.joinAll()
                }
                addonJob.join()
                val copy=foundWorks.take(5)
                if(copy.isNotEmpty() && (priorStamp==0L || copy!=old.take(5)))attempt{cache.writeJson(copy)}
            }finally{Unit}
    }
    fun back(){
        if(video!=null){video=null;return}
        starting?.cancel();opening=false
        if(focus!=null){pending?.second?.cancel();pending=null;route?.cancel();focus=null;choices=emptyList();looking=false}
        else {page=0;filter=""}
    }
    private fun key(s:Show,e:Episode,lang:Int)=s.id+"|"+episodeKey(e.part)+"|"+lang
    private suspend fun resolve(s:Show,e:Episode,lang:Int,skip:Set<String>,pool:List<Work> = choices,scan:Boolean=false):SourceVideo?{
        val offered=pool.mapNotNull{w->w.parts.firstOrNull{episodeKey(it)==episodeKey(e.part)}?.let{Episode(w,it)}}
            .ifEmpty{listOf(e)}.distinctBy{it.work.id}
            .sortedBy{ep->if(lang==1 && clients[ep.work.source]?.ext?.name in listOf("SoloLatino","AnimeLatinoHD"))0 else audioRank(ep.work.title,lang)}
        val winner=CompletableDeferred<SourceVideo?>()
        val race=viewModelScope.launch(Dispatchers.IO){
            val slots=Semaphore(3)
            try{
                supervisorScope {
                    offered.take(8).map{ep->launch{
                        slots.withPermit {
                            if(winner.isCompleted)return@withPermit
                            attempt(18000){
                                val provider=if(ep.work.source.startsWith("addon:"))null else clients[ep.work.source]?:connect(entries.first{ep.work.source.startsWith("ext:"+it.pkg+":")}).first{it.id==ep.work.source}
                                val seen=mutableSetOf<Stream>()
                                val links=ConcurrentHashMap.newKeySet<String>()
                                val perEdition=Semaphore(2)
                                coroutineScope {
                                    fun submit(rows:List<Stream>){
                                        for(option in rows.sortedBy{audioRank(it.name,lang)*10+if(Regex("(?i)mp4|m3u8|hls|direct|1080p|720p").containsMatchIn(it.name))0 else 1}){
                                            if(winner.isCompleted)break
                                            val baseId=ep.work.id+"|"+ep.part.id
                                            if(!seen.add(option))continue
                                            launch{
                                                perEdition.withPermit resolveOne@{
                                                    if(winner.isCompleted)return@resolveOne
                                                    val data=linkSlots.withPermit{
                                                        if(winner.isCompleted)null else attempt(5200){option.resolve()}
                                                    }?:return@resolveOne
                                                    if(data.video.isBlank())return@resolveOne
                                                    val identity=baseId+"|"+hash(data.video)
                                                    if(identity in skip || !links.add(identity+data.audios.hashCode()))return@resolveOne
                                                    val actual=langOf(option.name).takeIf{it>=0}?:langOf(ep.work.title)
                                                    val declared=when{
                                                        actual>=0->actual
                                                        Regex("(?i)\\b(sub|subtitulado|subbed)\\b").containsMatchIn(option.name)->2
                                                        provider?.ext?.name in listOf("AnimeLatinoHD","SoloLatino")->1
                                                        else->-1
                                                    }
                                                    val targets=if(scan)(listOf(lang,declared)+data.audios.orEmpty().map{langOf(it.language)}).filter{it>=0}.distinct().let{if(data.audios.isNullOrEmpty())listOf(lang) else it} else listOf(lang)
                                                    val remaining=targets.toMutableList()
                                                    val tested=mutableSetOf<Int>()
                                                    while(remaining.isNotEmpty()){
                                                        val t=remaining.removeAt(0)
                                                        if(!tested.add(t))continue
                                                        if(winner.isCompleted)break
                                                        val candidate=SourceVideo(s,ep,data,identity,t)
                                                        val embedded=mutableSetOf<Int>()
                                                        val observed=checks.withPermit{if(winner.isCompleted)null else attempt(6500){verifyEdition(app,candidate,declared,embedded)}}?:continue
                                                        if(scan)remaining.addAll(embedded.filter{it!=observed && it !in tested})
                                                        if(observed!=t && data.audios.orEmpty().any{langOf(it.language)==t})continue
                                                        val result=candidate.copy(language=observed)
                                                        if(warmed.size>48)warmed.clear()
                                                        warmed.compute(key(s,e,observed)){_,prev->if(prev!=null && System.currentTimeMillis()-prev.first<120000 && prev.second.identity !in skip)prev else System.currentTimeMillis() to result}
                                                        if(!scan && observed==lang){android.util.Log.i("BankaiSource","valid "+ep.work.source.substringBeforeLast(":")+" lang="+observed);winner.complete(result)}
                                                    }
                                                }
                                            }
                                        }
                                    }
                                    val rows=attempt(9000){if(provider==null)Hybrid.streams(ep.work,ep.part,addon) else provider.streams(ep.part,lang){submit(it)}}
                                    if(rows!=null)submit(rows)
                                    android.util.Log.i("BankaiSource",ep.work.source.substringBeforeLast(":")+" options="+seen.size)
                                }
                            }
                        }
                    }}.joinAll()
                }
            }finally{winner.complete(null)}
        }
        return try{withTimeoutOrNull(19500){winner.await()}}finally{race.cancel()}
    }
    private suspend fun repair(s:Show,e:Episode,lang:Int):SourceVideo?{
        val pool=(listOf(e.work)+choices).distinctBy{it.id}.take(3)
        val fresh=supervisorScope{
            pool.map{w->async{
                attempt(6500){
                    val p=clients[w.source]?:connect(entries.first{w.source.startsWith("ext:"+it.pkg+":")}).first{it.id==w.source}
                    p.details(w)
                }?.takeIf{it.id==w.id && it.source==w.source && safe(it) &&
                    it.parts.any{p->episodeKey(p)==episodeKey(e.part)}}
            }}.awaitAll().filterNotNull()
        }
        ensureActiveRoute(s)
        if(fresh.isEmpty())return null
        choices=(fresh+choices).distinctBy{it.id}.sortedBy{audioRank(it.title,lang)}
        return resolve(s,e,lang,rejected.toSet(),fresh)
    }
    private suspend fun ensureActiveRoute(s:Show){
        currentCoroutineContext().ensureActive()
        if(focus?.id!=s.id)throw CancellationException("Ficha cerrada")
    }
    fun choose(item:SourceVideo,download:Boolean){
        language=item.language
        warmed[key(item.show,item.episode,language)]=System.currentTimeMillis() to item
        play(item.show,item.episode,download=download)
    }
    fun play(s:Show,e:Episode,retry:Boolean=false,download:Boolean=false){
        starting?.cancel()
        if(!retry){rejected.clear();failures=0}
        val lang=language
        opening=true;playError="";retryTarget=null;refreshingLinks=false
        starting=viewModelScope.launch{
            try{
                val id=key(s,e,lang)
                pending?.second?.cancel();pending=null
                val cached=warmed.remove(id)?.takeIf{System.currentTimeMillis()-it.first<240000}?.second
                val first=if(cached!=null && cached.identity !in rejected)cached else resolve(s,e,lang,rejected.toSet())
                val item=first ?: if(autoRepair && !retry && focus?.id==s.id){
                    refreshingLinks=true
                    repair(s,e,lang)
                }else null
                if(item==null){
                    retryTarget=if(download)null else e
                    playError="No se encontró video para "+e.part.title+". Puedes reintentar o buscar más ediciones."
                    return@launch
                }
                if(download){
                    if(item.data.video.substringBefore('?').endsWith(".m3u8") || item.data.video.contains(".mpd"))issue="Este video solo permite reproducción en línea."
                    else {
                        val started=attempt{app.enqueue(item.episode.work,item.data,emptyList());true}
                        issue=if(started==true)"Descarga solicitada" else "No se pudo guardar este enlace"
                    }
                }else{
                    
                    video=item
                }
            }finally{if(isActive){opening=false;refreshingLinks=false}}
        }
    }
    fun healthy(item:SourceVideo){
        blocked.remove(item.show.id)
        val pkg=clients[item.episode.work.source]?.ext?.pkg?:return
        prefs.edit().putString("last:"+item.show.id+":"+item.language,pkg).remove("cool:"+pkg).apply()
    }
    fun fail(session:SourceVideo,item:SourceVideo=session){
        if(video!==session)return
        video=null
        if(item.identity=="local"){issue="Archivo no disponible";return}
        clients[item.episode.work.source]?.ext?.pkg?.let{prefs.edit().putLong("cool:"+it,System.currentTimeMillis()+300000).apply()}
        rejected+=item.identity
        warmed.entries.removeIf{it.value.second.identity==item.identity}
        if(++failures<=2)play(item.show,item.episode,true) else {retryTarget=item.episode;playError="No se pudo iniciar el video. Prueba otra edición."}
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
    suspend fun discover(s:Show,e:Episode,onItem:(Int,SourceVideo)->Unit)=coroutineScope{
        prime(s,e)
        val session=pending?.second?:return@coroutineScope
        try{
            while(session.isActive){
                for(i in 0..4)verified(s,e,i)?.let{onItem(i,it)}
                delay(90)
            }
            for(i in 0..4)verified(s,e,i)?.let{onItem(i,it)}
            if((0..4).none{verified(s,e,it)!=null} && episodes.firstOrNull()?.let{episodeKey(it.part)==episodeKey(e.part)}==true)blocked[s.id]=System.currentTimeMillis()+90000
        }finally{session.cancel()}
    }
    private suspend fun scanEpisode(s:Show,e:Episode)=coroutineScope{
        val ids=mutableSetOf<String>()
        val start=System.currentTimeMillis()
        val jobs=mutableListOf<Job>()
        do{
            val pool=choices.filter{w->w.parts.any{episodeKey(it)==episodeKey(e.part)} && ids.add(w.id)}
            if(pool.isNotEmpty())jobs+=launch{resolve(s,e,language,emptySet(),pool,true)}
            delay(120)
        }while((looking || jobs.any{it.isActive}) && System.currentTimeMillis()-start<17500)
        jobs.forEach{it.cancel()}
    }
    fun verified(s:Show,e:Episode,lang:Int)=warmed[key(s,e,lang)]?.takeIf{System.currentTimeMillis()-it.first<240000 && it.second.identity !in rejected}?.second
    suspend fun prepare(s:Show,e:Episode,lang:Int):SourceVideo?{
        val id=key(s,e,lang)
        warmed[id]?.takeIf{System.currentTimeMillis()-it.first<240000}?.let{return it.second}
        val item=resolve(s,e,lang,emptySet())?:return null
        if(warmed.size>24)warmed.clear()
        warmed[id]=System.currentTimeMillis() to item
        return item
    }
    override fun onCleared(){atlas?.close()}
}
