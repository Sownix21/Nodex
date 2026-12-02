package com.sonix21.nodex

import android.annotation.SuppressLint
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.webkit.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.jcraft.jsch.Channel as SshChannel
import com.jcraft.jsch.ChannelExec
import com.jcraft.jsch.ChannelShell
import com.jcraft.jsch.Session
import java.io.ByteArrayInputStream
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import org.json.JSONArray
import org.json.JSONObject

private class ShellInput(
    val initialized: () -> Unit,
    val failure: (String) -> Unit,
    val display: (JSONObject) -> Unit,
) {
    var latestFrame: JSONObject? = null
        private set

    @JavascriptInterface
    fun frame(json: String) {
        val screen = JSONObject(json)
        main.post {
            val lines = latestFrame?.getJSONArray("lines") ?: JSONArray()
            val count = screen.getInt("count")
            while (lines.length() > count) lines.remove(lines.length() - 1)
            val changes = screen.getJSONArray("changes")
            for (i in 0 until changes.length()) {
                val row = changes.getJSONArray(i)
                lines.put(row.getInt(0), row.getJSONArray(1))
            }
            screen.remove("changes")
            screen.put("lines", lines)
            latestFrame = screen
            display(screen)
        }
    }

    private val main = Handler(Looper.getMainLooper())
    val keys = Channel<String>(256)
    val credits = Channel<Unit>(4).apply { repeat(4) { trySend(Unit) } }

    @JavascriptInterface
    fun acknowledged() {
        credits.trySend(Unit)
    }

    @Volatile var cols = 80
    @Volatile var rows = 24
    @Volatile var shell: SshChannel? = null

    @JavascriptInterface
    fun ready() {
        main.post(initialized)
    }

    @JavascriptInterface
    fun failed(message: String) {
        main.post { failure(message.take(200)) }
    }

    @JavascriptInterface
    fun input(text: String) {
        keys.trySend(text)
    }

    @JavascriptInterface
    fun resize(c: Int, r: Int) {
        if (c < 2 || r < 2) return
        cols = c.coerceIn(8, 500)
        rows = r.coerceIn(2, 200)
        when (val ch = shell) {
            is ChannelExec -> ch.setPtySize(cols, rows, 0, 0)
            is ChannelShell -> ch.setPtySize(cols, rows, 0, 0)
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
internal fun rememberTerminalPane(
    session: Session,
    visible: Boolean,
    container: String = "",
    resume: Boolean = false,
    metrics: () -> Sample?,
): @Composable () -> Unit {
    val context = LocalContext.current
    var generation by remember { mutableIntStateOf(0) }
    return key(session, generation, container, resume) {
        var control by remember { mutableStateOf(false) }
        var ready by remember { mutableStateOf(false) }
        var problem by remember { mutableStateOf("") }
        var attached by remember { mutableStateOf(false) }
        var screenView by remember { mutableStateOf<TerminalGrid?>(null) }
        val bridge = remember {
            ShellInput({ ready = true }, { problem = it }, { screenView?.display(it) })
        }
        val web = remember {
            WebView(context).apply {
                isFocusable = false
                isFocusableInTouchMode = false
                importantForAccessibility =
                    android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
                settings.javaScriptEnabled = true
                settings.allowFileAccess = false
                settings.allowContentAccess = false
                setBackgroundColor(android.graphics.Color.rgb(8, 18, 24))
                addJavascriptInterface(bridge, "NodexTerminal")
                webViewClient =
                    object : WebViewClient() {
                        override fun shouldOverrideUrlLoading(
                            view: WebView,
                            request: WebResourceRequest,
                        ) = true

                        override fun shouldInterceptRequest(
                            view: WebView,
                            request: WebResourceRequest,
                        ): WebResourceResponse {
                            val uri = request.url
                            val path = uri.path?.removePrefix("/")
                            val mime =
                                when (path) {
                                    "terminal.html" -> "text/html"
                                    "terminal.js",
                                    "xterm.js" -> "application/javascript"
                                    else -> null
                                }
                            if (
                                uri.scheme == "https" &&
                                    uri.host == "appassets.androidplatform.net" &&
                                    mime != null
                            ) {
                                try {
                                    return WebResourceResponse(
                                        mime,
                                        "utf-8",
                                        context.assets.open(requireNotNull(path)),
                                    )
                                } catch (_: java.io.IOException) {}
                            }
                            return WebResourceResponse(
                                "text/plain",
                                "utf-8",
                                403,
                                "Forbidden",
                                emptyMap(),
                                ByteArrayInputStream(byteArrayOf()),
                            )
                        }
                    }
                loadUrl("https://appassets.androidplatform.net/terminal.html")
            }
        }
        DisposableEffect(web) {
            onDispose {
                bridge.keys.close()
                bridge.credits.close()
                web.removeJavascriptInterface("NodexTerminal")
                web.destroy()
            }
        }
        LaunchedEffect(ready) {
            if (!ready) {
                delay(12000)
                problem =
                    "Terminal renderer did not start. Check Android System WebView and reopen the shell."
            }
        }
        LaunchedEffect(visible, ready) {
            if (ready) {
                web.evaluateJavascript("setTerminalVisible($visible)", null)
                if (visible) screenView?.reportSize()
            }
        }
        LaunchedEffect(ready, session) {
            if (!ready) return@LaunchedEffect
            var ch: SshChannel? = null
            try {
                withContext(Dispatchers.IO) {
                    val shell: SshChannel =
                        if (container.isBlank() && !resume)
                            (session.openChannel("shell") as ChannelShell).apply {
                                setPty(true)
                                setPtyType("xterm-256color", bridge.cols, bridge.rows, 0, 0)
                            }
                        else
                            (session.openChannel("exec") as ChannelExec).apply {
                                setPty(true)
                                setPtyType("xterm-256color", bridge.cols, bridge.rows, 0, 0)
                                setCommand(
                                    if (container.isBlank())
                                        """if command -v tmux >/dev/null; then exec tmux new-session -A -s nodex; else exec "${'$'}{SHELL:-/bin/sh}" -l; fi"""
                                    else "docker exec -it " + shellArg(container) + " sh",
                                )
                            }
                    ch = shell
                    val input = shell.inputStream
                    val output = shell.outputStream
                    shell.connect(15000)
                    bridge.shell = shell
                    withContext(Dispatchers.Main) {
                        attached = true
                        screenView?.reportSize()
                    }
                    coroutineScope {
                        val writer = launch {
                            for (text in bridge.keys) {
                                output.write(text.toByteArray())
                                output.flush()
                            }
                        }
                        try {
                            val bytes = ByteArray(16384)
                            while (isActive) {
                                val n = runInterruptible { input.read(bytes) }
                                if (n < 0) break
                                bridge.credits.receive()
                                val b64 = Base64.encodeToString(bytes, 0, n, Base64.NO_WRAP)
                                withContext(Dispatchers.Main) {
                                    web.evaluateJavascript(
                                        "receive(" + JSONObject.quote(b64) + ")",
                                        null,
                                    )
                                }
                            }
                        } finally {
                            writer.cancel()
                        }
                    }
                }
                problem = "Shell closed"
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                problem = e.message ?: "Could not open SSH shell"
            } finally {
                bridge.shell = null
                withContext(NonCancellable + Dispatchers.IO) { ch?.disconnect() }
            }
        }
        AndroidView(modifier = Modifier.size(1.dp), factory = { web })
        val pane: @Composable () -> Unit = {
            key(bridge) {
                Column(Modifier.fillMaxSize().glassShell(RoundedCornerShape(24.dp)).padding(1.dp)) {
                    if (problem.isNotBlank()) {
                        Text(problem, color = MaterialTheme.colorScheme.error)
                        TextButton(onClick = { generation++ }) { Text("Reopen terminal") }
                    } else if (!attached) {
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                        Text(
                            if (ready) "Opening remote shell…" else "Starting terminal…",
                            color = Muted,
                        )
                    }
                    Box(Modifier.weight(1f).fillMaxWidth()) {
                        AndroidView(
                            modifier = Modifier.fillMaxSize(),
                            factory = { ctx ->
                                TerminalGrid(
                                        ctx,
                                        { input ->
                                            val key =
                                                if (
                                                    control &&
                                                        input.length == 1 &&
                                                        input[0].code in 32..127
                                                )
                                                    (input[0].uppercaseChar().code and 31)
                                                        .toChar()
                                                        .toString()
                                                else input
                                            control = false
                                            bridge.keys.trySend(key)
                                        },
                                        { c, r ->
                                            if (ready)
                                                web.evaluateJavascript("fitShell($c,$r)", null)
                                        },
                                        { delta ->
                                            web.evaluateJavascript("scrollShell($delta)", null)
                                        },
                                    )
                                    .also { grid ->
                                        screenView = grid
                                        bridge.latestFrame?.let(grid::display)
                                    }
                            },
                            onRelease = { if (screenView === it) screenView = null },
                        )
                    }
                    TerminalMetrics(metrics)
                    Row(
                        Modifier.fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        TextButton(
                            enabled = attached && problem.isBlank(),
                            onClick = {
                                val clip =
                                    context
                                        .getSystemService(
                                            android.content.ClipboardManager::class.java,
                                        )
                                        .primaryClip
                                if (clip != null && clip.itemCount > 0)
                                    screenView?.paste(clip.getItemAt(0).text?.toString().orEmpty())
                            },
                        ) {
                            Text("Paste", color = Mint)
                        }
                        FilterChip(
                            selected = control,
                            onClick = { control = !control },
                            enabled = attached && problem.isBlank(),
                            label = { Text("Ctrl") },
                        )
                        listOf(
                                "Esc" to "\u001b",
                                "Tab" to "\t",
                                "Ctrl C" to "\u0003",
                                "Ctrl D" to "\u0004",
                                "Home" to "\u001b[H",
                                "End" to "\u001b[F",
                                "PgUp" to "\u001b[5~",
                                "PgDn" to "\u001b[6~",
                                "↑" to "\u001b[A",
                                "↓" to "\u001b[B",
                                "←" to "\u001b[D",
                                "→" to "\u001b[C",
                            )
                            .forEach { (label, value) ->
                                TextButton(
                                    enabled = attached && problem.isBlank(),
                                    onClick = {
                                        if (
                                            value.length == 3 &&
                                                value.last() in "ABCD" &&
                                                value.startsWith("\u001b[")
                                        )
                                            screenView?.arrow(value.last())
                                        else bridge.keys.trySend(value)
                                    },
                                ) {
                                    Text(label, color = Mint)
                                }
                            }
                    }
                }
            }
        }
        pane
    }
}

@Composable
private fun TerminalMetrics(latest: () -> Sample?) {
    val sample = latest() ?: return
    HorizontalDivider(color = Rim)
    Row(
        Modifier.fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 12.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(15.dp),
    ) {
        Mono("CPU ${pct(sample.cpu)}", Mint)
        Mono("RAM ${pct(sample.ram)}", Iris)
        Mono("Disk ${pct(sample.disk)}")
        Mono("↓ ${rate(sample.rxRate)}")
    }
}
