package box.bankai

import okio.buffer
import okio.gzip
import kotlinx.serialization.Serializable
import kotlinx.serialization.protobuf.ProtoNumber
import kotlinx.serialization.protobuf.ProtoBuf
import android.app.Application
import android.content.pm.PackageManager
import androidx.compose.runtime.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.google.gson.JsonParser
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.*
import okhttp3.Request

@Serializable private data class StoreIndex(@ProtoNumber(3) val key:String="",@ProtoNumber(101) val list:StoreList?=null,@ProtoNumber(102) val remote:String="")
@Serializable private data class StoreList(@ProtoNumber(1) val items:List<StoreItem> = emptyList())
@Serializable private data class StoreItem(@ProtoNumber(1) val name:String="",@ProtoNumber(2) val pkg:String="",@ProtoNumber(3) val files:StoreFiles?=null,@ProtoNumber(8) val sources:List<StoreLang> = emptyList())
@Serializable private data class StoreFiles(@ProtoNumber(1) val apk:String="")
@Serializable private data class StoreLang(@ProtoNumber(3) val language:String="")
internal data class ModuleRow(val name:String,val pkg:String,val url:String,val langs:List<String>,val key:String="")
internal object LocalSources {
    private fun dir(a:Application)=File(a.filesDir,"trusted-readers")
    fun get(a:Application,pkg:String):Extension? {
        if(!pkg.matches(Regex("eu[.]kanade[.]tachiyomi[.]extension[.][a-zA-Z0-9_.]+")))return null
        return runCatching{json.fromJson(File(dir(a),pkg).readText(),Extension::class.java)}.getOrNull()?.takeIf{it.pkg==pkg && !it.anime}
    }
    fun list(a:Application)=dir(a).listFiles().orEmpty().mapNotNull{get(a,it.name)}
    fun set(a:Application,e:Extension,enabled:Boolean){
        dir(a).mkdirs()
        val file=File(dir(a),e.pkg)
        if(enabled)file.writeText(json.toJson(e)) else file.delete()
    }
    fun index(link:String):List<ModuleRow>{
        val base=checked(link)
        if(base.encodedPath.endsWith(".pb")){
            fun bytes(url:String)=mediaClient.newCall(Request.Builder().url(checked(url)).build()).execute().use{r->
                require(r.isSuccessful){"HTTP "+r.code}
                val raw=r.body.source()
                val src=if(raw.request(2) && raw.peek().readShort().toInt()==0x1f8b)raw.gzip().buffer() else raw
                require(!src.request(16000001))
                src.readByteArray()
            }
            val main=ProtoBuf.decodeFromByteArray(StoreIndex.serializer(),bytes(link))
            val list=main.list?:ProtoBuf.decodeFromByteArray(StoreList.serializer(),bytes(main.remote))
            return list.items.mapNotNull{x->
                val langs=x.sources.map{it.language}.distinct()
                val apk=x.files?.apk?:return@mapNotNull null
                if(!x.pkg.matches(Regex("eu[.]kanade[.]tachiyomi[.]extension[.][a-zA-Z0-9_.]+")) || langs.none{it.startsWith("es") || it=="all"})return@mapNotNull null
                runCatching{ModuleRow(x.name,x.pkg,checked(apk).toString(),langs,main.key)}.getOrNull()
            }.distinctBy{it.pkg}.sortedBy{it.name}
        }
        require(base.encodedPath.endsWith(".json"))
        val body=mediaClient.newCall(Request.Builder().url(base).build()).execute().use{require(it.isSuccessful);it.limited()}
        val root=JsonParser.parseString(body)
        val rows=if(root.isJsonArray)root.asJsonArray else root.asJsonObject.getAsJsonObject("extensionList").getAsJsonArray("extensions")
        return rows.mapNotNull{raw->runCatching{
            val x=raw.asJsonObject
            val pkg=(x.get("pkg")?:x.get("packageName")).asString
            require(pkg.matches(Regex("eu[.]kanade[.]tachiyomi[.]extension[.][a-zA-Z0-9_.]+")))
            val langs=x.getAsJsonArray("sources")?.mapNotNull{val src=it.asJsonObject;(src.get("lang")?:src.get("language"))?.asString}.orEmpty()+listOfNotNull(x.get("lang")?.asString)
            require(langs.any{it.startsWith("es") || it in listOf("all","mul")})
            val path=x.getAsJsonObject("resources")?.get("apkUrl")?.asString?:"apk/"+x.get("apk").asString
            val url=checked(requireNotNull(base.resolve(path)).toString())
            ModuleRow(x.get("name").asString.substringAfter(": ").take(65),pkg,url.toString(),langs.distinct())
        }.getOrNull()}.distinctBy{it.pkg}.sortedBy{it.name}
    }
    @Suppress("DEPRECATION")
    fun download(a:Application,row:ModuleRow):Pair<Extension,String>{
        val tmp=File.createTempFile("reader",".apk",a.cacheDir)
        try{
            mediaClient.newCall(Request.Builder().url(checked(row.url)).build()).execute().use{res->
                require(res.isSuccessful)
                val source=res.body.source()
                require(!source.request(8000001))
                tmp.writeBytes(source.readByteArray())
            }
            val info=requireNotNull(a.packageManager.getPackageArchiveInfo(tmp.path,PackageManager.GET_META_DATA or PackageManager.GET_SIGNATURES))
            require(info.packageName==row.pkg)
            val meta=requireNotNull(info.applicationInfo?.metaData)
            val entry=meta.getString("tachiyomi.extension.class")?:meta.getString("tachiyomi.extension.factory")?:error("Fuente incompatible")
            fun digest(bytes:ByteArray)=MessageDigest.getInstance("SHA-256").digest(bytes).toHexString()
            val cert=digest(requireNotNull(info.signatures?.singleOrNull()).toByteArray())
            require(row.key.isBlank() || cert.equals(row.key.replace(":",""),true)){"Firma diferente"}
            val e=Extension(row.pkg,row.name,false,row.langs,row.url,"",digest(tmp.readBytes()),entry,"MIXED")
            val dest=File(a.filesDir,"modules/"+e.digest)
            dest.parentFile?.mkdirs()
            check(tmp.renameTo(dest))
            return e to cert
        }finally{tmp.delete()}
    }
}

