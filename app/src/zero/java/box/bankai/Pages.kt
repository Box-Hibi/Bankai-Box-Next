package box.bankai

import androidx.compose.animation.core.*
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
import kotlinx.coroutines.*


@Composable
fun Details(vm:EngineZero,s:Show){
    var target by remember(s.id){mutableStateOf<Episode?>(null)}
    target?.let{ep->EditionDialog(vm,s,ep){target=null}}
    val works=vm.choices
    val meta by produceState<com.google.gson.JsonObject?>(null,s.id){value=Hybrid.info(s.id)}
    val episodes=remember(works){vm.episodes}
    var query by rememberSaveable{mutableStateOf("")}
    var newest by rememberSaveable{mutableStateOf(false)}
    val rows=remember(query,episodes,newest){
        val matches=episodes.filter{query.isBlank() || if(query.toFloatOrNull()!=null)it.part.ordinal()==query.toFloatOrNull() else it.part.title.contains(query,true)}
        if(newest)matches.reversed() else matches
    }
    val record=vm.progress.firstOrNull{it.show.id==s.id}
    val resume=record?.let{r->episodes.indexOfFirst{episodeKey(it.part)==r.key}.takeIf{it>=0}?.let{episodes.getOrNull(it+if(r.done)1 else 0)}} ?: episodes.firstOrNull()
    LaunchedEffect(s.id,resume?.part?.id,vm.language,vm.preload,vm.wifi,vm.opening,target){
        if(target!=null)return@LaunchedEffect
        val warmEpisode=resume?:return@LaunchedEffect
        if(vm.opening || !vm.canWarm())return@LaunchedEffect
        delay(220)
        vm.prime(s,warmEpisode)
    }
    Row(edge.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
        IconButton({vm.back()}){Icon(Icons.Rounded.ArrowBack,"Volver")}
        Text("Anime",Modifier.weight(1f),fontWeight=FontWeight.Bold)
        IconButton({vm.favorite(s)}){Icon(if(vm.fav.any{it.id==s.id})Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,"Guardar en mi lista",tint=mint)}
    }
    LazyColumn(contentPadding=PaddingValues(bottom=30.dp)){
        item{
            Box(edge.fillMaxWidth().clip(RoundedCornerShape(24.dp))){
            Poster(s,Modifier.fillMaxWidth().height(204.dp))
            Box(Modifier.matchParentSize().background(Brush.horizontalGradient(listOf(ink.copy(.4f),ink.copy(.94f),ink))))
            Row(Modifier.fillMaxWidth().align(Alignment.Center).padding(12.dp),horizontalArrangement=Arrangement.spacedBy(15.dp),verticalAlignment=Alignment.CenterVertically){
                Poster(s,Modifier.width(112.dp).height(173.dp))
                Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(8.dp)){
                    Text(s.title,fontSize=21.sp,lineHeight=24.sp,fontWeight=FontWeight.Bold,maxLines=4,overflow=TextOverflow.Ellipsis)
                    Note(s.label)
                    if(s.count<=0)meta?.get("episodes")?.takeUnless{it.isJsonNull}?.let{Note(it.asString+" episodios en catálogo")}
                    if(s.tags.isNotBlank())Text(s.tags.replace("|"," · "),color=mint,fontSize=13.sp,maxLines=3,overflow=TextOverflow.Ellipsis)
                }
            }}
        }
        item{
            val desc=works.firstOrNull{it.summary.isNotBlank()}?.summary?:meta?.get("synopsis")?.takeUnless{it.isJsonNull}?.asString
            var expanded by remember{mutableStateOf(false)}
            if(desc!=null)Text(desc,edge.padding(top=15.dp).clickable{expanded=!expanded},color=muted,fontSize=14.sp,maxLines=if(expanded)100 else 3,overflow=TextOverflow.Ellipsis)
            Column(edge,verticalArrangement=Arrangement.spacedBy(8.dp)){
                if(resume!=null)Button({target=resume},Modifier.fillMaxWidth().height(52.dp),shape=shape,enabled=!vm.opening){
                    Icon(Icons.Rounded.PlayArrow,null)
                    Text(if(record==null)"Reproducir" else "Continuar · "+resume.part.title,maxLines=1,overflow=TextOverflow.Ellipsis)
                }
                if(vm.looking && episodes.isEmpty() && vm.shimmer)EpisodeSkeleton()
                else if(vm.opening || (vm.looking && episodes.isEmpty()))LinearProgressIndicator(Modifier.fillMaxWidth())
                if(vm.opening)Text(if(vm.refreshingLinks)"Actualizando enlaces del episodio…" else "Preparando video…",color=mint)
                if(vm.playError.isNotBlank())Text(vm.playError,color=Color(0xffffb495))
                if(!vm.looking && episodes.isEmpty())Note("Sin episodios disponibles por ahora. Busca más ediciones para ampliar la consulta.")
                if(!vm.opening)Row(verticalAlignment=Alignment.CenterVertically){
                    vm.retryTarget?.let{ep->TextButton({target=ep}){Text("Reintentar")}}
                    if(!vm.looking)TextButton({vm.open(s,true)}){Text("Buscar más ediciones")}
                }
                if(episodes.isNotEmpty()){
                    Row(verticalAlignment=Alignment.CenterVertically){
                        Text("Episodios · "+episodes.size,Modifier.weight(1f),fontSize=19.sp,fontWeight=FontWeight.Bold)
                        TextButton({newest=!newest}){Text(if(newest)"Más recientes" else "Desde el inicio")}
                    }
                    if(episodes.size>12)OutlinedTextField(query,{query=it.take(64)},singleLine=true,label={Text("Número o nombre")},modifier=Modifier.fillMaxWidth(),shape=shape)
                }
            }
        }
        items(rows){ep-> 
            Row(edge.fillMaxWidth().padding(vertical=5.dp).clip(shape).background(slate).clickable(enabled=!vm.opening){target=ep}.padding(12.dp),verticalAlignment=Alignment.CenterVertically){
                Icon(Icons.Rounded.PlayCircle,"Reproducir episodio",tint=mint,modifier=Modifier.size(34.dp))
                Column(Modifier.weight(1f).padding(horizontal=12.dp)){
                    Text(ep.part.title,maxLines=2,overflow=TextOverflow.Ellipsis,fontWeight=FontWeight.Medium)
                    Note(if(record?.key==episodeKey(ep.part))if(record.done)"Visto" else "En progreso" else "Temporada "+ep.part.season+"  "+ep.part.date)
                }
            }
        }
    }
}

