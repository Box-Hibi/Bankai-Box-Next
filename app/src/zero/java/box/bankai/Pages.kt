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
    var expandedList by rememberSaveable(s.id){mutableStateOf(false)}
    BackHandler(expandedList){expandedList=false}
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
        IconButton({if(expandedList)expandedList=false else vm.back()}){Icon(Icons.Rounded.ArrowBack,"Volver")}
        Text(if(expandedList)s.title else "Anime",Modifier.weight(1f),fontWeight=FontWeight.Bold)
        IconButton({vm.favorite(s)}){Icon(if(vm.fav.any{it.id==s.id})Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,"Guardar en mi lista",tint=mint)}
    }
    key(expandedList){
    LazyColumn(contentPadding=PaddingValues(bottom=30.dp)){
        if(!expandedList)item{
            Box(Modifier.fillMaxWidth().height(308.dp)){
                Poster(s,Modifier.matchParentSize())
                Box(Modifier.matchParentSize().background(Brush.verticalGradient(listOf(ink.copy(.08f),ink.copy(.28f),ink))))
                Button({expandedList=true},Modifier.align(Alignment.Center),colors=ButtonDefaults.buttonColors(containerColor=Color.Black.copy(.77f),contentColor=Color.White)){
                    Icon(Icons.Rounded.PlayArrow,null)
                    Text("Ver episodios",fontWeight=FontWeight.Bold)
                }
                Column(edge.align(Alignment.BottomStart).padding(bottom=12.dp)){
                    Text(listOf(s.format,s.year.takeIf{it>0}?.toString(),s.status).filterNotNull().filter{it.isNotBlank()}.joinToString("   ·   ").uppercase(),color=mint,fontWeight=FontWeight.Bold,fontSize=12.sp)
                    Text(s.title,fontSize=25.sp,lineHeight=28.sp,fontWeight=FontWeight.Black,maxLines=3,overflow=TextOverflow.Ellipsis)
                }
            }
        }
        item{
            if(!expandedList){
            if(s.tags.isNotBlank())Pills(s.tags.split('|').map{it.trim()}.filter{it.isNotEmpty()},""){vm.browseGenre(it)}
            val desc=works.firstOrNull{it.summary.isNotBlank()}?.summary
            var expanded by remember{mutableStateOf(false)}
            if(desc!=null)Text(desc,edge.padding(vertical=10.dp).clip(shape).background(slate).clickable{expanded=!expanded}.padding(15.dp),color=muted,fontSize=14.sp,maxLines=if(expanded)100 else 3,overflow=TextOverflow.Ellipsis)
            Row(edge.fillMaxWidth().padding(vertical=10.dp),horizontalArrangement=Arrangement.SpaceEvenly){
                val labels=listOf("Favoritos","Viendo","Terminados","Ver después")
                val icons=listOf(Icons.Rounded.Favorite,Icons.Rounded.PlayCircle,Icons.Rounded.CheckCircle,Icons.Rounded.Schedule)
                labels.forEachIndexed{i,label->
                    val active=if(i==0)vm.fav.any{it.id==s.id} else vm.grouped.any{it.show.id==s.id&&it.state==label}
                    Column(Modifier.weight(1f).clickable{if(i==0)vm.favorite(s) else vm.assign(s,label)},horizontalAlignment=Alignment.CenterHorizontally){
                        Icon(icons[i],null,Modifier.size(44.dp).background(if(active)mint else slate,CircleShape).padding(10.dp),tint=if(active)ink else muted)
                        Text(label,fontSize=11.sp,color=if(active)mint else muted)
                    }
                }
            }
            Text("Episodios · "+episodes.size+if(s.score>0)"     ★ "+s.score else "",edge.clickable{expandedList=true}.padding(vertical=8.dp),fontWeight=FontWeight.Bold)
            }
            Spacer(Modifier.height(10.dp))
            Pills(listOf("Latino","Original","Castellano"),languageNames[vm.language]){vm.language=languageNames.indexOf(it)}
            Column(edge,verticalArrangement=Arrangement.spacedBy(8.dp)){
                if(episodes.isEmpty() && vm.looking)Note("Buscando episodios…")
                if(resume!=null)Button({vm.play(s,resume)},Modifier.fillMaxWidth().height(52.dp),shape=shape,enabled=!vm.opening){
                    Icon(Icons.Rounded.PlayArrow,null)
                    Text(if(record==null)"Reproducir" else "Continuar · "+episodeName(resume.part),maxLines=1,overflow=TextOverflow.Ellipsis)
                }
                if(vm.looking || vm.opening)LinearProgressIndicator(Modifier.fillMaxWidth())
                if(vm.opening)Text("Preparando video…",color=mint)
                if(vm.playError.isNotBlank())Text(vm.playError,color=Color(0xffffb495))
                if(!vm.looking && episodes.isEmpty())Note("Ficha de catálogo sin episodios confirmados en las fuentes consultadas.")
                if(!vm.looking && (episodes.isEmpty() || vm.playError.isNotBlank()))TextButton({vm.open(s,true)}){Text("Buscar más ediciones")}
                if(expandedList && episodes.isNotEmpty()){
                    Row(verticalAlignment=Alignment.CenterVertically){
                        Text("Episodios · "+episodes.size,Modifier.weight(1f),fontSize=19.sp,fontWeight=FontWeight.Bold)
                        TextButton({newest=!newest}){Text(if(newest)"Más recientes" else "Desde el inicio")}
                    }
                    if(episodes.size>12)OutlinedTextField(query,{query=it.take(64)},singleLine=true,label={Text("Número o nombre")},modifier=Modifier.fillMaxWidth(),shape=shape)
                }
            }
        }
        if(!expandedList)item{
            val genres=s.tags.split('|').filter{it.isNotBlank()}
            val related=vm.confirmed.filter{it.id!=s.id && it.id !in vm.hidden && it.tags.split('|').any{g->g in genres}}
            Rail(vm,"Relacionados",related.take(12))
        }
        if(expandedList)itemsIndexed(rows){i,ep-> 
            Row(edge.fillMaxWidth().padding(vertical=5.dp).clip(shape).background(slate).clickable(enabled=!vm.opening){vm.play(s,ep)}.padding(12.dp),verticalAlignment=Alignment.CenterVertically){
                Icon(Icons.Rounded.PlayCircle,"Reproducir episodio",tint=mint,modifier=Modifier.size(34.dp))
                Column(Modifier.weight(1f).padding(horizontal=12.dp)){
                    Text(episodeName(ep.part,if(newest)rows.lastIndex-i else i),maxLines=2,overflow=TextOverflow.Ellipsis,fontWeight=FontWeight.Medium)
                    Note(if(record?.key==episodeKey(ep.part))if(record.done)"Visto" else "En progreso" else "Temporada "+ep.part.season.coerceAtLeast(1))
                }
                IconButton({vm.play(s,ep,download=true)},enabled=!vm.opening){Icon(Icons.Rounded.Download,"Guardar si es descargable")}
            }
        }
    }
    }
}

