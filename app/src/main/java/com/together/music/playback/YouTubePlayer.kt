package com.together.music.playback

import android.annotation.SuppressLint
import android.webkit.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import org.json.JSONObject

class PlayerController {
    internal var webView: WebView? = null
    internal var ready = false
    fun command(script: String) { if (ready) webView?.evaluateJavascript("if(window.player){$script}", null) }
    fun play() = command("player.playVideo();")
    fun pause() = command("player.pauseVideo();")
    fun seek(seconds: Float) = command("player.seekTo($seconds,true);")
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun YouTubePlayer(videoId: String, controller: PlayerController, modifier: Modifier, onTime: (Float, Float) -> Unit, onState: (Int) -> Unit, onError: (String) -> Unit, onMetadata: (String, String) -> Unit = { _, _ -> }) {
    val timeCallback by rememberUpdatedState(onTime)
    val stateCallback by rememberUpdatedState(onState)
    val errorCallback by rememberUpdatedState(onError)
    val metadataCallback by rememberUpdatedState(onMetadata)
    val currentId by rememberUpdatedState(videoId)
    val context = androidx.compose.ui.platform.LocalContext.current
    val view = remember {
        WebView.setWebContentsDebuggingEnabled(com.together.music.BuildConfig.DEBUG)
        WebView(context).apply {
            setBackgroundColor(android.graphics.Color.BLACK)
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.mediaPlaybackRequiresUserGesture = true
            webChromeClient = WebChromeClient()
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                    if (request?.isForMainFrame != true) return false
                    runCatching { context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, request.url)) }
                    return true
                }
                override fun onReceivedError(view: WebView?, request: WebResourceRequest?, error: WebResourceError?) {
                    if (request?.isForMainFrame == true) errorCallback("Player could not load. Check your internet connection.")
                }
            }
            addJavascriptInterface(object {
                @JavascriptInterface fun ready() { post { controller.ready = true; evaluateJavascript("player.cueVideoById(${JSONObject.quote(currentId)});", null) } }
                @JavascriptInterface fun time(position: Float, duration: Float) { post { timeCallback(position, duration) } }
                @JavascriptInterface fun state(state: Int) { post { stateCallback(state) } }
                @JavascriptInterface fun metadata(title: String, author: String) { post { metadataCallback(title, author) } }
                @JavascriptInterface fun error(code: Int) { post { errorCallback(when (code) {
                    100 -> "This video is unavailable or private. Choose another video."
                    101, 150 -> "This video does not allow embedded playback. Choose another video."
                    153 -> "YouTube rejected the player identity. This WebView embed needs further device validation."
                    else -> "YouTube player error $code. Try another video."
                }) } }
            }, "TogetherBridge")
            // Android app identity supplies the HTTPS base URL / Referer for embedded playback.
            val origin = "https://${context.packageName}"
            loadDataWithBaseURL(origin, """
                <!doctype html><html><head><meta name="viewport" content="width=device-width,initial-scale=1"><meta name="referrer" content="strict-origin-when-cross-origin"></head>
                <body style="margin:0;background:black"><div id="player"></div>
                <script src="https://www.youtube.com/iframe_api"></script><script>
                var player;function onYouTubeIframeAPIReady(){player=new YT.Player('player',{width:'100%',height:'100%',playerVars:{playsinline:1,controls:1,origin:'$origin'},events:{onReady:function(){TogetherBridge.ready()},onStateChange:function(e){TogetherBridge.state(e.data)},onError:function(e){TogetherBridge.error(e.data)}}});}
                setInterval(function(){if(player&&player.getCurrentTime){TogetherBridge.time(player.getCurrentTime(),player.getDuration());var d=player.getVideoData();if(d){TogetherBridge.metadata(d.title||'',d.author||'');}}},750);
                </script><style>html,body,#player{width:100%;height:100%;}</style></body></html>
            """.trimIndent(), "text/html", "UTF-8", null)
        }.also { controller.webView = it }
    }
    LaunchedEffect(videoId) { controller.command("player.cueVideoById(${JSONObject.quote(videoId)});") }
    val owner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    DisposableEffect(owner, view) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_PAUSE) { controller.pause(); view.onPause() }
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) view.onResume()
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer); controller.ready = false; controller.webView = null; view.stopLoading(); view.removeJavascriptInterface("TogetherBridge"); view.destroy() }
    }
    AndroidView(factory = { view }, modifier = modifier)
}
