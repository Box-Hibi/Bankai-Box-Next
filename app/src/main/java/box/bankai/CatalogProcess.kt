package box.bankai

import android.app.Application
import android.content.*
import android.database.Cursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import java.io.*
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

// A private secondary process keeps third-party runtime failures out of the UI.
// It shares the application's permissions. Only signed directory entries may load.
private data class Query(
    val pkg:String, val op:String, val id:Long=0, val text:String="", val index:Int=0,
    val work:Work?=null, val part:Part?=null, val season:Int?=null,
    var doh:Boolean=false,var resolver:Int=0
)
private data class Entry(val id:Long,val name:String,val lang:String,val latest:Boolean)
private data class Choice(val token:String,val label:String)
private const val LIMIT=12*1024*1024
private fun Context.inputFile(key:String):File {
    require(key.length==36 && UUID.fromString(key).toString()==key)
    return File(cacheDir,"query-"+key)
}

class CatalogProcess:ContentProvider(){
    private val scope=CoroutineScope(SupervisorJob()+Dispatchers.IO)
    private val active=ConcurrentHashMap<String,Job>()
    private val loaded=ConcurrentHashMap<String,List<Provider>>()
    private val locks=ConcurrentHashMap<String,Mutex>()
    private val options=object:LinkedHashMap<String,Stream>(128,.75f,true){
        override fun removeEldestEntry(eldest:MutableMap.MutableEntry<String,Stream>?)=size>256
    }
    private val app get()=requireNotNull(context).applicationContext as Application
    private val directory by lazy {
        app.assets.open("directory.json").bufferedReader().use{json.fromJson(it,Array<Extension>::class.java)}
            .associateBy{it.pkg}
    }
    override fun onCreate():Boolean{
        if(android.os.Build.VERSION.SDK_INT>=28)runCatching{android.webkit.WebView.setDataDirectorySuffix("bankai_catalog")}
        return true
    }
    override fun getType(uri:Uri)="application/octet-stream"
    override fun insert(uri:Uri,values:ContentValues?):Uri?=null
    override fun query(uri:Uri,projection:Array<out String>?,selection:String?,args:Array<out String>?,order:String?):Cursor?=null
    override fun update(uri:Uri,values:ContentValues?,selection:String?,args:Array<out String>?)=0
    override fun delete(uri:Uri,selection:String?,args:Array<out String>?):Int{
        active[uri.lastPathSegment.orEmpty()]?.cancel()
        return 0
    }
    override fun openFile(uri:Uri,mode:String):ParcelFileDescriptor {
        require(mode=="r")
        val key=requireNotNull(uri.lastPathSegment)
        val file=app.inputFile(key)
        val pipe=ParcelFileDescriptor.createPipe()
        val job=scope.launch(start=CoroutineStart.LAZY){
            try {
                DataOutputStream(BufferedOutputStream(ParcelFileDescriptor.AutoCloseOutputStream(pipe[1]))).use{out->
                    fun frame(type:Int,value:Any){
                        val bytes=json.toJson(value).toByteArray()
                        require(bytes.size<=LIMIT)
                        out.writeByte(type);out.writeInt(bytes.size);out.write(bytes);out.flush()
                    }
                    try {
                        check(file.length() in 1L..LIMIT.toLong())
                        val q=file.readJson<Query>()
                        file.delete()
                        BankaiDns.configure(q.doh,q.resolver)
                        val result=withTimeout(60000){execute(q){frame(1,it)}}
                        frame(2,result)
                    }catch(t:Throwable){
                        if(t is VirtualMachineError && t !is StackOverflowError)throw t
                        frame(3,t.javaClass.simpleName)
                    }
                }
            }catch(_:IOException){}finally{active.remove(key);file.delete();runCatching{pipe[1].close()}}
        }
        active[key]=job
        job.start()
        return pipe[0]
    }
    private suspend fun execute(q:Query,partial:(List<Choice>)->Unit):Any{
        val ext=directory.getValue(q.pkg)
        val all=loaded[q.pkg] ?: locks.computeIfAbsent(q.pkg){Mutex()}.withLock {
            loaded[q.pkg] ?: Host.load(app,ext).also{loaded[q.pkg]=it}
        }
        if(q.op=="connect")return all.map{Entry(it.sourceId,it.name,it.lang,it.hasLatest)}
        val p=all.first{it.sourceId==q.id}
        return when(q.op){
            "image"->{
                val provider=p.book as? eu.kanade.tachiyomi.source.online.HttpSource ?: error("Sin lector HTTP")
                val url=checked(q.text).toString()
                val dest=File(app.cacheDir,"page-"+hash(q.pkg+"|"+q.text))
                if(!dest.isFile){
                    val temp=File.createTempFile("reading-",".tmp",app.cacheDir)
                    try{
                        provider.getImage(eu.kanade.tachiyomi.source.model.Page(imageUrl=url)).use{response->
                            check(response.isSuccessful)
                            response.body.byteStream().use{input->
                                temp.outputStream().buffered().use{out->
                                    val buf=ByteArray(32768)
                                    var total=0
                                    while(true){
                                        val n=input.read(buf)
                                        if(n<0)break
                                        total+=n;check(total<=16000000);out.write(buf,0,n)
                                    }
                                }
                            }
                        }
                        val bounds=android.graphics.BitmapFactory.Options().apply{inJustDecodeBounds=true}
                        android.graphics.BitmapFactory.decodeFile(temp.path,bounds)
                        require(bounds.outWidth>0 && bounds.outHeight>0)
                        check(temp.renameTo(dest)||dest.exists())
                        val files=app.cacheDir.listFiles().orEmpty().filter{it.name.startsWith("page-")}
                        var size=files.sumOf{it.length()}
                        for(f in files.sortedBy{it.lastModified()}){
                            if(size<96000000)break
                            if(f!=dest){val bytes=f.length();if(f.delete())size-=bytes}
                        }
                    }finally{temp.delete()}
                }
                true
            }
            "list","latest"->p.list(q.text,q.index,q.op=="latest")
            "details"->p.details(requireNotNull(q.work),q.season)
            "pages"->p.pages(requireNotNull(q.part))
            "resolve"->requireNotNull(synchronized(options){options[q.text]}).resolve()
            "streams"->{
                val seen=mutableMapOf<Stream,Choice>()
                fun encode(rows:List<Stream>)=rows.take(80).map{stream->
                    seen.getOrPut(stream){
                        val token=UUID.randomUUID().toString()
                        synchronized(options){options[token]=stream}
                        Choice(token,stream.name)
                    }
                }
                encode(p.streams(requireNotNull(q.part),q.index){partial(encode(it))})
            }
            else->error("Operación desconocida")
        }
    }
}

