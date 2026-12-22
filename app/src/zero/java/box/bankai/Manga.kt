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
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import coil.imageLoader
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import kotlinx.coroutines.*

private fun category(w:Work):String{
    val tags=w.tags.joinToString(" ").lowercase()
    return when{
        w.type=="manhua" || "manhua" in tags || w.author=="iCiyuan" || canonical(w.title) in setOf("soy el gran inmortal","evolucion infinita reencarnado como un arbol") ->"Manhua"
        w.type=="manhwa" || "manhwa" in tags ->"Manhwa"
        w.type=="novel" || "novela ligera" in tags || "light novel" in tags ->"Novelas"
        w.type=="manga" || w.source.contains(".mangaplus:") || canonical(w.title) in setOf("one piece","naruto","boruto","bleach","dandadan","berserk","boku no hero academia","kimetsu no yaiba","jujutsu kaisen","spy x family","gachiakuta","chainsaw man","dragon ball","kengan omega")->"Manga"
        else->"Cómic"
    }
}
private fun Work.inGroup(g:String)=category(this).let{it!="Cómic" && (g=="Todo" || it==g)}
private fun Work.readerImage(vm:EngineZero,url:String,part:Part)=ImageRequest.Builder(vm.app).data(url).apply{
    if(source.contains(".inmanga:"))setHeader("Referer","https://inmanga.com/")
    part.headers.orEmpty().forEach{(h,v)->runCatching{setHeader(h,v)}}
}.size(vm.app.resources.displayMetrics.widthPixels.coerceIn(640,1440),4096).build()

