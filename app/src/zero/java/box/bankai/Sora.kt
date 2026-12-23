package box.bankai

import android.os.Bundle
import androidx.compose.foundation.pager.*
import androidx.compose.ui.platform.LocalConfiguration
import androidx.activity.*
import androidx.activity.compose.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.shape.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import coil.compose.AsyncImage
import kotlinx.coroutines.delay

val mint=Color(0xffff795f)
val ink=Color(0xff0f0e15)
val slate=Color(0xff201f2b)
val muted=Color(0xffbdbbc9)
val lilac=Color(0xffc4a5ff)
val shape=RoundedCornerShape(16.dp)
val edge=Modifier.padding(horizontal=18.dp)

class MainActivity:ComponentActivity(){
    val engine by viewModels<EngineZero>()
    override fun onCreate(state:Bundle?){
        super.onCreate(state)
        enableEdgeToEdge(statusBarStyle=SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),navigationBarStyle=SystemBarStyle.dark(android.graphics.Color.rgb(15,14,21)))
        coil.Coil.setImageLoader(coil.ImageLoader.Builder(applicationContext).okHttpClient(mediaClient).build())
        setContent{
            MaterialTheme(colorScheme=darkColorScheme(background=ink,surface=slate,primary=mint,secondary=lilac,secondaryContainer=Color(0xff4f345e),onSecondaryContainer=Color.White,onPrimary=ink,onSurface=Color.White,onBackground=Color.White)){
                CompositionLocalProvider(LocalContentColor provides Color.White){Sora(engine)}
            }
        }
    }
}

@Composable
fun Sora(vm:EngineZero){
    val holder=rememberSaveableStateHolder()
    val video=vm.video
    val current=vm.focus
    BackHandler(video!=null || current!=null || vm.page!=0){vm.back()}
    val snack=remember{SnackbarHostState()}
    LaunchedEffect(vm.issue){if(vm.issue.isNotEmpty()){val t=vm.issue;vm.issue="";snack.currentSnackbarData?.dismiss();snack.showSnackbar(t)}}
    Box(Modifier.fillMaxSize().background(ink)){
        if(video!=null)key(video.identity,video.data.id){Screening(vm,video)}
        else if(vm.opening && current!=null)Box(Modifier.fillMaxSize().background(Color.Black),contentAlignment=Alignment.Center){
            Poster(current,Modifier.fillMaxSize())
            Box(Modifier.matchParentSize().background(Color.Black.copy(.76f)))
            Column(horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(18.dp)){
                CircularProgressIndicator(color=mint)
                var elapsed by remember{mutableIntStateOf(0)}
                LaunchedEffect(current.id){while(true){delay(1000);elapsed++}}
                Text(current.title,Modifier.padding(horizontal=24.dp),maxLines=2,fontWeight=FontWeight.Bold)
                Text(when{elapsed<3->"Preparando video…";elapsed<8->"Comprobando enlaces…";else->"La fuente tarda en responder…"},color=mint)
                LinearProgressIndicator(Modifier.width(160.dp))
                TextButton({vm.back()}){Text("Cancelar")}
            }
        }
        else Column(if(vm.immersive)Modifier.fillMaxSize() else Modifier.fillMaxSize().safeDrawingPadding()){
            if(current!=null)holder.SaveableStateProvider("detail"+current.id){Details(vm,current)}
            else{
                if(vm.page==0)Row(edge.fillMaxWidth().height(62.dp),verticalAlignment=Alignment.CenterVertically){
                    Image(androidx.compose.ui.res.painterResource(R.drawable.logo),null,Modifier.size(42.dp).clip(CircleShape))
                    Spacer(Modifier.width(8.dp))
                    Text("BANKAI",fontSize=20.sp,fontWeight=FontWeight.Black,letterSpacing=(-.8).sp)
                    Text(" BOX",color=mint,fontSize=20.sp,fontWeight=FontWeight.Black,letterSpacing=(-.8).sp)
                    Spacer(Modifier.weight(1f))
                    Text(if(vm.size>0)"Anime" else "Iniciando",fontSize=12.sp,color=muted)
                    IconButton({vm.page=3}){Icon(Icons.Rounded.Settings,"Preferencias")}
                }
                Box(Modifier.weight(1f)){
                    holder.SaveableStateProvider(vm.page){
                        when(vm.page){
                            0->Discover(vm)
                            1->Search(vm)
                            2->Library(vm)
                            4->Manga(vm)
                            else->Preferences(vm)
                        }
                    }
                }
                if(!vm.immersive)NavigationBar(modifier=Modifier.padding(10.dp,5.dp).clip(RoundedCornerShape(26.dp)).height(69.dp),containerColor=slate,windowInsets=WindowInsets(0)){
                    val icons=listOf(Icons.Rounded.Home,Icons.Rounded.Search,Icons.Rounded.Bookmarks,Icons.Rounded.MenuBook,Icons.Rounded.Tune)
                    listOf("Inicio","Buscar","Mi lista","Manga","Ajustes").forEachIndexed{slot,label->
                        val i=listOf(0,1,2,4,3)[slot]
                        NavigationBarItem(vm.page==i,{vm.page=i;if(i==1)vm.filter=""},{Icon(icons[slot],null)},label={Text(label,maxLines=1,fontSize=11.sp)},colors=NavigationBarItemDefaults.colors(indicatorColor=mint.copy(.20f),selectedIconColor=mint,selectedTextColor=mint))
                    }
                }
            }
        }
        SnackbarHost(snack,Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom=75.dp))
    }
}