// Do not hold a stable provider reference: Android may terminate stable clients
// when a provider dies. The pipe also avoids Binder's transaction size limit.
private suspend fun transfer(app:Application,q:Query,partial:suspend(String)->Unit={}):String=withContext(Dispatchers.IO){
    val key=UUID.randomUUID().toString()
    val uri=Uri.parse("content://"+app.packageName+".catalog/"+key)
    val prefs=app.getSharedPreferences("bankai",0)
    q.doh=prefs.getBoolean("doh",false)
    q.resolver=prefs.getInt("resolver",0)
    val file=app.inputFile(key)
    try {
        file.writeJson(q)
        val client=app.contentResolver.acquireUnstableContentProviderClient(uri) ?: throw IOException("Catálogo no disponible")
        client.use{
            val pipe=client.openFile(uri,"r") ?: throw IOException("Reconecta el catálogo")
            var done=false
            try{
                DataInputStream(BufferedInputStream(ParcelFileDescriptor.AutoCloseInputStream(pipe))).use{input->
                    while(true){
                        ensureActive()
                        val type=input.readUnsignedByte()
                        val length=input.readInt()
                        if(length !in 1..LIMIT)throw IOException("Respuesta demasiado grande")
                        val bytes=ByteArray(length)
                        input.readFully(bytes)
                        val data=bytes.toString(Charsets.UTF_8)
                        when(type){
                            1->partial(data)
                            2->{done=true;return@withContext data}
                            else->{done=true;throw IOException("La fuente no respondió")}
                        }
                    }
                }
            }finally{if(!done)runCatching{client.delete(uri,null,null)}}
        }
        error("Respuesta incompleta")
    }catch(e:android.os.RemoteException){throw IOException("Se reinició el catálogo",e)}
    finally{file.delete()}
}

suspend fun readImageFile(app:Application,p:Provider,url:String):File{
    val file=File(app.cacheDir,"page-"+hash(p.ext.pkg+"|"+url))
    if(!file.isFile)transfer(app,Query(p.ext.pkg,"image",p.sourceId,url))
    check(file.isFile)
    return file
}

class CatalogPort private constructor(private val app:Application,private val pkg:String,private val id:Long,val latest:Boolean){
    companion object {
        suspend fun connect(app:Application,e:Extension):List<Provider>{
            val entries=json.fromJson(transfer(app,Query(e.pkg,"connect")),Array<Entry>::class.java)
            return entries.map{Provider(e,it.id,it.name,it.lang,remote=CatalogPort(app,e.pkg,it.id,it.latest))}
        }
    }
    suspend fun list(text:String,page:Int,latest:Boolean):Source =
        json.fromJson(transfer(app,Query(pkg,if(latest)"latest" else "list",id,text,page)),Source::class.java)
    suspend fun details(w:Work,season:Int?):Work =
        json.fromJson(transfer(app,Query(pkg,"details",id,work=w,season=season)),Work::class.java)
    suspend fun pages(p:Part):Part =
        json.fromJson(transfer(app,Query(pkg,"pages",id,part=p)),Part::class.java)
    suspend fun streams(p:Part,preferred:Int,onReady:suspend(List<Stream>)->Unit):List<Stream>{
        val seen=mutableMapOf<String,Stream>()
        fun decode(data:String)=json.fromJson(data,Array<Choice>::class.java).map{c->
            seen.getOrPut(c.token){Stream(c.label){
                json.fromJson(transfer(app,Query(pkg,"resolve",id,c.token)),Part::class.java)
            }}
        }
        return decode(transfer(app,Query(pkg,"streams",id,index=preferred,part=p)){onReady(decode(it))})
    }
}