@Composable
fun Library(vm:EngineZero){
    var tab by rememberSaveable{mutableStateOf("Favoritos")}
    Column{
        Heading("Mi lista")
        Text(vm.fav.size.toString()+" favoritos   ·   "+vm.progress.count{!it.done}+" en progreso   ·   "+vm.saved.size+" descargas",edge,fontSize=12.sp,color=lilac)
        Pills(listOf("Favoritos","Historial","Descargas"),tab){tab=it}
        if(tab=="Descargas"){
            Text("En cola · "+vm.downloads,edge,color=mint)
            if(vm.saved.isEmpty())Text("Aquí aparecerán las descargas directas compatibles.",edge,color=muted)
            LazyColumn{items(vm.saved){w->
                TextButton({vm.local(w)},edge){Text(w.title+" · "+w.parts.first().title)}
            }}
        }else{
            val list=if(tab=="Favoritos")vm.fav else vm.progress.map{it.show}
            if(list.isEmpty())Text(if(tab=="Favoritos")"Toca el corazón en una ficha para guardarla." else "Tus reproducciones aparecerán aquí.",edge,color=muted)
            LazyVerticalGrid(GridCells.Adaptive(140.dp),contentPadding=PaddingValues(18.dp),horizontalArrangement=Arrangement.spacedBy(15.dp),verticalArrangement=Arrangement.spacedBy(16.dp)){
                gridItems(list){CardFor(vm,it,Modifier.fillMaxWidth())}
            }
        }
    }
}