@Composable
fun Heading(s:String){
    Row(edge.padding(top=18.dp,bottom=12.dp),verticalAlignment=Alignment.CenterVertically){
        Box(Modifier.width(4.dp).height(19.dp).clip(CircleShape).background(Brush.verticalGradient(listOf(mint,lilac))))
        Text(s,fontWeight=FontWeight.ExtraBold,fontSize=21.sp,letterSpacing=(-.6).sp,modifier=Modifier.padding(start=9.dp))
    }
}
@Composable
fun Note(s:String){Text(s,color=muted,fontSize=13.sp,lineHeight=19.sp)}
@Composable
fun Poster(s:Show,m:Modifier){
    Box(m.clip(shape).background(Brush.linearGradient(listOf(Color(0xff274353),Color(0xff292149)))),contentAlignment=Alignment.Center){
        Text(s.title.take(1),color=mint.copy(.5f),fontSize=34.sp,fontWeight=FontWeight.Bold)
        var original by remember(s.art){mutableStateOf(false)}
        val url=remember(s.art){if("cdn.myanimelist.net/images/anime/" in s.art && s.art.matches(Regex(""".*[0-9]\.jpg""")))s.art.dropLast(4)+"l.jpg" else s.art.replace("s4.anilist.co/file/anilistcdn/media/anime/cover/medium/","s4.anilist.co/file/anilistcdn/media/anime/cover/large/")}
        AsyncImage(if(original)s.art else url,s.title,Modifier.matchParentSize(),contentScale=ContentScale.Crop,onError={original=true})
    }
}
@Composable
fun CardFor(vm:EngineZero,s:Show,m:Modifier){
    Column(m.clickable{vm.open(s)},verticalArrangement=Arrangement.spacedBy(6.dp)){
        Box{
            Poster(s,Modifier.fillMaxWidth().aspectRatio(.7f))
            if(s.score>0)Text("★ "+s.score,Modifier.padding(8.dp).clip(CircleShape).background(ink.copy(.87f)).padding(horizontal=9.dp,vertical=4.dp),fontSize=11.sp,color=mint,fontWeight=FontWeight.Bold)
        }
        Text(s.title,fontWeight=FontWeight.SemiBold,maxLines=2,minLines=2,overflow=TextOverflow.Ellipsis,fontSize=14.sp,lineHeight=17.sp)
        Note(if(vm.confirmed.any{it.id==s.id})"Con episodios" else "Disponibilidad por verificar")
    }
}
@Composable
fun Rail(vm:EngineZero,name:String,rows:List<Show>){
    if(rows.isEmpty())return
    Heading(name)
    LazyRow(contentPadding=PaddingValues(horizontal=18.dp),horizontalArrangement=Arrangement.spacedBy(13.dp)){
        items(rows){CardFor(vm,it,Modifier.width(139.dp))}
    }
}

