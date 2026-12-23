@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
package box.bankai
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.gestures.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.draw.clipToBounds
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
        w.source.contains(".webtoons:") || "webtoon" in tags ->"Webtoon"
        w.type=="manga" || w.source.contains(".mangaplus:") || canonical(w.title) in setOf("one piece","naruto","boruto","bleach","dandadan","berserk","boku no hero academia","kimetsu no yaiba","jujutsu kaisen","spy x family","gachiakuta","chainsaw man","dragon ball","kengan omega")->"Manga"
        else->"Cómic"
    }
}
private fun Work.inGroup(g:String)=g=="Todo" || category(this)==g || (g=="Webtoon" && (source.contains(".webtoons:") || tags.any{it.contains("webtoon",true)}))
private fun Work.readerImage(vm:EngineZero,url:String,part:Part)=ImageRequest.Builder(vm.app).data(url).apply{
    if(part.edition !in listOf("bankai-web","bankai-dex") && source.contains(".inmanga:"))setHeader("Referer","https://inmanga.com/")
    part.headers.orEmpty().forEach{(h,v)->runCatching{setHeader(h,v)}}
}.size(vm.app.resources.displayMetrics.widthPixels.coerceIn(640,1440),4096).build()

@Composable fun Manga(vm:EngineZero){
    val prefs=vm.prefs
    val tried=remember{mutableSetOf<String>()}
    var webDialog by remember{mutableStateOf(false)}
    val webLoader=remember(vm){coil.ImageLoader.Builder(vm.app).okHttpClient(client).build()}
    DisposableEffect(webLoader){onDispose{webLoader.shutdown()}}
    val options=vm.libraries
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
    var loadMessage by remember{mutableStateOf("")}
    var problem by remember{mutableStateOf(false)}
    var retry by remember{mutableIntStateOf(0)}
    var filters by rememberSaveable{mutableStateOf(false)}
    var chapterFilter by rememberSaveable{mutableStateOf("")}
    var horizontal by rememberSaveable{mutableStateOf(prefs.getBoolean("paged",false))}
    val chosen=work
    val active=chapter
    val cached=remember(vm.comics,options,group,q,selected,page){
        val term=canonical(q)
        val pkg=options.firstOrNull{it.name==selected}?.pkg
        if(page>1)emptyList() else vm.comics.filter{it.inGroup(group) && (pkg==null || it.source.startsWith("ext:"+pkg+":")) && (term.isEmpty() || canonical(it.title).contains(term))}
    }
    fun previous(){if(chapter!=null){chapter=null;data=null;if(work?.source=="web"){work=null;detail=null}}else{work=null;detail=null;chapterFilter=""}}
    BackHandler(chosen!=null){previous()}
    LaunchedEffect(options,q,group,selected,page,retry,chosen,active,if(chosen==null)cached.size else 0){
        if(chosen?.source=="web"){
            loading=false;problem=false
            detail=chosen;data=active
            return@LaunchedEffect
        }
        if(options.isEmpty())return@LaunchedEffect
        problem=false;loading=true;loadMessage=""
        try{
            if(chosen==null){
                results=cached
                delay(380)
                if(cached.size>=10 && q.isBlank() && retry==0)return@LaunchedEffect
                val pool=options.filter{selected=="Todas" || it.name==selected}.sortedBy{
                    when(group){
                        "Manhua"->if(it.name in listOf("MangaToon (Limited)","Ragnarok Scanlation","Olympus Scanlation","Webcomics"))0 else 1
                        "Manhwa"->if(it.name in listOf("Olympus Scanlation","Ragnarok Scanlation","MHScans","Webtoons.com"))0 else 1
                        "Webtoon"->if(it.name=="Webtoons.com")0 else 1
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
                    val full=remote?:withTimeout(25000){withContext(Dispatchers.IO){checkNotNull(vm.library(ext,chosen.source)).details(chosen)}}
                    ensureActive();check(safe(full)&&full.parts.isNotEmpty());detail=full
                }else{
                    data=null
                    var webPage=active.webPage
val part=if(active.pages.isNotEmpty() && active.pages.all{it.startsWith("https://")})active else try{withTimeout(30000){withContext(Dispatchers.IO){
                        val p=checkNotNull(vm.library(ext,chosen.source)){"Colección no conectada"}
                        suspend fun pages(ch:Part):Part?{
                        if(ch.pages.isNotEmpty() && ch.pages.all{it.startsWith("https://")})return ch
                        if(ch.pageList.isBlank() || (ch===active && p.id!=chosen.source))return null
                        return try{
                            withTimeoutOrNull(10000){p.pages(ch)}?.takeIf{it.pages.any{url->url.isNotBlank()}}
                        }catch(t:Exception){
                            ensureActive()
                            android.util.Log.w("BankaiReader","Lista de páginas: "+ext.name+" "+t.javaClass.simpleName)
                            null
                        }
                    }
                    pages(active) ?: run{
                        val live=detail?.takeIf{it.id==chosen.id && it.details.isNotBlank()}?:chosen
                        val updated=try{check(live.details.isNotBlank() && p.id==live.source);p.details(live)}catch(t:Exception){
                            ensureActive()
                            val exact=p.list(chosen.title,1).works.filter{safe(it) && canonical(it.title)==canonical(chosen.title)}
                            val hit=exact.firstOrNull{it.id==chosen.id}?:exact.singleOrNull()?:throw t
                            p.details(hit)
                        }
                        check(safe(updated) && updated.source==p.id && (updated.id==chosen.id || canonical(updated.title)==canonical(chosen.title)))
                        val match=updated.parts.firstOrNull{it.id==active.id}
                            ?:updated.parts.singleOrNull{it.season==active.season && active.number!=null && it.number==active.number}
                            ?:updated.parts.singleOrNull{it.season==active.season && canonical(it.title)==canonical(active.title)}
                            ?:error("Capítulo no encontrado")
                        webPage=match.webPage?:webPage
checkNotNull(pages(match))
                    }
                }}
                    }catch(failure:Exception){
                        ensureActive()
                        if(!prefs.getBoolean("universalFallback",true))throw failure
                        val url=listOfNotNull(webPage,active.pageList,validPage(active.pageList,chosen.details))
.firstNotNullOfOrNull{runCatching{checked(it)}.getOrNull()}?:throw failure
                        val rule=prefs.getString("webRule:"+url.host,"").orEmpty()
                        val web=withContext(Dispatchers.IO){UniversalReader.load(url.toString(),rule,android.os.Build.VERSION.SDK_INT>=31)}
                        if(web.pages.isEmpty())throw failure
                        active.copy(pages=web.pages,headers=null,edition="bankai-web")
                    }
                    ensureActive();check(part.pages.isNotEmpty());data=part
                }
            }
         }catch(e:Exception){
            ensureActive()
            if(active!=null && chosen!=null && chosen.source!="web" && prefs.getBoolean("universalFallback",true) && tried.isEmpty()){
                val direct=withTimeoutOrNull(10500){withContext(Dispatchers.IO){runCatching{Hybrid.manga(chosen,active)}.getOrNull()}}
                ensureActive()
                if(direct!=null){data=direct;problem=false;return@LaunchedEffect}
            }
            if(active!=null && chosen!=null && chosen.source!="web" && tried.size<3){
                tried.add(chosen.id)
                val alt=(results+vm.comics).firstOrNull{it.id !in tried && canonical(it.title)==canonical(chosen.title) && safe(it)}
                if(alt!=null){
                    val other=runCatching{withTimeoutOrNull(9500){
                        vm.cloudDetail(alt)?.takeIf{it.parts.isNotEmpty()}?:withContext(Dispatchers.IO){
                            val lib=options.firstOrNull{alt.source.startsWith("ext:"+it.pkg+":")}
                            lib?.let{vm.library(it,alt.source)?.details(alt)}
                        }
                    }}.getOrNull()
                    ensureActive()
                    val same=other?.parts?.singleOrNull{it.season==active.season && (if(active.number!=null)it.number==active.number else canonical(it.title)==canonical(active.title))}
                    if(other!=null && same!=null && safe(other)){
                        work=other;detail=other;chapter=same;data=null;return@LaunchedEffect
                    }
                }
            }
            android.util.Log.w("BankaiReader","Consulta: "+e.javaClass.simpleName+" "+e.stackTrace.firstOrNull{it.className.startsWith("box.bankai")}?.lineNumber)
            loadMessage=when{
                e is TimeoutCancellationException -> "La colección tardó en responder."
                active!=null -> "La colección no entregó páginas para este capítulo."
                else -> "No se pudo abrir esta colección."
            }
            problem=true
        }finally{if(isActive)loading=false}
    }
    Column(Modifier.fillMaxSize()){
        if(chosen==null){
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
            Box(Modifier.weight(1f)){Heading("Biblioteca manga")}
            TextButton({webDialog=true}){Text("Abrir enlace")}
        }
        if(webDialog)WebEntry(vm,{webDialog=false}){book,part->
            webDialog=false;work=book;detail=book;chapter=part;data=part;problem=false;loading=false
        }
            OutlinedTextField(q,{q=it.take(90);page=1},edge.fillMaxWidth(),placeholder={Text("Buscar en todas las colecciones",fontSize=13.sp)},singleLine=true,shape=shape,leadingIcon={Icon(Icons.Rounded.Search,null)},trailingIcon={IconButton({filters=!filters}){Icon(Icons.Rounded.Tune,"Colecciones")}})
            Pills(listOf("Todo","Manga","Manhwa","Manhua","Webtoon","Cómic"),group){group=it;page=1}
            if(filters){
                Pills(listOf("Todas")+options.map{it.name},selected){selected=it;page=1}
            }
            if(loading)LinearProgressIndicator(Modifier.fillMaxWidth())
            val list=remember(results,q,chosen){
                val grouped=results.groupBy{it.source}.values
                val mixed=(0 until (grouped.maxOfOrNull{it.size}?:0)).flatMap{index->grouped.mapNotNull{it.getOrNull(index)}}
                mixed.sortedWith(compareByDescending<Work>{q.isNotBlank()&&canonical(it.title)==canonical(q)}.thenByDescending{prefs.getLong("seen:"+it.id,0)}.thenByDescending{it.reference=="indexed"}).distinctBy{canonical(it.title)}
            }
            if(problem)TextButton({retry++},edge){Text("Sin resultados · Volver a buscar")}
            key(group,q,selected,page){
                LazyVerticalGrid(GridCells.Fixed(3),contentPadding=PaddingValues(14.dp),horizontalArrangement=Arrangement.spacedBy(10.dp),verticalArrangement=Arrangement.spacedBy(18.dp)){
                    tiles(list){book->
                        Column(Modifier.clickable{work=book;retry=0}){
                            Box{
                                Poster(book.asShow(),Modifier.fillMaxWidth().aspectRatio(.67f))
                                Text(if(prefs.contains("read:"+book.id))"Continuar" else category(book),Modifier.align(Alignment.BottomStart).padding(6.dp).background(ink.copy(.92f),CircleShape).padding(8.dp,4.dp),fontSize=10.sp,color=lilac,fontWeight=FontWeight.Bold)
                            }
                            Text(book.title,Modifier.padding(top=6.dp),maxLines=2,fontSize=13.sp,lineHeight=16.sp,fontWeight=FontWeight.SemiBold,overflow=TextOverflow.Ellipsis)
                        }
                    }
                    item(span={androidx.compose.foundation.lazy.grid.GridItemSpan(maxLineSpan)}){
                        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceEvenly){
                            TextButton({page--},enabled=page>1){Text("Anterior")}
                            TextButton({page=1}){Text("Página "+page)}
                            TextButton({page++},enabled=!loading&&list.isNotEmpty()){Text("Siguiente")}
                        }
                    }
                }
            }
        }else{
            Row(edge.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                IconButton({previous()}){Icon(Icons.Rounded.ArrowBack,"Volver al catálogo")}
                Text(active?.title?:chosen.title,Modifier.weight(1f),maxLines=1,overflow=TextOverflow.Ellipsis,fontWeight=FontWeight.Bold)
                if(active!=null)TextButton({horizontal=!horizontal;prefs.edit().putBoolean("paged",horizontal).apply()}){Text(if(horizontal)"Vertical" else "Páginas")}
            }
            if(loading)LinearProgressIndicator(Modifier.fillMaxWidth())
            if(problem)Column(edge){
            Note(loadMessage)
            Row{
                TextButton({retry++}){Text("Reintentar")}
                val alternate=(results+vm.comics).firstOrNull{it.id!=chosen.id && canonical(it.title)==canonical(chosen.title) && safe(it)}
                if(alternate!=null)TextButton({detail=null;chapter=null;data=null;work=alternate;retry=0}){Text("Ver otra edición")}
                else if(active!=null)TextButton({previous()}){Text("Otros capítulos")}
            }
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
                        if(start!=null)Button({tried.clear();chapter=start},Modifier.fillMaxWidth().padding(top=12.dp),shape=shape){Text(if(saved==null)"Empezar a leer" else "Continuar lectura")}
                        if(other.isNotEmpty()){
                            val editions=(results+vm.comics+chosen).filter{canonical(it.title)==canonical(chosen.title)}.distinctBy{it.id}
                            val next=editions[(editions.indexOfFirst{it.id==chosen.id}+1)%editions.size]
                            TextButton({detail=null;work=next;retry=0}){Text("Probar otra edición · "+editions.size+" disponibles")}
                        }
                        if(book.parts.size>12)OutlinedTextField(chapterFilter,{chapterFilter=it.take(60)},Modifier.fillMaxWidth(),shape=shape,placeholder={Text("Ir a un capítulo")},singleLine=true)
                        Text("Capítulos · "+book.parts.size,Modifier.padding(vertical=10.dp),fontWeight=FontWeight.Bold)
                    }
                    items(book.parts.filter{chapterFilter.isBlank()||it.title.contains(chapterFilter,true)}){ch->
                        Row(Modifier.fillMaxWidth().background(slate,shape).clickable{tried.clear();chapter=ch}.padding(16.dp),verticalAlignment=Alignment.CenterVertically){
                            Text(ch.title,Modifier.weight(1f),maxLines=2)
                            Icon(if(saved==ch.id)Icons.Rounded.Bookmark else Icons.Rounded.ChevronRight,null,tint=lilac)
                        }
                    }
                }
            }else if(!loading && !problem)data?.let{part->
                key(part.id,horizontal){
                    val web=chosen.source=="web" || part.edition in listOf("bankai-web","bankai-dex")
                val loader=if(web)webLoader else vm.app.imageLoader
                val k="page:"+chosen.id+":"+part.id
                    val pos=prefs.getInt(k,0).coerceIn(part.pages.indices)
                    val scroll=rememberLazyListState(pos) 
                    val pager=androidx.compose.foundation.pager.rememberPagerState(initialPage=pos){part.pages.size}
                    val current=if(horizontal)pager.currentPage else scroll.firstVisibleItemIndex.coerceAtMost(part.pages.lastIndex)
                    val next=detail?.following(active)
                    LaunchedEffect(current){
                        prefs.edit().putString("read:"+chosen.id,active.id).putLong("seen:"+chosen.id,System.currentTimeMillis()).putInt(k,current).apply()
                        if(vm.canWarm())for(url in part.pages.drop(current+1).take(2)){
                            loader.execute(chosen.readerImage(vm,url,part))
                        }
                    }
                    Row(edge.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                        Text("Página "+(current+1)+" / "+part.pages.size+(if(part.edition=="bankai-dex")" · MangaDex" else ""),Modifier.weight(1f),color=lilac)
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
                                if(fallback && !web)permits.withPermit{
                                    try{
                                        val ext=options.first{chosen.source.startsWith("ext:"+it.pkg+":")}
                                        val p=checkNotNull(vm.library(ext,chosen.source))
                                        local=withContext(Dispatchers.IO){readImageFile(vm.app,p,url)}
                                    }catch(t:Exception){ensureActive();failed=true}
                                }
                            }
                            val model=remember(url,local){chosen.readerImage(vm,url,part).newBuilder().data(local?:url).build()}
                            coil.compose.SubcomposeAsyncImage(model,"Página de lectura",modifier=Modifier.fillMaxWidth().heightIn(min=110.dp),imageLoader=loader,
                                contentScale=if(horizontal)ContentScale.Fit else ContentScale.FillWidth,
                                loading={Box(Modifier.height(160.dp),contentAlignment=Alignment.Center){CircularProgressIndicator()}},
                                error={
                                    if(failed||local!=null)TextButton({refresh++}){Text("Reintentar página")}
                                    else Box(Modifier.height(240.dp),contentAlignment=Alignment.Center){CircularProgressIndicator()}
                                },
                                onError={state->
                                    android.util.Log.w("BankaiReader","Imagen no disponible "+state.result.throwable.javaClass.simpleName+" "+(Regex("""\b[45]\d\d\b""").find(state.result.throwable.message.orEmpty())?.value?:""))
                                    if(web)failed=true else fallback=true
                                },
                                onSuccess={android.util.Log.i("BankaiReader","Imagen cargada")})
                        }
                    }
                    var scale by remember{mutableFloatStateOf(1f)}
                    var offset by remember{mutableStateOf(Offset.Zero)}
                    val transform=rememberTransformableState{factor,pan,_->
                        scale=(scale*factor).coerceIn(1f,4f)
                        offset=if(scale==1f)Offset.Zero else offset+pan
                    }
                    Box(Modifier.fillMaxSize().clipToBounds()
                        .pointerInput(part.id){detectTapGestures(onDoubleTap={
                            scale=if(scale>1f)1f else 2f
                            offset=Offset.Zero
                        })}
                        .transformable(state=transform,canPan={scale>1f})
                        .graphicsLayer{
                            scaleX=scale;scaleY=scale
                            val x=size.width*(scale-1f)/2
                            val y=size.height*(scale-1f)/2
                            translationX=offset.x.coerceIn(-x,x)
                            translationY=offset.y.coerceIn(-y,y)
                        }){
                        if(horizontal)androidx.compose.foundation.pager.HorizontalPager(state=pager,modifier=Modifier.fillMaxSize(),userScrollEnabled=scale==1f,beyondViewportPageCount=1){sheet(part.pages[it])}
                        else LazyColumn(state=scroll,userScrollEnabled=scale==1f){items(part.pages){url->sheet(url)}}
                    }
                }
            }
        }
    }
}
