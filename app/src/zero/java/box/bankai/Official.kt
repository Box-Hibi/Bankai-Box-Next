package box.bankai
import android.webkit.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.unit.dp

fun publisherPage(w:Work,p:Part):String?{
    val path=p.pageList.removePrefix("#")
    return when {
        w.source.contains(".mangaplus:") && path.matches(Regex("/viewer/[0-9]+")) -> "https://mangaplus.shueisha.co.jp"+path
        w.source.contains(".webtoons:") && path.startsWith("/es/") && "/viewer?" in path -> "https://www.webtoons.com"+path
        w.source.contains(".mangatoon:") && path.startsWith("/es/watch/") -> "https://mangatoon.mobi"+path
        else->null
    }
}

@android.annotation.SuppressLint("SetJavaScriptEnabled")
@Composable fun PublisherViewer(link:String,next:(()->Unit)?){
    val opener=LocalUriHandler.current
    val host=android.net.Uri.parse(link).host?:return
    var error by remember(link){mutableStateOf(false)}
    var loadingPercent by remember(link){mutableIntStateOf(0)}
    var attempt by remember(link){mutableIntStateOf(0)}
    var view by remember(link,attempt){mutableStateOf<WebView?>(null)}
    DisposableEffect(link,attempt){onDispose{view?.stopLoading();view?.destroy();view=null}}
    Column(Modifier.fillMaxSize()){
        Row(Modifier.fillMaxWidth().padding(horizontal=10.dp),horizontalArrangement=Arrangement.SpaceBetween){
            TextButton({runCatching{opener.openUri(link)}}){Text("Abrir en navegador")}
            if(next!=null)TextButton(next){Text("Siguiente capítulo")}
        }
        if(loadingPercent<100 && !error)LinearProgressIndicator(progress={loadingPercent/100f},modifier=Modifier.fillMaxWidth())
        if(error)TextButton({error=false;attempt++}){Text("El sitio no respondió · Reintentar")}
        key(link,attempt){
            AndroidView<android.view.View>(modifier=Modifier.fillMaxSize(),factory={ctx->
                val web=try{WebView(ctx)}catch(_:RuntimeException){
                    return@AndroidView android.widget.Button(ctx).apply{
                        text="Abrir el capítulo en el navegador"
                        setOnClickListener{runCatching{opener.openUri(link)}}
                    }
                }
                web.apply{
                    view=this
                    settings.apply{
                        allowFileAccess=false;allowContentAccess=false
                        mixedContentMode=WebSettings.MIXED_CONTENT_NEVER_ALLOW
                        javaScriptEnabled=true;domStorageEnabled=true
                        javaScriptCanOpenWindowsAutomatically=false
                        setSupportMultipleWindows(false)
                    }
                    webChromeClient=object:WebChromeClient(){
                        override fun onProgressChanged(v:WebView?,value:Int){loadingPercent=value}
                    }
                    webViewClient=object:WebViewClient(){
                        override fun shouldOverrideUrlLoading(v:WebView,r:WebResourceRequest):Boolean{
                            return r.url.scheme!="https" || r.url.host!=host
                        }
                        override fun onReceivedError(v:WebView,r:WebResourceRequest,e:WebResourceError){if(r.isForMainFrame)error=true}
                        override fun onReceivedHttpError(v:WebView,r:WebResourceRequest,e:WebResourceResponse){if(r.isForMainFrame)error=true}
                        override fun onPageFinished(v:WebView,url:String){
                            android.util.Log.i("BankaiReader","Visor abierto "+host)
                        }
                        override fun onRenderProcessGone(v:WebView,d:RenderProcessGoneDetail):Boolean{error=true;return true}
                    }
                    loadUrl(link)
                }
            })
        }
    }
}