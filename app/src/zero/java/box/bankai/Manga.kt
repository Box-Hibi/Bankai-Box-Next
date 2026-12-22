package box.bankai
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as tiles
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import kotlinx.coroutines.*

@Composable fun Manga(vm:EngineZero){
    val prefs=vm.prefs
    val options=vm.libraries
    var selected by rememberSaveable{mutableStateOf(prefs.getString("book","").orEmpty())}
    val source=options.firstOrNull{it.name==selected}?:options.firstOrNull()
    var q by rememberSaveable{mutableStateOf("")}
    var page by rememberSaveable{mutableIntStateOf(1)}
    var results by remember{mutableStateOf(emptyList<Work>())}
    var work by remember{mutableStateOf<Work?>(null)}
    var detail by remember{mutableStateOf<Work?>(null)}
    var chapter by remember{mutableStateOf<Part?>(null)}
    var data by remember{mutableStateOf<Part?>(null)}
    var loading by remember{mutableStateOf(false)}
    var problem by remember{mutableStateOf(false)}
    var retry by remember{mutableIntStateOf(0)}
    fun previous(){if(chapter!=null){chapter=null;data=null}else{work=null;detail=null}}
    BackHandler(work!=null){previous()}
    LaunchedEffect(source,q,page,work,chapter,retry){
        val ext=source?:return@LaunchedEffect
        val w=work
        val c=chapter
        problem=false;loading=true
        if(w==null)results=emptyList() else if(c==null)detail=null else data=null
        try{
            if(w==null)delay(430)
            val p=vm.library(ext)?:error("Fuente")
            withTimeout(32000){
                if(w==null){
                    val list=withContext(Dispatchers.IO){p.list(q.trim(),page).works.filter(::safe)}
                    ensureActive();results=list
                }else if(c==null){
                    val full=withContext(Dispatchers.IO){p.details(w)}
                    ensureActive();check(safe(full));detail=full
                }else{
                    val part=withContext(Dispatchers.IO){p.pages(c)}
                    ensureActive();check(part.pages.isNotEmpty());data=part
                }
            }
        }catch(e:Exception){ensureActive();problem=true}finally{if(isActive)loading=false}
    }
    Column(Modifier.fillMaxSize()){
        if(work==null){
            Heading("Biblioteca manga")
            Pills(options.map{it.name},source?.name.orEmpty()){selected=it;prefs.edit().putString("book",it).apply();page=1;q=""}
            OutlinedTextField(q,{q=it.take(90);page=1},edge.fillMaxWidth(),placeholder={Text("Buscar manga")},singleLine=true,shape=shape)
            Row(edge.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){
                TextButton({page--},enabled=page>1){Text("Anterior")}
                TextButton({page=1},enabled=page>1){Text("Página "+page)}
                TextButton({page++},enabled=results.isNotEmpty()&&!loading){Text("Siguiente")}
            }
        }else Row(edge.fillMaxWidth()){
            TextButton({previous()}){Text("Volver")}
            Text(chapter?.title?:work!!.title,Modifier.weight(1f).padding(12.dp),maxLines=2)
        }
        if(loading)LinearProgressIndicator(Modifier.fillMaxWidth())
        if(problem)TextButton({retry++},edge){Text("Fuente sin respuesta · Reintentar")}
        else if(!loading && source!=null){
            if(work==null){
                if(results.isEmpty())Text("Sin resultados. Prueba otra fuente.",edge)
                key(source,q,page){
                    LazyVerticalGrid(GridCells.Adaptive(135.dp),contentPadding=PaddingValues(16.dp),horizontalArrangement=Arrangement.spacedBy(14.dp),verticalArrangement=Arrangement.spacedBy(16.dp)){
                        tiles(results){book->
                            Column(Modifier.clickable{work=book}){
                                Poster(book.asShow(),Modifier.fillMaxWidth().aspectRatio(.72f))
                                Text(book.title,maxLines=2)
                            }
                        }
                    }
                }
            }else if(chapter==null){
                detail?.let{book->
                    val saved=prefs.getString("read:"+book.id,"")
                    LazyColumn(contentPadding=PaddingValues(16.dp)){
                        item{Note(book.summary.take(480));Text("Capítulos · "+book.parts.size,Modifier.padding(vertical=12.dp))}
                        book.parts.firstOrNull{it.id==saved}?.let{last->item{Button({chapter=last}){Text("Continuar · "+last.title)}}}
                        items(book.parts){ch->TextButton({chapter=ch},Modifier.fillMaxWidth()){Text(ch.title)}}
                    }
                }
            }else data?.let{part->
                val bookId=work?.id?:return@let
                val k="page:"+bookId+":"+part.id
                val scroll=rememberLazyListState(prefs.getInt(k,0).coerceIn(part.pages.indices))
                LaunchedEffect(scroll){snapshotFlow{scroll.firstVisibleItemIndex}.collect{prefs.edit().putString("read:"+bookId,part.id).putInt(k,it).apply()}}
                Text("Página "+(scroll.firstVisibleItemIndex+1)+" de "+part.pages.size,edge)
                LazyColumn(state=scroll){
                    items(part.pages){url->
                        val model=remember(url){ImageRequest.Builder(vm.app).data(url).apply{part.headers.orEmpty().forEach{(h,v)->runCatching{addHeader(h,v)}}}.build()}
                        AsyncImage(model,"Página",Modifier.fillMaxWidth().heightIn(min=100.dp),contentScale=ContentScale.FillWidth,error=androidx.compose.ui.res.painterResource(R.drawable.logo))
                    }
                }
            }
        }
    }
}