@Composable
fun Preferences(vm:EngineZero){
    val exportFile=rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.CreateDocument("application/json")){uri->uri?.let{vm.transfer(it,false)}}
    val importFile=rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenDocument()){uri->uri?.let{vm.transfer(it,true)}}
    val uri=androidx.compose.ui.platform.LocalUriHandler.current
    var clear by remember{mutableStateOf(false)}
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())){
        Heading("Ajustes")
        Row(edge.fillMaxWidth().clip(shape).background(Brush.horizontalGradient(listOf(Color(0xff39233b),slate))).padding(14.dp),verticalAlignment=Alignment.CenterVertically){
            Image(androidx.compose.ui.res.painterResource(R.drawable.logo),null,Modifier.size(54.dp))
            Column(Modifier.padding(start=12.dp)){Text("Bankai Box",fontWeight=FontWeight.Black,fontSize=20.sp);Note("Anime y lectura · "+vm.size+" fichas")}
        }
        Row(edge.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
            Text("LatAnime · Catálogo mixto",Modifier.weight(1f))
            Switch(vm.latAnime,{vm.latAnime=it;vm.prefs.edit().putBoolean("latAnime",it).apply()})
        }
        var url by remember{mutableStateOf(vm.addon)}
        val valid=url.isBlank() || runCatching{Hybrid.root(url)}.isSuccess
        OutlinedTextField(url,{url=it.trim()},edge.fillMaxWidth(),singleLine=true,label={Text("Stremio · manifest.json HTTPS")},isError=!valid)
        TextButton({vm.addon=url;vm.prefs.edit().putString("addon",url).apply()},enabled=valid && vm.addon!=url){Text(if(url.isBlank())"Desconectar" else "Guardar proveedor")}
        Note("Opcional. Comparte la búsqueda con Cinemeta y el identificador del episodio con el proveedor. Solo enlaces HTTPS directos.")
        Heading("Reproducción")
        Text("Idioma inicial",edge)
        Pills(languageNames,languageNames[vm.defaultLanguage]){vm.defaultLanguage=languageNames.indexOf(it);vm.config()}
        Text("Calidad máxima",edge)
        val quality=listOf(0,2160,1080,720,480,360)
        val labels=quality.map{if(it==0)"Auto" else it.toString()+"p"}
        Pills(labels,labels[quality.indexOf(vm.quality).coerceAtLeast(0)]){vm.quality=quality[labels.indexOf(it)];vm.config()}
        @Composable fun setting(label:String,value:Boolean,change:(Boolean)->Unit){
            Row(edge.fillMaxWidth().padding(vertical=5.dp),verticalAlignment=Alignment.CenterVertically){
                Text(label,Modifier.weight(1f));Switch(value,{change(it);vm.config()})
            }
        }
        setting("Siguiente episodio automático",vm.auto){vm.auto=it}
        setting("Preparar episodio y siguiente",vm.preload){vm.preload=it}
        setting("Precargar solo en redes sin coste medido",vm.wifi){vm.wifi=it}
        setting("Actualizar enlaces si falla el video",vm.autoRepair){vm.autoRepair=it}
    setting("Brillo durante la carga",vm.shimmer){vm.shimmer=it}
    var universal by remember{mutableStateOf(vm.prefs.getBoolean("universalFallback",true))}
    setting("Lector web si falla la colección",universal){universal=it;vm.prefs.edit().putBoolean("universalFallback",it).apply()}
    Heading("Datos y privacidad")
        Column(edge,verticalArrangement=Arrangement.spacedBy(8.dp)){
            Note("Las búsquedas del índice son locales. Al consultar ediciones se envía el título a proveedores externos. Sus módulos verificados se ejecutan en un proceso separado con permisos de la app.")
            TextButton({vm.reload();vm.issue="Actualizando catálogos"}){Text("Actualizar fuentes")}
            Note("Guarda favoritos e historial en un archivo privado. Al restaurar se combinan las listas y se conserva el progreso más reciente.")
            Row{
                TextButton({exportFile.launch("Bankai-Box.json")}){Text("Crear copia")}
                TextButton({importFile.launch(arrayOf("application/json","text/plain"))}){Text("Restaurar")}
            }
            TextButton({clear=true}){Text("Borrar historial")}
            Note("Bankai Box 3.0.2 · Temporada vía Jikan / AniList / Bangumi · Índice adaptado de Anime Offline Database 2026-27, manami-project. ODbL 1.0 y DbCL 1.0. Las fichas no garantizan videos disponibles.")
            TextButton({uri.openUri("https://github.com/Box-Hibi/Bankai-Box-Next")}){Text("Código, datos y créditos")}
            TextButton({uri.openUri("https://opendatacommons.org/licenses/odbl/1-0/")}){Text("Licencia de los datos")}
        }
    }
    if(clear)AlertDialog(onDismissRequest={clear=false},title={Text("¿Borrar el historial y el progreso?")},confirmButton={TextButton({vm.clearHistory();clear=false}){Text("Borrar")}},dismissButton={TextButton({clear=false}){Text("Cancelar")}})
}

