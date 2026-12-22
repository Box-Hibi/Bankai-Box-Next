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


@Composable
fun Details(vm:EngineZero,s:Show){
    val works=vm.choices
    val episodes=remember(works){vm.episodes}
    var query by rememberSaveable{mutableStateOf("")}
    var newest by rememberSaveable{mutableStateOf(false)}
    val rows=remember(query,episodes,newest){
        val matches=episodes.filter{query.isBlank() || if(query.toFloatOrNull()!=null)it.part.ordinal()==query.toFloatOrNull() else it.part.title.contains(query,true)}
        if(newest)matches.reversed() else matches
    }
    val record=vm.progress.firstOrNull{it.show.id==s.id}
    val resume=record?.let{r->episodes.indexOfFirst{episodeKey(it.part)==r.key}.takeIf{it>=0}?.let{episodes.getOrNull(it+if(r.done)1 else 0)}} ?: episodes.firstOrNull()
    LaunchedEffect(s.id,resume?.part?.id,vm.language,vm.preload,vm.wifi,vm.opening){
        val target=resume?:return@LaunchedEffect
        if(vm.opening || !vm.canWarm())return@LaunchedEffect
        delay(300)
        vm.prime(s,target)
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
                    if(episodes.isNotEmpty())Text("Episodios · "+episodes.size,color=mint,fontWeight=FontWeight.Bold)
                }
            }}
        }
        item{
            if(s.tags.isNotBlank())Pills(s.tags.split('|').map{it.trim()}.filter{it.isNotEmpty()},""){vm.browseGenre(it)}
            val desc=works.firstOrNull{it.summary.isNotBlank()}?.summary
            var expanded by remember{mutableStateOf(false)}
            if(desc!=null)Text(desc,edge.padding(top=15.dp).clickable{expanded=!expanded},color=muted,fontSize=14.sp,maxLines=if(expanded)100 else 3,overflow=TextOverflow.Ellipsis)
            Spacer(Modifier.height(10.dp))
            Pills(listOf("Latino","Original","Castellano"),languageNames[vm.language]){vm.language=languageNames.indexOf(it)}
            Column(edge,verticalArrangement=Arrangement.spacedBy(8.dp)){
                if(episodes.isEmpty() && vm.looking)Note("Buscando episodios…")
                if(resume!=null)Button({vm.play(s,resume)},Modifier.fillMaxWidth().height(52.dp),shape=shape,enabled=!vm.opening){
                    Icon(Icons.Rounded.PlayArrow,null)
                    Text(if(record==null)"Reproducir" else "Continuar · "+resume.part.title,maxLines=1,overflow=TextOverflow.Ellipsis)
                }
                if(vm.looking || vm.opening)LinearProgressIndicator(Modifier.fillMaxWidth())
                if(vm.opening)Text("Preparando video…",color=mint)
                if(vm.playError.isNotBlank())Text(vm.playError,color=Color(0xffffb495))
                if(!vm.looking && episodes.isEmpty())Note("Ficha de catálogo sin episodios confirmados en las fuentes consultadas.")
                if(!vm.looking && (episodes.isEmpty() || vm.playError.isNotBlank()))TextButton({vm.open(s,true)}){Text("Buscar más ediciones")}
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
            Row(edge.fillMaxWidth().padding(vertical=5.dp).clip(shape).background(slate).clickable(enabled=!vm.opening){vm.play(s,ep)}.padding(12.dp),verticalAlignment=Alignment.CenterVertically){
                Icon(Icons.Rounded.PlayCircle,"Reproducir episodio",tint=mint,modifier=Modifier.size(34.dp))
                Column(Modifier.weight(1f).padding(horizontal=12.dp)){
                    Text(ep.part.title,maxLines=2,overflow=TextOverflow.Ellipsis,fontWeight=FontWeight.Medium)
                    Note(if(record?.key==episodeKey(ep.part))if(record.done)"Visto" else "En progreso" else "Temporada "+ep.part.season+"  "+ep.part.date)
                }
                IconButton({vm.play(s,ep,download=true)},enabled=!vm.opening){Icon(Icons.Rounded.Download,"Guardar si es descargable")}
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
        Pills(listOf("Favoritos","Lecturas","Historial","Descargas"),tab){tab=it}
        if(tab=="Lecturas"){
            if(vm.readings.isEmpty())Text("Aquí aparecerán los capítulos que abras en Manga.",edge,color=muted)
            LazyColumn(contentPadding=PaddingValues(16.dp),verticalArrangement=Arrangement.spacedBy(12.dp)){
                items(vm.readings,key={it.id}){r->
                    Row(Modifier.fillMaxWidth().clip(shape).background(slate).clickable{
                        vm.resumeBook=r;vm.page=4
                    }.padding(10.dp),verticalAlignment=Alignment.CenterVertically){
                        AsyncImage(r.cover,null,Modifier.size(65.dp,92.dp).clip(RoundedCornerShape(10.dp)),contentScale=ContentScale.Crop)
                        Column(Modifier.weight(1f).padding(horizontal=12.dp),verticalArrangement=Arrangement.spacedBy(6.dp)){
                            Text(r.title,maxLines=2,fontWeight=FontWeight.Bold,overflow=TextOverflow.Ellipsis)
                            Text(r.label,maxLines=1,color=muted,overflow=TextOverflow.Ellipsis,fontSize=12.sp)
                            if(r.total>0){
                                LinearProgressIndicator(progress={(r.position+1f)/r.total},color=lilac)
                                Note("Página "+(r.position+1)+" de "+r.total)
                            }else Text("Retomar capítulo",color=lilac,fontSize=12.sp)
                        }
                        var remove by remember{mutableStateOf(false)}
                        IconButton({remove=true}){Icon(Icons.Rounded.Close,"Quitar lectura")}
                        if(remove)AlertDialog(onDismissRequest={remove=false},title={Text("¿Olvidar el progreso de esta obra?")},
                            confirmButton={TextButton({remove=false;vm.removeReading(r)}){Text("Olvidar")}},
                            dismissButton={TextButton({remove=false}){Text("Cancelar")}})
                    }
                }
            }
        }else if(tab=="Descargas"){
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
        Heading("Datos y privacidad")
        Column(edge,verticalArrangement=Arrangement.spacedBy(8.dp)){
            Note("Las búsquedas del índice son locales. Al consultar ediciones se envía el título a proveedores externos. Sus módulos verificados se ejecutan en un proceso separado con permisos de la app.")
            TextButton({vm.reload();vm.issue="Actualizando catálogos"}){Text("Actualizar fuentes")}
            Note("Guarda favoritos, historial de anime y lecturas en un archivo privado. Al restaurar se combinan las listas y se conserva el progreso más reciente.")
            Row{
                TextButton({exportFile.launch("Bankai-Box.json")}){Text("Crear copia")}
                TextButton({importFile.launch(arrayOf("application/json","text/plain"))}){Text("Restaurar")}
            }
            TextButton({clear=true}){Text("Borrar historial")}
            Note("Bankai Box 3.0 · Temporada vía Jikan / AniList / Bangumi · Índice adaptado de Anime Offline Database 2026-27, manami-project. ODbL 1.0 y DbCL 1.0. Las fichas no garantizan videos disponibles.")
            TextButton({uri.openUri("https://github.com/Box-Hibi/Bankai-Box-Next")}){Text("Código, datos y créditos")}
            TextButton({uri.openUri("https://opendatacommons.org/licenses/odbl/1-0/")}){Text("Licencia de los datos")}
        }
    }
    if(clear)AlertDialog(onDismissRequest={clear=false},title={Text("¿Borrar el historial de anime y las lecturas?")},confirmButton={TextButton({vm.clearHistory();clear=false}){Text("Borrar")}},dismissButton={TextButton({clear=false}){Text("Cancelar")}})
}