@Composable fun Manga(vm:EngineZero){
    val prefs=vm.prefs
    val options=vm.libraries
    val shelf=remember{vm.app.getSharedPreferences("bookmarks",0)}
    var savedBooks by remember{mutableStateOf(shelf.all.values.mapNotNull{runCatching{json.fromJson(it as String,Work::class.java)}.getOrNull()})}
    var q by rememberSaveable{mutableStateOf("")}
    var group by rememberSaveable{mutableStateOf("Todo")}
    var selected by rememberSaveable{mutableStateOf("Todas")}
    var page by rememberSaveable{mutableIntStateOf(1)}
    var results by remember{mutableStateOf(emptyList<Work>())}
    var work by remember{mutableStateOf<Work?>(null)}
    var detail by remember{mutableStateOf<Work?>(null)}
    var chapter by remember{mutableStateOf<Part?>(null)}
    var data by remember{mutableStateOf<Part?>(null)}
    var loading by remember{mutableStateOf(false)}
    var problem by remember{mutableStateOf(false)}
    var retry by remember{mutableIntStateOf(0)}
    var filters by rememberSaveable{mutableStateOf(false)}
    var chapterFilter by rememberSaveable{mutableStateOf("")}
    var horizontal by rememberSaveable{mutableStateOf(prefs.getBoolean("paged",false))}
    var requested by remember{mutableStateOf(vm.resumeBook)}
    LaunchedEffect(vm.resumeBook){
        val target=vm.resumeBook?:return@LaunchedEffect
        requested=target
        group="Todo";selected="Todas";page=1;q=target.title.take(90)
        vm.resumeBook=null
    }
    LaunchedEffect(results,vm.comics,requested,q){
        val target=requested?:return@LaunchedEffect
        if(q!=target.title.take(90))return@LaunchedEffect
        val match=(results+vm.comics).firstOrNull{it.id==target.id}?:return@LaunchedEffect
        if(work==null)work=match
    }
    val chosen=work
    val active=chapter
    val activity=androidx.compose.ui.platform.LocalContext.current as? android.app.Activity
    DisposableEffect(vm.immersive,activity){
        val bars=activity?.let{androidx.core.view.WindowCompat.getInsetsController(it.window,it.window.decorView)}
        val types=androidx.core.view.WindowInsetsCompat.Type.systemBars()
        if(vm.immersive){
            bars?.systemBarsBehavior=androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            bars?.hide(types)
        }
        onDispose{if(vm.immersive || active!=null)bars?.show(types)}
    }
    DisposableEffect(Unit){onDispose{vm.immersive=false}}
    var official by remember(chosen,active){mutableStateOf<String?>(null)}
    val cached=remember(vm.comics,options,group,q,selected,page){
        val term=canonical(q)
        val pkg=options.firstOrNull{it.name==selected}?.pkg
        if(page>1)emptyList() else vm.comics.filter{it.inGroup(group) && (pkg==null || it.source.startsWith("ext:"+pkg+":")) && (term.isEmpty() || canonical(it.title).contains(term))}
    }
    fun previous(){requested=null;if(chapter!=null){chapter=null;data=null}else{work=null;detail=null;chapterFilter=""}}
    BackHandler(chosen!=null){if(vm.immersive)vm.immersive=false else previous()}
    LaunchedEffect(options,q,group,selected,page,retry,chosen,active,if(chosen==null)cached.size else 0){
        if(options.isEmpty())return@LaunchedEffect
        problem=false;loading=true
        try{
            if(chosen==null){
                if(group=="Guardados"){
                    results=savedBooks.filter{w->safe(w)&&options.any{w.source.startsWith("ext:"+it.pkg+":")}&&canonical(w.title).contains(canonical(q))}
                    return@LaunchedEffect
                }
                results=cached
                delay(380)
                if(cached.size>=10 && q.isBlank() && retry==0)return@LaunchedEffect
                val pool=options.filter{selected=="Todas" || it.name==selected}.sortedBy{
                    when(group){
                        "Manhua"->if(it.name in listOf("MangaToon (Limited)","Ragnarok Scanlation","Olympus Scanlation"))0 else 1
                        "Manhwa"->if(it.name in listOf("Olympus Scanlation","Ragnarok Scanlation","MHScans"))0 else 1
                        else->0
                    }
                }
                val slots=Semaphore(2)
                coroutineScope{
                    for(ext in pool.take(if(q.isBlank())4 else 8))launch{
                        val incoming=slots.withPermit{
                            try{
                                val p=vm.library(ext)?:return@launch
                                withTimeout(12500){withContext(Dispatchers.IO){p.list(q.trim(),page).works.filter{safe(it)&&it.inGroup(group)}}}
                            }catch(e:Exception){ensureActive();emptyList()}
                        }
                        ensureActive()
                        results=(results+incoming).distinctBy{it.id}
                    }
                }
                problem=results.isEmpty()
            }else{
                val ext=options.first{chosen.source.startsWith("ext:"+it.pkg+":")}
                if(active==null){
                    detail=null
                    val remote=if(retry==0 && chosen.reference=="indexed")withTimeoutOrNull(5000){vm.cloudDetail(chosen)} else null
                    val full=remote?:withTimeout(25000){withContext(Dispatchers.IO){checkNotNull(vm.library(ext)).details(chosen)}}
                    ensureActive();check(safe(full)&&full.parts.isNotEmpty());detail=full
                    val target=requested
                    if(target?.id==chosen.id){
                        requested=null
                        chapter=full.parts.firstOrNull{it.id==target.chapter}
                    }
                }else{
                    data=null
                    val pageLink=publisherPage(chosen,active)
                    if(pageLink!=null && chosen.source.contains(".mangaplus:")){
                        official=pageLink
                        vm.noteReading(chosen,active)
                        return@LaunchedEffect
                    }
                    val part=withTimeout(36000){withContext(Dispatchers.IO){
                        val p=checkNotNull(vm.library(ext))
                        try{p.pages(active)}catch(t:Exception){
                            ensureActive()
                            val updated=p.details(chosen)
                            check(safe(updated))
                            p.pages(updated.parts.first{it.id==active.id || (active.number!=null && active.number==it.number)})
                        }
                    }}
                    ensureActive();check(part.pages.isNotEmpty());data=part
                }
            }
        }catch(e:Exception){ensureActive();problem=true}finally{if(isActive)loading=false}
    }
    Column(Modifier.fillMaxSize()){
        if(chosen==null){
            Heading("Biblioteca manga")
            OutlinedTextField(q,{requested=null;q=it.take(90);page=1},edge.fillMaxWidth(),placeholder={Text("Buscar en todas las colecciones",fontSize=13.sp)},singleLine=true,shape=shape,leadingIcon={Icon(Icons.Rounded.Search,null)},trailingIcon={IconButton({filters=!filters}){Icon(Icons.Rounded.Tune,"Colecciones")}})
            Pills(listOf("Todo","Manga","Manhwa","Manhua","Guardados","Novelas"),group){group=it;page=1}
            if(filters){
                Pills(listOf("Todas")+options.map{it.name},selected){selected=it;page=1}
            }
            if(group=="Novelas")NovelShelf(vm)
            if(loading)LinearProgressIndicator(Modifier.fillMaxWidth())
            val list=remember(results,q,chosen){
                val grouped=results.groupBy{it.source}.values
                val mixed=(0 until (grouped.maxOfOrNull{it.size}?:0)).flatMap{index->grouped.mapNotNull{it.getOrNull(index)}}
                mixed.sortedWith(compareByDescending<Work>{q.isNotBlank()&&canonical(it.title)==canonical(q)}.thenByDescending{prefs.getLong("seen:"+it.id,0)}.thenByDescending{it.reference=="indexed"}.thenByDescending{it.source.contains(".mangaplus:")}).distinctBy{canonical(it.title)}
            }
            if(group=="Guardados" && results.isEmpty())Text("Usa el corazón en una ficha para guardarla aquí.",edge,color=muted)
            if(problem)TextButton({retry++},edge){Text("Sin resultados · Volver a buscar")}
            key(group,q,selected,page){
                LazyVerticalGrid(GridCells.Fixed(3),contentPadding=PaddingValues(14.dp),horizontalArrangement=Arrangement.spacedBy(10.dp),verticalArrangement=Arrangement.spacedBy(18.dp)){
                    tiles(list){book->
                        Column(Modifier.clickable{requested=null;work=book;retry=0}){
                            Box{
                                Poster(book.asShow(),Modifier.fillMaxWidth().aspectRatio(.67f))
                                Text(if(prefs.contains("read:"+book.id))"Continuar" else category(book),Modifier.align(Alignment.BottomStart).padding(6.dp).background(ink.copy(.92f),CircleShape).padding(8.dp,4.dp),fontSize=10.sp,color=lilac,fontWeight=FontWeight.Bold)
                            }
                            Text(book.title,Modifier.padding(top=6.dp),maxLines=2,fontSize=13.sp,lineHeight=16.sp,fontWeight=FontWeight.SemiBold,overflow=TextOverflow.Ellipsis)
                        }
                    }
                    if(group!="Guardados")item(span={androidx.compose.foundation.lazy.grid.GridItemSpan(maxLineSpan)}){
                        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceEvenly){
                            TextButton({page--},enabled=page>1){Text("Anterior")}
                            TextButton({page=1}){Text("Página "+page)}
                            TextButton({page++},enabled=!loading&&list.isNotEmpty()){Text("Siguiente")}
                        }
                    }
                }
            }
        }else{
            if(!vm.immersive)Row(edge.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                IconButton({previous()}){Icon(Icons.Rounded.ArrowBack,"Volver al catálogo")}
                Text(active?.title?:chosen.title,Modifier.weight(1f),maxLines=1,overflow=TextOverflow.Ellipsis,fontWeight=FontWeight.Bold)
                if(active==null){
                    val pinned=savedBooks.any{it.id==chosen.id}
                    IconButton({
                        if(pinned){shelf.edit().remove(chosen.id).apply();savedBooks=savedBooks.filterNot{it.id==chosen.id}}
                        else{val card=chosen.copy(parts=emptyList());shelf.edit().putString(card.id,json.toJson(card)).apply();savedBooks=listOf(card)+savedBooks}
                    }){Icon(if(pinned)Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,if(pinned)"Quitar de guardados" else "Guardar lectura",tint=mint)}
                }else TextButton({vm.immersive=true}){Text("Pantalla completa")}
                if(active!=null && official==null)TextButton({horizontal=!horizontal;prefs.edit().putBoolean("paged",horizontal).apply()}){Text(if(horizontal)"Vertical" else "Páginas")}
            }
            if(loading)LinearProgressIndicator(Modifier.fillMaxWidth())
            if(problem && official==null)TextButton({retry++},edge){Text("No se pudo cargar · Reintentar")}
            if(!vm.immersive && active!=null && official==null)publisherPage(chosen,active)?.let{link->
                TextButton({official=link},edge){Text("Abrir visor oficial")}
            }
            if(active==null){
                val book=detail?:chosen
                val saved=prefs.getString("read:"+book.id,null)?.takeIf{key->book.parts.any{it.id==key}}
                val other=(results+vm.comics).filter{canonical(it.title)==canonical(chosen.title)&&it.id!=chosen.id}.distinctBy{it.id}
                LazyColumn(contentPadding=PaddingValues(16.dp),verticalArrangement=Arrangement.spacedBy(10.dp)){
                    item{
                        Row(horizontalArrangement=Arrangement.spacedBy(14.dp)){
                            Poster(book.asShow(),Modifier.size(109.dp,160.dp))
                            Column(Modifier.weight(1f)){
                                Text(category(book).uppercase(),color=lilac,fontSize=12.sp,fontWeight=FontWeight.Bold)
                                Text(book.title,fontWeight=FontWeight.Black,fontSize=20.sp,maxLines=3,overflow=TextOverflow.Ellipsis)
                                Note(book.author.orEmpty())
                                Note(book.summary.take(110))
                            }
                        }
                        val start=book.parts.firstOrNull{it.id==saved}?:book.parts.firstOrNull()
                        if(start!=null)Button({chapter=start},Modifier.fillMaxWidth().padding(top=12.dp),shape=shape){Text(if(saved==null)"Empezar a leer" else "Continuar lectura")}
                        if(other.isNotEmpty()){
                            val editions=(results+vm.comics+chosen).filter{canonical(it.title)==canonical(chosen.title)}.distinctBy{it.id}
                            val next=editions[(editions.indexOfFirst{it.id==chosen.id}+1)%editions.size]
                            TextButton({detail=null;work=next;retry=0}){Text("Probar otra edición · "+editions.size+" disponibles")}
                        }
                        if(book.parts.size>12)OutlinedTextField(chapterFilter,{chapterFilter=it.take(60)},Modifier.fillMaxWidth(),shape=shape,placeholder={Text("Ir a un capítulo")},singleLine=true)
                        Text("Capítulos · "+book.parts.size,Modifier.padding(vertical=10.dp),fontWeight=FontWeight.Bold)
                    }
                    items(book.parts.filter{chapterFilter.isBlank()||it.title.contains(chapterFilter,true)}){ch->
                        Row(Modifier.fillMaxWidth().background(slate,shape).clickable{chapter=ch}.padding(16.dp),verticalAlignment=Alignment.CenterVertically){
                            Text(ch.title,Modifier.weight(1f),maxLines=2)
                            Icon(if(saved==ch.id)Icons.Rounded.Bookmark else Icons.Rounded.ChevronRight,null,tint=lilac)
                        }
                    }
                }
            }else if(official!=null){
                val next=detail?.following(active)
                PublisherViewer(official.orEmpty(),!vm.immersive,if(next==null)null else ({chapter=next}))
            }else if(!loading && !problem)data?.let{part->
                key(part.id,horizontal){
                    val k="page:"+chosen.id+":"+part.id
                    val pos=prefs.getInt(k,0).coerceIn(part.pages.indices)
                    val scroll=rememberLazyListState(pos) 
                    val pager=androidx.compose.foundation.pager.rememberPagerState(initialPage=pos){part.pages.size}
                    val current=if(horizontal)pager.currentPage else scroll.firstVisibleItemIndex.coerceAtMost(part.pages.lastIndex)
                    val next=detail?.following(active)
                    LaunchedEffect(current){
                        vm.noteReading(chosen,active,current,part.pages.size)
                        if(vm.canWarm())for(url in part.pages.drop(current+1).take(2)){
                            vm.app.imageLoader.execute(chosen.readerImage(vm,url,part))
                        }
                    }
                    if(!vm.immersive)Row(edge.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                        Text("Página "+(current+1)+" / "+part.pages.size,Modifier.weight(1f),color=lilac)
                        if(next!=null)TextButton({data=null;chapter=next}){Text("Siguiente capítulo")}
                    }
                    val permits=remember{Semaphore(2)}
                    @Composable fun sheet(url:String){
                        var refresh by remember(url){mutableIntStateOf(0)}
                        key(refresh){
                            var local by remember(url){mutableStateOf<java.io.File?>(null)}
                            var fallback by remember(url){mutableStateOf(false)}
                            var failed by remember(url){mutableStateOf(false)}
                            LaunchedEffect(url,fallback){
                                if(fallback)permits.withPermit{
                                    try{
                                        val ext=options.first{chosen.source.startsWith("ext:"+it.pkg+":")}
                                        val p=checkNotNull(vm.library(ext))
                                        local=withContext(Dispatchers.IO){readImageFile(vm.app,p,url)}
                                    }catch(t:Exception){ensureActive();failed=true}
                                }
                            }
                            val model=remember(url,local){chosen.readerImage(vm,url,part).newBuilder().data(local?:url).build()}
                            coil.compose.SubcomposeAsyncImage(model,"Página de lectura",Modifier.fillMaxWidth().heightIn(min=110.dp),
                                contentScale=if(horizontal)ContentScale.Fit else ContentScale.FillWidth,
                                loading={Box(Modifier.height(160.dp),contentAlignment=Alignment.Center){CircularProgressIndicator()}},
                                error={
                                    if(failed||local!=null)TextButton({refresh++}){Text("Reintentar página")}
                                    else Box(Modifier.height(240.dp),contentAlignment=Alignment.Center){CircularProgressIndicator()}
                                },
                                onError={state->
                                    android.util.Log.w("BankaiReader","Imagen no disponible "+state.result.throwable.javaClass.simpleName+" "+(Regex("""\b[45]\d\d\b""").find(state.result.throwable.message.orEmpty())?.value?:""))
                                    fallback=true
                                },
                                onSuccess={android.util.Log.i("BankaiReader","Imagen cargada")})
                        }
                    }
                    if(horizontal)androidx.compose.foundation.pager.HorizontalPager(state=pager,modifier=Modifier.fillMaxSize()){sheet(part.pages[it])}
                    else LazyColumn(state=scroll){items(part.pages){url->sheet(url)}}
                }
            }
        }
    }
}

