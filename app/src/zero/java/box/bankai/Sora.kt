package box.bankai

import android.os.Bundle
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

val mint=Color(0xff65efd2)
val ink=Color(0xff0a101b)
val slate=Color(0xff151f30)
val muted=Color(0xffabb8cd)
val shape=RoundedCornerShape(18.dp)
val edge=Modifier.padding(horizontal=18.dp)

class MainActivity:ComponentActivity(){
    val engine by viewModels<EngineZero>()
    override fun onCreate(state:Bundle?){
        super.onCreate(state)
        enableEdgeToEdge()
        coil.Coil.setImageLoader(coil.ImageLoader.Builder(applicationContext).okHttpClient(mediaClient).build())
        setContent{
            MaterialTheme(colorScheme=darkColorScheme(background=ink,surface=slate,primary=mint,onPrimary=ink,onSurface=Color.White,onBackground=Color.White)){
                Sora(engine)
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
        else Column(Modifier.fillMaxSize().safeDrawingPadding()){
            if(current!=null)holder.SaveableStateProvider("detail"+current.id){Details(vm,current)}
            else{
                if(vm.page==0)Row(edge.fillMaxWidth().height(62.dp),verticalAlignment=Alignment.CenterVertically){
                    Image(androidx.compose.ui.res.painterResource(R.drawable.logo),null,Modifier.size(46.dp).clip(CircleShape))
                    Text("BANKAI BOX",fontSize=17.sp,fontWeight=FontWeight.Black,letterSpacing=3.sp)
                    Spacer(Modifier.weight(1f))
                    Text(if(vm.size>0)"${vm.size} fichas" else "Iniciando",fontSize=12.sp,color=muted)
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
                NavigationBar(containerColor=Color(0xff101824),windowInsets=WindowInsets(0)){
                    val icons=listOf(Icons.Rounded.Home,Icons.Rounded.Search,Icons.Rounded.Bookmarks,Icons.Rounded.MenuBook,Icons.Rounded.Tune)
                    listOf("Inicio","Buscar","Mi lista","Manga","Ajustes").forEachIndexed{slot,label->
                        val i=listOf(0,1,2,4,3)[slot]
                        NavigationBarItem(vm.page==i,{vm.page=i;if(i==1)vm.filter=""},{Icon(icons[slot],null)},label={Text(label,maxLines=1,fontSize=11.sp)},colors=NavigationBarItemDefaults.colors(indicatorColor=mint.copy(.14f),selectedIconColor=mint,selectedTextColor=mint))
                    }
                }
            }
        }
        SnackbarHost(snack,Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom=75.dp))
    }
}

@Composable
fun Heading(s:String){Text(s,fontWeight=FontWeight.Bold,fontSize=21.sp,letterSpacing=(-.5).sp,modifier=edge.padding(top=22.dp,bottom=12.dp))}
@Composable
fun Note(s:String){Text(s,color=muted,fontSize=13.sp,lineHeight=19.sp)}
@Composable
fun Poster(s:Show,m:Modifier){
    Box(m.clip(shape).background(Brush.linearGradient(listOf(Color(0xff274353),Color(0xff292149)))),contentAlignment=Alignment.Center){
        Text(s.title.take(1),color=mint.copy(.5f),fontSize=34.sp,fontWeight=FontWeight.Bold)
        AsyncImage(s.art,s.title,Modifier.matchParentSize(),contentScale=ContentScale.Crop)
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
        Note(s.format+if(s.year>0)"  ·  "+s.year else "")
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
    val picks=vm.rails.values.firstOrNull().orEmpty()
    var n by rememberSaveable{mutableIntStateOf(0)}
    val pick=picks.getOrNull(n) ?: vm.live.firstOrNull()
    LazyColumn(Modifier.fillMaxSize(),contentPadding=PaddingValues(bottom=32.dp)){
        if(pick!=null)item{
            Box(edge.fillMaxWidth().height(356.dp).clip(RoundedCornerShape(28.dp)).clickable{vm.open(pick)}){
                Poster(pick,Modifier.matchParentSize())
                Box(Modifier.matchParentSize().background(Brush.verticalGradient(listOf(ink.copy(.07f),ink.copy(.15f),ink.copy(.98f)))))
                Text("BANKAI BOX",Modifier.padding(16.dp).clip(CircleShape).background(ink.copy(.83f)).padding(12.dp,7.dp),color=mint,fontSize=10.sp,letterSpacing=1.5.sp,fontWeight=FontWeight.Bold)
                Column(Modifier.align(Alignment.BottomStart).padding(20.dp),verticalArrangement=Arrangement.spacedBy(9.dp)){
                    Text(pick.title,fontSize=29.sp,lineHeight=31.sp,fontWeight=FontWeight.Black,maxLines=3,overflow=TextOverflow.Ellipsis)
                    Note(pick.label)
                    Row(verticalAlignment=Alignment.CenterVertically){
                        Button({vm.open(pick)}){Icon(Icons.Rounded.PlayArrow,null);Text("Ver episodios")}
                        Spacer(Modifier.weight(1f))
                        IconButton({vm.favorite(pick)}){Icon(if(vm.fav.any{it.id==pick.id})Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,"Favorito")}
                        IconButton({n=(n+1)%picks.size.coerceAtLeast(1)}){Icon(Icons.Rounded.ChevronRight,"Siguiente portada")}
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
                items(vm.genres){g->OutlinedButton({vm.filter=g;vm.page=1}){Text(g)}}
            }
        }
        item{Rail(vm,"Temporada actual",vm.season)}
        item{Rail(vm,"Catálogo de las fuentes",vm.live)}
        item{Rail(vm,"Para buscar en latino",vm.dubs)}
        item{Rail(vm,"Recién actualizados",vm.fresh)}
        vm.rails.forEach{(label,rows)->item{Rail(vm,label,rows)}}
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
    LaunchedEffect(q,vm.filter,kind,status,year){limit=54;grid.scrollToItem(0)}
    LaunchedEffect(vm.ready,q,vm.filter,kind,status,year,limit){
        delay(130)
        rows=vm.find(q,vm.filter,kind,status,year,limit)
    }
    Column{
        Heading("Explorar")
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