@Composable
internal fun Repositories(vm:EngineZero,close:()->Unit){
    val prefs=vm.prefs
    var url by remember{mutableStateOf(prefs.getString("readerIndex","").orEmpty())}
    var rows by remember{mutableStateOf(emptyList<ModuleRow>())}
    var q by remember{mutableStateOf("")}
    var status by remember{mutableStateOf("")}
    var busy by remember{mutableStateOf(false)}
    var trust by remember{mutableStateOf<Pair<Extension,String>?>(null)}
    val scope=rememberCoroutineScope()
    fun update(e:Extension,add:Boolean){
        LocalSources.set(vm.app,e,add)
        vm.libraries=LocalSources.list(vm.app)
        vm.forgetReader(e)
    }
    fun load(){
        busy=true;status=""
        scope.launch{
            try{
                val entries=withContext(Dispatchers.IO){LocalSources.index(url.trim())}
                ensureActive()
                rows=entries
                prefs.edit().putString("readerIndex",url.trim()).apply()
                status="Fuentes disponibles · "+rows.size
            }catch(ex:Exception){ensureActive();status="No se pudo leer el índice HTTPS. ${ex.javaClass.simpleName}"}
            finally{busy=false}
        }
    }
    LaunchedEffect(Unit){if(url.isNotBlank())load()}
    AlertDialog(onDismissRequest=close,containerColor=slate,title={Text("Extensiones")},text={
        Column{
            OutlinedTextField(url,{url=it;rows=emptyList()},enabled=!busy,label={Text("URL de index.pb o JSON")},singleLine=true)
            Row{
                TextButton({load()},enabled=!busy && url.isNotBlank()){Text("Cargar")}
                TextButton({prefs.edit().remove("readerIndex").apply();url="";rows=emptyList();status=""},enabled=!busy){Text("Quitar índice")}
            }
            if(busy)LinearProgressIndicator()
            Note(status)
            OutlinedTextField(q,{q=it},placeholder={Text("Filtrar fuentes")},singleLine=true)
            LazyColumn(Modifier.heightIn(max=310.dp)){
                items(vm.libraries){e->TextButton({update(e,false)}){Text("Desactivar · "+e.name)}}
                items(rows.filter{it.name.contains(q,true) && vm.libraries.none{e->e.pkg==it.pkg}}){row->
                    TextButton(enabled=!busy,onClick={
                        busy=true
                        scope.launch{
                            try{trust=withContext(Dispatchers.IO){LocalSources.download(vm.app,row)}}
                            catch(ex:Exception){ensureActive();status="Extensión incompatible o descarga fallida. ${ex.javaClass.simpleName}"}
                            finally{busy=false}
                        }
                    }){Text("+  "+row.name)}
                }
            }
        }
    },confirmButton={TextButton(close){Text("Listo")}})
    trust?.let{(e,cert)->
        AlertDialog(onDismissRequest={trust=null},title={Text("¿Confiar en "+e.name+"?")},text={Text("Esta extensión ejecutará código con los permisos de la app. Verifica el origen y la firma antes de activarla.\n"+checked(e.url).host+"\n"+e.pkg+"\nSHA-256\n"+cert)},
        confirmButton={TextButton({update(e,true);trust=null}){Text("Confiar y activar")}},dismissButton={TextButton({trust=null}){Text("Cancelar")}})
    }
}