@Composable
fun Discover(vm:EngineZero){
    val popular=remember(vm.confirmed,vm.hidden){vm.confirmed.filter{it.id !in vm.hidden && it.art.isNotBlank()}.sortedByDescending{it.score}}
    val picks=(popular.filter{it.year>=2021}+popular).filter{it.status!="Próximamente" && it.art.isNotBlank() && it.title.length<49}.distinctBy{it.id}.take(7)
    LazyColumn(Modifier.fillMaxSize(),contentPadding=PaddingValues(bottom=32.dp)){
        if(picks.isNotEmpty())item{
            val pages=rememberPagerState{picks.size}
            HorizontalPager(state=pages,contentPadding=PaddingValues(horizontal=14.dp),pageSpacing=10.dp){i->
                val pick=picks[i]
                Box(Modifier.fillMaxWidth().height((LocalConfiguration.current.screenHeightDp*.50f).coerceIn(315f,475f).dp).clip(RoundedCornerShape(28.dp)).clickable{vm.open(pick)}){
                    Poster(pick,Modifier.matchParentSize())
                    Box(Modifier.matchParentSize().background(Brush.verticalGradient(listOf(ink.copy(.30f),ink.copy(.05f),ink.copy(.80f),ink))))
                    Row(Modifier.fillMaxWidth().padding(16.dp),verticalAlignment=Alignment.CenterVertically){
                        Text("DESTACADO  /  0"+(i+1),Modifier.clip(CircleShape).background(ink.copy(.78f)).padding(12.dp,7.dp),fontSize=10.sp,letterSpacing=1.1.sp,fontWeight=FontWeight.Bold)
                        Spacer(Modifier.weight(1f))
                        IconButton({vm.favorite(pick)},Modifier.background(ink.copy(.6f),CircleShape)){Icon(if(vm.fav.any{it.id==pick.id})Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,"Favorito",tint=mint)}
                    }
                    Column(Modifier.align(Alignment.BottomStart).padding(20.dp),verticalArrangement=Arrangement.spacedBy(10.dp)){
                        Text(pick.tags.split('|').filter{it.isNotEmpty()}.take(3).joinToString("   /   ").uppercase(),color=lilac,fontSize=11.sp,fontWeight=FontWeight.Bold,maxLines=1)
                        Text(pick.title,fontSize=30.sp,lineHeight=32.sp,letterSpacing=(-1).sp,fontWeight=FontWeight.Black,maxLines=3,overflow=TextOverflow.Ellipsis)
                        Text(pick.label,fontSize=12.sp,color=Color.White)
                        Row(verticalAlignment=Alignment.CenterVertically){
                            Button({vm.open(pick)},shape=shape){Icon(Icons.Rounded.PlayArrow,null);Text("Ver episodios",fontWeight=FontWeight.Bold)}
                            Spacer(Modifier.weight(1f))
                            repeat(picks.size){dot->Box(Modifier.padding(2.dp).width(if(i==dot)16.dp else 5.dp).height(5.dp).clip(CircleShape).background(if(i==dot)mint else Color.White.copy(.45f)))}
                        }
                    }
                }
            }
        }else item{LinearProgressIndicator(Modifier.fillMaxWidth())}
        if(vm.progress.isNotEmpty())item{
            Heading("Seguir viendo")
            LazyRow(contentPadding=PaddingValues(horizontal=18.dp),horizontalArrangement=Arrangement.spacedBy(12.dp)){
                items(vm.progress.take(12)){p->
                    Row(Modifier.width(265.dp).clip(shape).background(slate).clickable{vm.open(p.show)}.padding(10.dp),verticalAlignment=Alignment.CenterVertically){
                        Poster(p.show,Modifier.size(60.dp,80.dp))
                        Column(Modifier.weight(1f).padding(start=12.dp)){
                            Text(p.show.title,maxLines=1,overflow=TextOverflow.Ellipsis,fontWeight=FontWeight.Bold)
                            Text(p.title,maxLines=1,color=muted,fontSize=12.sp)
                            Spacer(Modifier.height(9.dp))
                            LinearProgressIndicator(progress={if(p.done)1f else (p.position.toFloat()/p.duration.coerceAtLeast(1)).coerceIn(0f,1f)})
                        }
                    }
                }
            }
        }
        item{
            LazyRow(contentPadding=PaddingValues(18.dp,12.dp),horizontalArrangement=Arrangement.spacedBy(9.dp)){
                items(vm.genres){g->OutlinedButton({vm.browseGenre(g)}){Text(g)}}
            }
        }
        item{Rail(vm,"Mejor valorados",popular)}
        item{Rail(vm,"Anime reciente",popular.filter{it.year>=2023}.distinctBy{it.id}.sortedByDescending{it.year})}
        item{Rail(vm,"En emisión",popular.filter{it.status=="En emisión"})}
        item{Rail(vm,"Selección latina",vm.dubs.filter{it in popular})}
        item{Rail(vm,"Con episodios",vm.confirmed.filter{it.id !in vm.hidden})}
        vm.genres.forEach{genre->
            val titles=popular.filter{genre in it.tags.split('|')}
            if(titles.size>=4)item{Rail(vm,genre,titles)}
        }
        if(popular.isEmpty())item{TextButton({vm.reload()},edge){Text("Actualizar catálogo")}}
    }
}

