package io.github.sownix21.nodex

import android.annotation.SuppressLint
import android.webkit.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import android.util.Base64
import com.jcraft.jsch.ChannelShell
import com.jcraft.jsch.Session
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import org.json.JSONObject
import java.io.ByteArrayInputStream

private class ShellInput {
    val keys = Channel<String>(128)
    @Volatile var shell: ChannelShell? = null
    @JavascriptInterface fun input(text: String) { keys.trySend(text) }
    @JavascriptInterface fun resize(cols: Int, rows: Int) {
        shell?.setPtySize(cols.coerceIn(8,500), rows.coerceIn(2,200),0,0)
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable fun TerminalPane(session: Session) {
    val bridge = remember(session) { ShellInput() }
    var web by remember { mutableStateOf<WebView?>(null) }
    var loaded by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    var attempt by remember { mutableIntStateOf(0) }
    Column(Modifier.fillMaxSize()) {
        if (error.isNotEmpty()) TextButton(onClick={attempt++}) { Text("$error · Reopen") }
        Row {
            listOf("Esc" to "\u001b","Tab" to "\t","Ctrl C" to "\u0003","↑" to "\u001b[A","↓" to "\u001b[B").forEach { (label, key) ->
                TextButton(onClick={bridge.keys.trySend(key)}) { Text(label) }
            }
        }
        AndroidView(modifier=Modifier.fillMaxSize(), factory={context ->
            WebView(context).apply {
                setBackgroundColor(android.graphics.Color.rgb(8,18,24))
                settings.javaScriptEnabled=true
                settings.allowFileAccess=false
                settings.allowContentAccess=false
                settings.blockNetworkLoads=true
                addJavascriptInterface(bridge,"NodexTerminal")
                webViewClient=object:WebViewClient(){
                    override fun shouldOverrideUrlLoading(view:WebView,request:WebResourceRequest)=true
                    override fun shouldInterceptRequest(view:WebView,request:WebResourceRequest):WebResourceResponse {
                        val url=request.url
                        val name=url.path?.removePrefix("/")
                        val mime=when(name) { "terminal.html"->"text/html"; "xterm.js","addon-fit.js","terminal.js"->"application/javascript"; "xterm.css"->"text/css"; else->null }
                        if(url.scheme!="https" || url.host!="appassets.androidplatform.net" || mime==null)
                            return WebResourceResponse("text/plain","utf-8",403,"Forbidden",emptyMap(),ByteArrayInputStream(byteArrayOf()))
                        return WebResourceResponse(mime,"utf-8",context.assets.open(name!!))
                    }
                    override fun onPageFinished(view: WebView,url:String) { loaded=true }
                }
                web=this
                loadUrl("https://appassets.androidplatform.net/terminal.html")
            }
        })
    }
    LaunchedEffect(loaded,session,attempt) {
        if(!loaded) return@LaunchedEffect
        error=""
        var ch:ChannelShell?=null
        try {
            withContext(Dispatchers.IO) {
                val shell=session.openChannel("shell") as ChannelShell
                ch=shell
                shell.setPtyType("xterm-256color")
                val input=shell.inputStream; val output=shell.outputStream
                shell.connect(10000); bridge.shell=shell
                withContext(Dispatchers.Main) { web?.evaluateJavascript("fitShell()",null) }
                coroutineScope {
                    val writer=launch { for(text in bridge.keys) { output.write(text.toByteArray()); output.flush() } }
                    try {
                        val bytes=ByteArray(8192)
                        while(isActive && (!shell.isClosed || input.available()>0)) {
                            if(input.available()==0) { delay(24); continue }
                            val n=input.read(bytes); if(n<0) break
                            val str=Base64.encodeToString(bytes,0,n,Base64.NO_WRAP)
                            withContext(Dispatchers.Main) { web?.evaluateJavascript("receive("+JSONObject.quote(str)+")",null) }
                        }
                    } finally { writer.cancel() }
                }
            }
            error="Shell closed"
        } catch(e:CancellationException) { throw e } catch(e:Exception) {error=e.localizedMessage ?: "SSH shell failed"}
        finally {bridge.shell=null; ch?.disconnect()}
    }
    DisposableEffect(Unit) { onDispose { bridge.keys.close(); bridge.shell?.disconnect(); web?.apply { removeJavascriptInterface("NodexTerminal"); destroy() } } }
}