@Composable
private fun EpisodeSkeleton(){
    val transition=rememberInfiniteTransition(label="Episodios")
    val light by transition.animateFloat(.03f,.11f,infiniteRepeatable(tween(920),RepeatMode.Reverse),label="Carga")
    Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(8.dp)){
        repeat(3){i->
            Row(Modifier.fillMaxWidth().clip(shape).background(slate).padding(14.dp),
                verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)){
                Box(Modifier.size(30.dp).background(mint.copy(alpha=light),CircleShape))
                Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(7.dp)){
                    Box(Modifier.fillMaxWidth(.76f-i*.09f).height(12.dp).background(Color.White.copy(alpha=light),CircleShape))
                    Box(Modifier.fillMaxWidth(.38f).height(8.dp).background(Color.White.copy(alpha=light),CircleShape))
                }
            }
        }
    }
}

@Composable
private fun EditionDialog(vm:EngineZero,s:Show,ep:Episode,close:()->Unit){
    val options=remember{mutableStateMapOf<Int,SourceVideo>()}
    var busy by remember{mutableStateOf(true)}
    var retry by remember{mutableIntStateOf(0)}
    LaunchedEffect(retry){
        busy=true
        vm.discover(s,ep){i,item->options[i]=item}
        busy=false
    }
    androidx.compose.ui.window.Dialog(onDismissRequest=close,properties=androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth=false)){
        Surface(Modifier.padding(14.dp).fillMaxWidth(),shape=RoundedCornerShape(26.dp),color=ink){
            Column(Modifier.verticalScroll(rememberScrollState()).padding(18.dp),verticalArrangement=Arrangement.spacedBy(14.dp)){
                Row(verticalAlignment=Alignment.CenterVertically){
                    Column(Modifier.weight(1f)){Text(s.title,maxLines=2,overflow=TextOverflow.Ellipsis,fontWeight=FontWeight.Bold);Text(ep.part.title,color=mint)}
                    IconButton(close){Icon(Icons.Rounded.Close,"Cerrar")}
                }
                Text("Selecciona el idioma",fontSize=23.sp,fontWeight=FontWeight.Bold)
                Note("Los siguientes episodios usarán tu selección si está disponible.")
                if(busy){LinearProgressIndicator(Modifier.fillMaxWidth(),color=mint);Note("Comprobando audio y video…")}
                if(!busy && vm.defaultLanguage==1 && 1 !in options && options.isNotEmpty())Note("No se confirmó doblaje latino para este episodio.")
                for(i in listOf(vm.defaultLanguage,1,4,0,2,3).distinct()){
                    val item=options[i]?:continue
                    val color=listOf(Color(0xffffad70),Color(0xff66d697),Color(0xff70baff),lilac,Color(0xff79dcca))[i]
                    val label=listOf("Castellano","Latino","Japonés / Sub","Idioma sin identificar","Español")[i]
                    Row(Modifier.fillMaxWidth().clip(shape).background(color.copy(.08f)).border(1.dp,color,shape).clickable{close();vm.choose(item,false)}.padding(12.dp),verticalAlignment=Alignment.CenterVertically){
                        Text(listOf("🇪🇸","🇲🇽","🇯🇵","🌐","🌎")[i],fontSize=22.sp)
                        Text(label,Modifier.weight(1f).padding(start=10.dp),fontWeight=FontWeight.Bold)
                        if(!item.data.video.substringBefore('?').lowercase().endsWith(".m3u8") && !item.data.video.contains(".mpd"))IconButton({close();vm.choose(item,true)}){Icon(Icons.Rounded.Download,"Descargar "+label,tint=color)}
                        Icon(Icons.Rounded.PlayArrow,"Ver "+label,tint=color)
                    }
                }
                if(!busy && options.isEmpty()){
                    Note("Ningún servidor entregó audio y video compatibles. Prueba otra edición.")
                    TextButton({retry++}){Text("Reintentar")}
                    TextButton({close();vm.open(s,true)}){Text("Buscar otras ediciones")}
                }
            }
        }
    }
}