@Composable
fun Library(vm:EngineZero){
    var tab by rememberSaveable{mutableStateOf("")}
    val labels=listOf("Favoritos","Viendo","Terminados","Ver después")
    val history=vm.progress.map{it.show}
    val watching=history.filter{show->vm.grouped.none{it.show.id==show.id}}
    val groups=labels.associateWith{label->if(label=="Favoritos")vm.fav else (vm.grouped.filter{it.state==label}.map{it.show}+if(label=="Viendo")watching else emptyList()).distinctBy{it.id}}
    BackHandler(tab.isNotEmpty()){tab=""}
    Column{
        if(tab.isEmpty()){
            Column(edge.fillMaxWidth().verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(12.dp)){
                Text("Mis listas",Modifier.padding(top=22.dp),fontWeight=FontWeight.Black,fontSize=28.sp)
                Button({tab="Descargas"},Modifier.fillMaxWidth().height(56.dp),shape=shape){
                    Icon(Icons.Rounded.Download,null)
                    Text("Descargas",Modifier.padding(start=10.dp))
                }
                val icons=listOf(Icons.Rounded.Favorite,Icons.Rounded.PlayCircle,Icons.Rounded.CheckCircle,Icons.Rounded.Schedule)
                val palette=listOf(Color(0xffff6587),Color(0xff67baff),Color(0xff55dfaa),Color(0xffffba57))
                repeat(2){row->
                    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(12.dp)){
                        repeat(2){col->
                            val i=row*2+col
                            val label=labels[i]
                            val books=groups.getValue(label)
                            Box(Modifier.weight(1f).height(115.dp).clip(shape).background(slate).clickable{tab=label}){
                                books.firstOrNull()?.let{Poster(it,Modifier.align(Alignment.CenterEnd).width(78.dp).fillMaxHeight())}
                                Box(Modifier.matchParentSize().background(Brush.horizontalGradient(listOf(slate,slate.copy(.9f),palette[i].copy(.14f)))))
                                Column(Modifier.padding(14.dp).fillMaxHeight(),verticalArrangement=Arrangement.SpaceBetween){
                                    Row(verticalAlignment=Alignment.CenterVertically){
                                        Icon(icons[i],null,tint=palette[i])
                                        Text(" "+books.size,fontSize=24.sp,fontWeight=FontWeight.Black)
                                    }
                                    Text(label,fontWeight=FontWeight.SemiBold)
                                }
                            }
                        }
                    }
                }
                val total=groups.values.flatten().distinctBy{it.id}
                Text(total.size.toString()+" animes únicos    ·    ≈ "+total.sumOf{it.count.coerceAtLeast(0)}*24/60+" h",Modifier.fillMaxWidth().clip(shape).background(slate).padding(16.dp),fontWeight=FontWeight.Bold)
                Note("Duración del catálogo guardado a 24 min por episodio conocido.")
                Row(horizontalArrangement=Arrangement.spacedBy(12.dp)){
                    for(label in listOf("Lecturas","Historial"))OutlinedButton({tab=label},Modifier.weight(1f)){Text(label)}
                }
            }
            return
        }
        Row(edge.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
            IconButton({tab=""}){Icon(Icons.Rounded.ArrowBack,"Mis listas")}
            Text(tab,fontSize=20.sp,fontWeight=FontWeight.Bold)
        }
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
            val list=groups[tab]?:history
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