@Composable private fun NovelShelf(vm:EngineZero){
    val root=remember{java.io.File(vm.app.filesDir,"novelas")}
    var names by remember{mutableStateOf(root.list().orEmpty().sorted())}
    var selected by remember{mutableStateOf<String?>(null)}
    val scope=rememberCoroutineScope()
    val pick=androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenDocument()){uri->
        if(uri!=null)scope.launch{
            val file=withContext(Dispatchers.IO){runCatching{
                val cr=vm.app.contentResolver
                val name=cr.query(uri,arrayOf(android.provider.OpenableColumns.DISPLAY_NAME),null,null,null)?.use{if(it.moveToFirst())it.getString(0) else null}
                val title=name.orEmpty().substringBeforeLast(".").replace("/"," ").trim().take(70).ifBlank{"Novela"}
                val content=checkNotNull(cr.openInputStream(uri)).bufferedReader().use{reader->
                    val out=StringBuilder()
                    val buf=CharArray(8192)
                    while(true){val count=reader.read(buf);if(count<0)break;out.append(buf,0,count);check(out.length<=3000000)}
                    out.toString()
                }
                check(content.isNotBlank() && '\u0000' !in content)
                root.mkdirs()
                val target=java.io.File(root,title+" - "+hash(content).take(8)+".txt")
                target.writeText(content)
                target.name
            }.getOrNull()}
            if(file==null)vm.issue="Usa un TXT de hasta 3 millones de caracteres."
            else{names=(names+file).distinct();selected=file}
        }
    }
    TextButton({pick.launch(arrayOf("text/plain"))},edge){Text("Importar novela · TXT")}
    LazyRow{items(names){name->TextButton({selected=name}){Text(name.dropLast(15))}}}
    val name=selected?:return
    androidx.compose.ui.window.Dialog(onDismissRequest={selected=null},properties=androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth=false)){
        val paras by produceState(emptyList<String>(),name){
            value=withContext(Dispatchers.IO){runCatching{java.io.File(root,name).readLines().filter{it.isNotBlank()}.flatMap{it.chunked(1400)}}.getOrDefault(emptyList())}
        }
        val list=rememberLazyListState(vm.prefs.getInt("novel:"+name,0))
        DisposableEffect(name){onDispose{vm.prefs.edit().putInt("novel:"+name,list.firstVisibleItemIndex).apply()}}
        LazyColumn(Modifier.fillMaxSize().background(ink).safeDrawingPadding(),state=list,contentPadding=PaddingValues(22.dp),verticalArrangement=Arrangement.spacedBy(14.dp)){
            item{TextButton({selected=null}){Text("Cerrar · "+name.dropLast(15))}}
            items(paras){Text(it,color=Color.White,fontSize=18.sp,lineHeight=30.sp)}
        }
    }
}
