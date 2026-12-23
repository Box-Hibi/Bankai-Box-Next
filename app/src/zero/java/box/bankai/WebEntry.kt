package box.bankai

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.*

@Composable
internal fun WebEntry(vm:EngineZero,close:()->Unit,open:(Work,Part)->Unit){
    var link by remember{mutableStateOf("")}
    var rule by remember{mutableStateOf("")}
    var busy by remember{mutableStateOf(false)}
    var message by remember{mutableStateOf("")}
    val scope=rememberCoroutineScope()
    val host=remember(link){runCatching{checked(link.trim()).host}.getOrNull()}
    LaunchedEffect(host){rule=host?.let{vm.prefs.getString("webRule:$it","")}.orEmpty()}
    AlertDialog(onDismissRequest=close,containerColor=slate,title={Text("Leer desde la web")},
        text={Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(12.dp)){
            Note("Pega el enlace HTTPS de un capítulo público. No se ejecutan scripts ni se usa tu sesión del navegador.")
            OutlinedTextField(link,{link=it.take(4096);message=""},enabled=!busy,label={Text("Enlace del capítulo")},maxLines=3)
            OutlinedTextField(rule,{rule=it.take(120);message=""},enabled=!busy,label={Text("Selector CSS opcional")},singleLine=true,placeholder={Text(".chapter-content")})
            Text("Si lo dejas vacío, se detecta automáticamente. El selector se recuerda por sitio.",fontSize=12.sp)
            if(busy)LinearProgressIndicator(Modifier.fillMaxWidth())
            if(message.isNotEmpty())Text(message,color=mint)
        }},
        confirmButton={TextButton(enabled=host!=null && !busy,onClick={
            busy=true
            scope.launch{
                try{
                    val url=link.trim()
                    val result=withContext(Dispatchers.IO){UniversalReader.load(url,rule,android.os.Build.VERSION.SDK_INT>=31)}
                    ensureActive()
                    if(result.pages.isEmpty()){message="Sin imágenes de lectura. Revisa el enlace o cambia el selector.";return@launch}
                    val id=hash("web|"+url)
                    val part=Part(id,result.title,pages=result.pages,pageList=url)
                    val book=Work(id,result.title,"manga","web",result.pages.first(),"","",emptyList(),listOf(part))
                    vm.prefs.edit().putString("webRule:$host",rule.trim()).apply()
                    open(book,part)
                }catch(c:CancellationException){throw c}
                catch(_:org.jsoup.select.Selector.SelectorParseException){message="Revisa la sintaxis del selector."}
                catch(e:Exception){
                    val status=e.message?.takeIf{it.matches(Regex("HTTP [0-9]{3}"))}
                    android.util.Log.w("BankaiReader","Enlace web "+e.javaClass.simpleName+" "+status.orEmpty())
                    message=when(e){
                        is java.net.UnknownHostException->"No se pudo resolver el dominio."
                        is java.io.InterruptedIOException->"El sitio tardó demasiado en responder."
                        is javax.net.ssl.SSLException->"No se pudo validar la conexión HTTPS."
                        else->status?.let{"El sitio respondió con $it."}?:"Comprueba la dirección y el selector del capítulo."
                    }
                }
                finally{busy=false}
            }
        }){Text("Abrir capítulo")}},
        dismissButton={TextButton(close){Text("Cancelar")}})
}
