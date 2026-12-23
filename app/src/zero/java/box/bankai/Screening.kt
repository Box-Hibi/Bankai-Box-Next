package box.bankai

import android.app.PictureInPictureParams
import android.content.Context
import android.net.ConnectivityManager
import android.view.ViewGroup
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.*
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.*
import androidx.media3.common.*
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.*
import androidx.media3.exoplayer.source.*
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.*

private val formats=android.util.LruCache<String,String>(90)
private val probeHttp by lazy {
    mediaClient.newBuilder().addInterceptor{chain->
        val response=chain.proceed(chain.request())
        if(response.isSuccessful){
            val url=chain.request().url.toString()
            val mime=response.header("Content-Type").orEmpty().lowercase()
            val path=response.request.url.encodedPath.lowercase()
            val type=when{
                "mpegurl" in mime || path.endsWith(".m3u8")->"application/x-mpegURL"
                "dash+xml" in mime || path.endsWith(".mpd")->"application/dash+xml"
                ("octet-stream" in mime || "text/plain" in mime) && response.peekBody(12).string().trimStart().startsWith("#EXTM3U")->"application/x-mpegURL"
                else->null
            }
            if(type!=null)formats.put(url,type)
        }
        response
    }.build()
}
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
private fun buildSource(ctx:Context,item:SourceVideo,external:Int):MediaSource{
    val p=item.data
    val http=OkHttpDataSource.Factory(probeHttp).setDefaultRequestProperties(p.headers.orEmpty())
    val factory=DefaultMediaSourceFactory(DefaultDataSource.Factory(ctx,http))
    val subs=p.subtitles.orEmpty().map{t->
        MediaItem.SubtitleConfiguration.Builder(android.net.Uri.parse(t.url))
            .setMimeType(when(t.url.substringBefore('?').substringAfterLast('.').lowercase()){
                "srt"->MimeTypes.APPLICATION_SUBRIP
                "ass","ssa"->MimeTypes.TEXT_SSA
                else->MimeTypes.TEXT_VTT
            }).setLanguage(t.language).setLabel(t.language).build()
    }
    val main=factory.createMediaSource(MediaItem.Builder().setMediaId(p.id).setUri(p.video).apply{formats.get(p.video)?.let{setMimeType(it)}}.setSubtitleConfigurations(subs).build())
    val sound=p.audios.orEmpty().getOrNull(external)?:return main
    return MergingMediaSource(true,FilteringMediaSource(main,setOf(C.TRACK_TYPE_VIDEO,C.TRACK_TYPE_TEXT,C.TRACK_TYPE_METADATA)),
        FilteringMediaSource(factory.createMediaSource(MediaItem.fromUri(sound.url)),C.TRACK_TYPE_AUDIO))
}

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable
fun Screening(vm:EngineZero,item:SourceVideo){
    val a=LocalActivity.current as MainActivity
    val prefer=item.language
    var current by remember{mutableStateOf(item)}
    var following by remember{mutableStateOf<SourceVideo?>(null)}
    var external by remember{mutableIntStateOf(item.data.audios.orEmpty().indexOfFirst{langOf(it.language)==prefer})}
    var controls by remember{mutableStateOf(true)}
    var buffering by remember{mutableStateOf(true)}
    var picker by remember{mutableStateOf(false)}
    var waiting by remember{mutableStateOf(false)}
    var chosen by remember{mutableStateOf("")}
    var ending by remember{mutableIntStateOf(0)}
    var cancelled by remember{mutableStateOf(false)}
    val player=remember{
        ExoPlayer.Builder(a,DefaultRenderersFactory(a).setEnableDecoderFallback(true))
            .setLoadControl(DefaultLoadControl.Builder().setBufferDurationsMs(14000,55000,1000,2600).setTargetBufferBytes(42*1024*1024).build())
            .build().apply{
                setAudioAttributes(AudioAttributes.DEFAULT,true)
                setHandleAudioBecomingNoisy(true)
                trackSelectionParameters=trackSelectionParameters.buildUpon()
                    .setPreferredAudioLanguages(*when(prefer){1->arrayOf("es-419","es-MX","es");0->arrayOf("es-ES","es");2->arrayOf("ja","jpn");4->arrayOf("es","spa");else->emptyArray<String>()})
                    .setPreferredTextLanguages("es","es-419")
                    .setMaxVideoSize(Int.MAX_VALUE,vm.quality.takeIf{it>0}?:Int.MAX_VALUE)
                    .build()
            }
    }
    fun save(done:Boolean=false){vm.rememberTime(current,player.currentPosition,player.duration,done)}
    fun start(at:Long){
        following=null
        try{
            player.setMediaSource(buildSource(a,current,external),at.coerceAtLeast(0))
            player.prepare();player.play()
        }catch(_:Exception){vm.fail(item,current)}
    }
    val view=remember{
        PlayerView(a).apply{
            layoutParams=ViewGroup.LayoutParams(-1,-1)
            this.player=player
            keepScreenOn=true
            setControllerVisibilityListener(PlayerView.ControllerVisibilityListener{controls=it==android.view.View.VISIBLE})
        }
    }
    DisposableEffect(player){
        val system=WindowCompat.getInsetsController(a.window,a.window.decorView)
        system.hide(WindowInsetsCompat.Type.systemBars())
        system.systemBarsBehavior=androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        val listener=object:Player.Listener{
            override fun onRenderedFirstFrame(){vm.healthy(current);android.util.Log.i("SoraPlayer","Primer fotograma")}
            override fun onPlaybackStateChanged(state:Int){
                if(state==Player.STATE_READY){if(current.identity!="local" && !player.currentTracks.isTypeSelected(C.TRACK_TYPE_AUDIO)){vm.fail(item,current);return};android.util.Log.i("SoraPlayer","Preparado")}
                buffering=state==Player.STATE_BUFFERING
                if(state==Player.STATE_ENDED){
                    save(true)
                    if(vm.auto && vm.after(current)!=null && !cancelled)ending=5
                }
            }
            override fun onMediaItemTransition(media:MediaItem?,reason:Int){
                val next=following ?:return
                if(reason==Player.MEDIA_ITEM_TRANSITION_REASON_AUTO && media?.mediaId==next.data.id){
                    val previous=player.currentTimeline.getWindow((player.currentMediaItemIndex-1).coerceAtLeast(0),Timeline.Window()).durationMs
                    if(previous>0)vm.rememberTime(current,previous,previous,true)
                    current=next;following=null;external=-1
                    if(player.currentMediaItemIndex>0)player.removeMediaItem(0)
                }
            }
            override fun onTracksChanged(tracks:Tracks){
                val group=tracks.groups.firstOrNull{it.type==C.TRACK_TYPE_AUDIO && it.isSelected} ?:return
                val i=(0 until group.length).firstOrNull{group.isTrackSelected(it)} ?:return
                val tag=current.data.audios.orEmpty().getOrNull(external)?.language ?: group.getTrackFormat(i).language.orEmpty()
                val lang=langOf(tag)
                chosen=if(lang>=0)languageNames[lang] else if(tag=="es")"Español" else "Audio del video"

            }
            override fun onPlayerError(error:PlaybackException){
                val at=player.currentPosition
                save()
                if(external>=0 && current.identity=="local"){external=-1;start(at)}
                else vm.fail(item,current)
            }
        }
        val observer=LifecycleEventObserver{_,event->if(event==Lifecycle.Event.ON_STOP){ending=0;player.pause();save()}}
        player.addListener(listener)
        a.lifecycle.addObserver(observer)
        val last=vm.progress.firstOrNull{it.show.id==item.show.id && it.key==episodeKey(item.episode.part) && !it.done}
        start(last?.position?:0)
        onDispose{
            save(player.playbackState==Player.STATE_ENDED)
            a.lifecycle.removeObserver(observer);player.removeListener(listener)
            view.player=null;player.release()
            system.show(WindowInsetsCompat.Type.systemBars())
        }
    }
    LaunchedEffect(buffering,current){
        waiting=false
        if(buffering){delay(4500);waiting=true}
    }
    LaunchedEffect(ending){
        if(ending>0){delay(1000);if(player.playbackState!=Player.STATE_ENDED)ending=0 else if(ending==1){ending=0;vm.after(current)?.let{vm.play(current.show,it)}}else ending--}
    }
    LaunchedEffect(current){
        var attempted=false
        val next=vm.after(current)
        while(isActive){
            delay(4000)
            if(!player.isPlaying)continue
            save()
            if(next!=null && vm.preload && !attempted && current.identity!="local" &&
                player.duration-player.currentPosition in 2000L..70000L && player.totalBufferedDuration>=minOf(5000L,player.duration-player.currentPosition-500L) &&
                (!vm.wifi || a.getSystemService(ConnectivityManager::class.java)?.isActiveNetworkMetered==false)){
                attempted=true
                val nextVideo=vm.prepare(current.show,next,prefer)?:continue
                ensureActive()
                if(vm.auto && player.playbackState!=Player.STATE_ENDED && nextVideo.data.audios.isNullOrEmpty()){
                    runCatching{player.addMediaSource(buildSource(a,nextVideo,-1));following=nextVideo}
                }
            }
        }
    }
    Box(Modifier.fillMaxSize().background(Color.Black)){
        AndroidView(factory={view},modifier=Modifier.fillMaxSize())
        if(buffering)CircularProgressIndicator(Modifier.align(Alignment.Center))
        if(controls || waiting)Row(Modifier.align(Alignment.TopCenter).fillMaxWidth().background(androidx.compose.ui.graphics.Brush.verticalGradient(listOf(Color.Black.copy(.86f),Color.Transparent))).statusBarsPadding().padding(8.dp),verticalAlignment=Alignment.CenterVertically){
            IconButton({vm.back()}){Icon(Icons.Rounded.ArrowBack,"Cerrar video")}
            Column(Modifier.weight(1f)){Text(current.show.title,maxLines=1,fontWeight=androidx.compose.ui.text.font.FontWeight.Bold);Note(current.episode.part.title+" · "+chosen)}
            IconButton({picker=true}){Icon(Icons.Rounded.Tune,"Reproducción")}
            IconButton({runCatching{a.enterPictureInPictureMode(PictureInPictureParams.Builder().build())}}){Icon(Icons.Rounded.PictureInPictureAlt,"Ventana flotante")}
        }
        if(waiting)Button({vm.fail(item,current)},Modifier.align(Alignment.Center).padding(top=108.dp)){Text("Probar otro enlace")}
        if(ending>0)Button({ending=0;cancelled=true},Modifier.align(Alignment.Center)){Text("Siguiente en $ending s · Cancelar")}
        if(picker)AlertDialog(onDismissRequest={picker=false},containerColor=slate,title={Text("Controles de video")},text={
            Column(Modifier.verticalScroll(rememberScrollState())){
                Text("Velocidad",color=lilac)
                var speed by remember{mutableStateOf(player.playbackParameters.speed)}
                Pills(listOf("0.75","1.0","1.25","1.5","2.0"),speed.toString()){speed=it.toFloat();player.setPlaybackSpeed(speed)}
                Text("Calidad máxima",color=lilac)
                Pills(listOf("Auto","480","720","1080","2160"),if(vm.quality==0)"Auto" else vm.quality.toString()){label->
                    vm.quality=label.toIntOrNull()?:0
                    vm.config()
                    player.trackSelectionParameters=player.trackSelectionParameters.buildUpon().setMaxVideoSize(Int.MAX_VALUE,vm.quality.takeIf{it>0}?:Int.MAX_VALUE).build()
                }
                TextButton({player.trackSelectionParameters=player.trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_TEXT,!player.trackSelectionParameters.disabledTrackTypes.contains(C.TRACK_TYPE_TEXT)).build();picker=false}){Text("Activar o desactivar subtítulos")}
                if(current.identity!="local")TextButton({picker=false;vm.fail(item,current)}){Text("Probar otro servidor")}
            }
        },confirmButton={TextButton({picker=false}){Text("Cerrar")}})
    }
}

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
internal suspend fun verifyEdition(ctx:Context,item:SourceVideo,declared:Int,alternates:MutableSet<Int>):Int?=withContext(Dispatchers.Main.immediate){
    val lang=item.language
    val ext=item.data.audios.orEmpty().indexOfFirst{langOf(it.language)==lang}
    val p=ExoPlayer.Builder(ctx,DefaultRenderersFactory(ctx).setEnableDecoderFallback(true))
        .setLoadControl(DefaultLoadControl.Builder().setBufferDurationsMs(1000,3000,250,500).build()).build()
    try{
        p.volume=0f
        p.trackSelectionParameters=p.trackSelectionParameters.buildUpon()
            .setPreferredAudioLanguages(*when(lang){1->arrayOf("es-419","es-MX","es");0->arrayOf("es-ES","es");2->arrayOf("ja","jpn");4->arrayOf("es","spa");else->emptyArray<String>()})
            .setPreferredTextLanguages("es","es-419").build()
        val known=formats.get(item.data.video)
        p.setMediaSource(buildSource(ctx,item,ext))
        p.prepare()
        withTimeoutOrNull(8200){
            while(p.playerError==null && !(p.currentTracks.isTypeSelected(C.TRACK_TYPE_AUDIO) && p.currentTracks.isTypeSupported(C.TRACK_TYPE_VIDEO)) && p.playbackState!=Player.STATE_READY)delay(60)
            if(p.playerError!=null && known==null && formats.get(item.data.video)!=null){
                p.setMediaSource(buildSource(ctx,item,ext))
                p.prepare()
                while(p.playbackState!=Player.STATE_READY && p.playerError==null)delay(60)
            }
            android.util.Log.i("EditionCheck","tracks="+p.currentTracks.groups.size+" error="+p.playerError?.errorCodeName)
            val tracks=p.currentTracks
            val audio=tracks.groups.firstOrNull{it.type==C.TRACK_TYPE_AUDIO && it.isSelected}?:return@withTimeoutOrNull null
            val i=(0 until audio.length).firstOrNull{audio.isTrackSelected(it) && audio.isTrackSupported(it)}?:return@withTimeoutOrNull null
            if(ext<0 && p.playerError==null && tracks.isTypeSupported(C.TRACK_TYPE_VIDEO)){
                for(group in tracks.groups.filter{it.type==C.TRACK_TYPE_AUDIO}){
                    for(j in 0 until group.length)if(group.isTrackSupported(j)){
                        val code=langOf(group.getTrackFormat(j).language.orEmpty())
                        if(code>=0)alternates.add(code)
                    }
                }
            }
            val tag=audio.getTrackFormat(i).language.orEmpty().lowercase()
            val code=langOf(tag)
            val actual=when{
                code>=0->code
                tag in listOf("","und","es","spa") && ext>=0->lang
                tag in listOf("","und","es","spa") && declared>=0 && !(lang==2 && tag in listOf("es","spa"))->declared
                tag in listOf("es","spa")->4
                else->3
            }
            actual.takeIf{p.playerError==null && tracks.isTypeSupported(C.TRACK_TYPE_VIDEO)}
        }
    }finally{p.release()}
}