@Composable
fun Pills(values:List<String>,selected:String,change:(String)->Unit){
    LazyRow(contentPadding=PaddingValues(horizontal=16.dp),horizontalArrangement=Arrangement.spacedBy(8.dp)){
        items(values){s->FilterChip(selected==s,{change(s)},{Text(s)},shape=CircleShape)}
    }
}
@Composable
fun Search(vm:EngineZero){
    var q by rememberSaveable{mutableStateOf("")}
    var kind by rememberSaveable{mutableStateOf("")}
    var status by rememberSaveable{mutableStateOf("")}
    var year by rememberSaveable{mutableStateOf("")}
    var filters by rememberSaveable{mutableStateOf(false)}
    var limit by rememberSaveable{mutableIntStateOf(54)}
    var rows by remember{mutableStateOf(listOf<Show>())}
    val grid=androidx.compose.foundation.lazy.grid.rememberLazyGridState()
    var applied by rememberSaveable{mutableIntStateOf(0)}
    LaunchedEffect(vm.genreToken){if(applied!=vm.genreToken){applied=vm.genreToken;q="";kind="";status="";year=""}}
    LaunchedEffect(q,vm.filter,kind,status,year){limit=54;grid.scrollToItem(0)}
    LaunchedEffect(vm.ready,q,vm.filter,kind,status,year,limit){
        delay(130)
        rows=vm.find(q,vm.filter,kind,status,year,limit).filterNot{it.id in vm.hidden}
    }
    Column{
        Heading("Explorar anime")
        OutlinedTextField(q,{q=it.take(120)},modifier=edge.fillMaxWidth(),shape=shape,placeholder={Text("Buscar anime")},singleLine=true,leadingIcon={Icon(Icons.Rounded.Search,null)},trailingIcon={IconButton({filters=!filters}){Icon(Icons.Rounded.Tune,"Filtros")}})
        Pills(listOf("Todo")+vm.genres,vm.filter.ifBlank{"Todo"}){vm.filter=if(it=="Todo")"" else it}
        if(filters)Column(Modifier.heightIn(max=160.dp).verticalScroll(rememberScrollState())){
            Pills(listOf("Formato","TV","Película","OVA","ONA","Especial","Música"),kind.ifBlank{"Formato"}){kind=if(it=="Formato")"" else it}
            Pills(listOf("Estado","Finalizado","En emisión","Próximamente"),status.ifBlank{"Estado"}){status=if(it=="Estado")"" else it}
            Pills(listOf("Año")+(java.time.Year.now().value downTo 1950).map{it.toString()},year.ifBlank{"Año"}){year=if(it=="Año")"" else it}
        }
        if(rows.isEmpty())Text("Sin resultados con estos filtros",edge,color=muted)
        LazyVerticalGrid(androidx.compose.foundation.lazy.grid.GridCells.Adaptive(138.dp),state=grid,contentPadding=PaddingValues(18.dp),verticalArrangement=Arrangement.spacedBy(16.dp),horizontalArrangement=Arrangement.spacedBy(14.dp)){
            gridItems(rows){CardFor(vm,it,Modifier.fillMaxWidth())}
            if(rows.size==limit)item{TextButton({limit+=54}){Text("Ver más")}}
        }
    }
}
