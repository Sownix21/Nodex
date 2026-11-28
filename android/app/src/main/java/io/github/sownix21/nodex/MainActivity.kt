package io.github.sownix21.nodex

import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jcraft.jsch.Session
import kotlinx.coroutines.*
import java.util.Locale

val Ink = Color(0xff09151c)
val Mint = Color(0xff9ce6d7)
val Muted = Color(0xffa3b8bf)
private val Iris = Color(0xffaaa9f2)
class MainActivity : ComponentActivity() {
    private var foreground by mutableStateOf(false)
    override fun onStart() { super.onStart(); foreground = true }
    override fun onStop() { foreground = false; super.onStop() }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        val vault = Vault(this)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(primary = Mint, secondary = Iris, background = Ink,
                surface = Color(0xff142730), onSurface = Color(0xffebf3f3), onPrimary = Ink)) {
                Workspace(vault, foreground)
            }
        }
    }
}

@Composable fun Glass(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val shape = RoundedCornerShape(22.dp)
    Column(modifier.fillMaxWidth().clip(shape)
        .background(Brush.linearGradient(listOf(Color.White.copy(alpha=.085f), Color.White.copy(alpha=.027f))))
        .border(1.dp, Color.White.copy(alpha=.13f),shape).padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp), content = content)
}

@Composable private fun Workspace(vault: Vault, foreground: Boolean) {
    var data by remember { mutableStateOf<Vault.Inventory?>(null) }
    var error by remember { mutableStateOf("") }
    var host by remember { mutableStateOf<Host?>(null) }
    var editing by remember { mutableStateOf<Host?>(null) }
    var removing by remember { mutableStateOf<Host?>(null) }
    var review by remember { mutableStateOf<IdentityReview?>(null) }
    var session by remember { mutableStateOf<Session?>(null) }
    var attempt by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var filter by remember { mutableStateOf("") }
    var tab by remember { mutableStateOf("Overview") }
    var samples by remember { mutableStateOf(emptyList<Sample>()) }
    var metricsError by remember { mutableStateOf("") }
    LaunchedEffect(Unit) {
        try { data = withContext(Dispatchers.IO) { vault.read() } }
        catch (e: Exception) { error = "Cannot open the encrypted inventory. " + e.localizedMessage }
    }
    fun save(next: Vault.Inventory): Boolean {
        return try { vault.write(next); data = next; true }
        catch (e: Exception) { error = "Cannot save inventory. " + e.localizedMessage; false }
    }
    fun select(next: Host?) {
        host = next; tab = "Overview"; review = null; error = ""; samples = emptyList(); metricsError = ""
    }
    BackHandler(host != null && editing == null && review == null) { select(null) }
    val visible by rememberUpdatedState(foreground)
    LaunchedEffect(host, attempt) {
        val target = host ?: return@LaunchedEffect
        val pin = data?.pins?.get(target.endpoint)
        var opened: Session? = null
        try {
            busy = true; session = null; review = null; error = ""; samples = emptyList()
            withContext(Dispatchers.IO) { opened = connect(target, pin) }
            session = opened; busy = false
            var previous: Sample? = null
            while (isActive) {
                if (!visible) { previous=null; delay(500); continue }
                check(opened!!.isConnected) { "Connection closed" }
                try {
                    val point = withContext(Dispatchers.IO) { readSample(opened!!, previous) }
                    samples = (samples + point).takeLast(48); previous = point; metricsError = ""
                } catch (e: CancellationException) { throw e }
                catch (e: Exception) { metricsError = "Linux metrics unavailable"; previous = null; samples = emptyList() }
                delay(4000)
            }
        } catch (e: CancellationException) { throw e }
        catch (e: IdentityReview) { review = e }
        catch (e: Exception) { error = e.localizedMessage ?: "SSH connection failed" }
        finally { opened?.disconnect(); session = null; busy = false }
    }
    Box(Modifier.fillMaxSize().background(Brush.linearGradient(listOf(Color(0xff153740), Ink, Color(0xff191c30))))
        .safeDrawingPadding().imePadding().padding(horizontal = 18.dp)) {
        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(Modifier.fillMaxWidth().padding(top=14.dp), verticalAlignment=Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(if (host == null) "Nodex" else host!!.name, fontWeight=FontWeight.SemiBold, fontSize=28.sp, color=Color.White)
                    Text(host?.let { "${it.user}@${it.address} · ${it.port}" } ?: "SSH workspace", color=Muted, fontSize=13.sp)
                }
                if (host == null) Button(enabled=data!=null, onClick={ editing=Host() }) { Text("Add host") }
                else TextButton(onClick={ select(null) }) { Text("Hosts") }
            }
            if (error.isNotBlank()) Glass {
                SelectionContainer { Text(error, color=MaterialTheme.colorScheme.error) }
                if (host!=null) TextButton(onClick={ attempt++ }) { Text("Reconnect") }
            }
            val inventory = data
            val selected = host
            if (selected == null && inventory != null) {
                if (inventory.hosts.isEmpty()) Glass(Modifier.padding(top=26.dp)) {
                    Text("No hosts yet", fontSize=23.sp, fontWeight=FontWeight.SemiBold, color=Color.White)
                    Text("Add a Linux host to open a terminal, browse files, and see its live metrics.", color=Muted)
                } else {
                    if (inventory.hosts.size > 1) OutlinedTextField(filter, { filter=it }, Modifier.fillMaxWidth(),
                        singleLine=true, label={ Text("Find a host") })
                    LazyColumn(verticalArrangement=Arrangement.spacedBy(10.dp)) {
                        items(inventory.hosts.filter { it.name.contains(filter,true) || it.address.contains(filter,true) },key={it.id}) { item ->
                            Glass(Modifier.clickable { select(item) }) {
                                Text(item.name, color=Color.White, fontSize=18.sp, fontWeight=FontWeight.SemiBold)
                                Text("${item.user}@${item.address} · ${item.port}",color=Muted,fontFamily=FontFamily.Monospace,fontSize=12.sp)
                                Row {
                                    TextButton(onClick={ select(item) }) { Text("Connect") }
                                    TextButton(onClick={ editing=item }) { Text("Edit") }
                                    TextButton(onClick={ removing=item }) { Text("Remove") }
                                }
                            }
                        }
                    }
                }
            } else if (selected != null) {
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                val active = session
                if (active != null) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement=Arrangement.SpaceBetween) {
                        listOf("Overview","Terminal","Files").forEach { name ->
                            FilterChip(tab==name,{tab=name},{ Text(name) })
                        }
                    }
                    when(tab) {
                        "Overview" -> Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(12.dp)) {
                            Glass {
                                Text("Connected", color=Mint)
                                Text(active.serverVersion, color=Muted, fontFamily=FontFamily.Monospace, fontSize=12.sp)
                            }
                            Glass {
                                Text("Live usage", color=Color.White, fontSize=18.sp)
                                val last=samples.lastOrNull()
                                Text("CPU  ${percent(last?.cpu)}     RAM  ${percent(last?.ram)}", color=Muted)
                                UsageChart(samples)
                                Text(metricsError.ifBlank { if (samples.size < 2) "Waiting for samples" else "CPU in mint · RAM in lavender" }, color=Muted,fontSize=12.sp)
                            }
                        }
                        "Terminal" -> TerminalPane(active)
                        "Files" -> FilesPane(active)
                    }
                }
            }
        }
    }
    editing?.let { original -> HostEditor(original, { editing=null }, { updated ->
        val inventory=data ?: return@HostEditor
        if (save(inventory.copy(hosts=if(inventory.hosts.any { it.id==updated.id }) inventory.hosts.map { if(it.id==updated.id) updated else it } else inventory.hosts + updated))) editing=null
    }) }
    removing?.let { target -> AlertDialog(onDismissRequest={removing=null}, title={Text("Remove ${target.name}?")},
        text={Text("This removes the saved connection from this device.")}, confirmButton={TextButton(onClick={
            data?.let { if(save(it.copy(hosts=it.hosts.filterNot { h -> h.id==target.id }))) removing=null }
        }){Text("Remove")}}, dismissButton={TextButton(onClick={removing=null}){Text("Cancel")}}) }
    review?.let { identity ->
        AlertDialog(onDismissRequest={select(null)},title={Text(if(identity.changed) "Host key changed" else "Verify host key")},
            text={Column { Text("Compare this SHA256 fingerprint with the host’s console before connecting.")
                SelectionContainer { Text(identity.fingerprint, fontFamily=FontFamily.Monospace, color=Mint) } }},
            confirmButton={TextButton(onClick={ val target=host; val inventory=data
                if(target!=null && inventory!=null && save(inventory.copy(pins=inventory.pins+(target.endpoint to identity.line)))) { review=null; attempt++ }
            }) { Text("Verified · connect") }}, dismissButton={TextButton(onClick={select(null)}) { Text("Cancel") }})
    }
}

private fun percent(n: Float?) = n?.let { String.format(Locale.getDefault(),"%.1f%%",it) } ?: "—"

@Composable private fun UsageChart(samples: List<Sample>) {
    Canvas(Modifier.fillMaxWidth().height(135.dp)) {
        for (i in 0..4) drawLine(Color.White.copy(alpha=.08f), Offset(0f,size.height*i/4),Offset(size.width,size.height*i/4))
        if(samples.size<2) return@Canvas
        val start=samples.first().at; val span=(samples.last().at-start).coerceAtLeast(1)
        fun plot(color: Color, value: (Sample)->Float?) {
            var previous: Offset?=null
            samples.forEach { s ->
                val point=value(s)?.let { Offset(size.width*(s.at-start)/span, size.height*(1f-it.coerceIn(0f,100f)/100f)) }
                if(previous!=null && point!=null) drawLine(color,previous!!,point,2.dp.toPx())
                previous=point
            }
        }
        plot(Mint) { it.cpu }; plot(Iris) { it.ram }
    }
}

@Composable private fun HostEditor(initial: Host, close: ()->Unit, save: (Host)->Unit) {
    var h by remember(initial) { mutableStateOf(initial) }
    var port by remember { mutableStateOf(h.port.toString()) }
    var error by remember { mutableStateOf("") }
    val context=LocalContext.current
    val scope=rememberCoroutineScope()
    val keyPicker=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if(uri!=null) scope.launch { try {
            val key=withContext(Dispatchers.IO) { context.contentResolver.openInputStream(uri)!!.bufferedReader().use {
                val chars=CharArray(65537); var used=0
                while(used < chars.size) { val n=it.read(chars,used,chars.size-used); if(n<0) break; used+=n }
                require(used in 1..65536) { "Select a private key under 64 KiB" }; String(chars,0,used)
            } }; h=h.copy(privateKey=key); error=""
        } catch(e:Exception) { error=e.localizedMessage.orEmpty() } }
    }
    AlertDialog(onDismissRequest=close,title={Text(if(initial.address.isEmpty()) "Add host" else "Edit host")},
        text={Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(5.dp)) {
            OutlinedTextField(h.name,{h=h.copy(name=it)},label={Text("Display name")},singleLine=true)
            OutlinedTextField(h.address,{h=h.copy(address=it)},label={Text("Hostname or IP")},singleLine=true)
            OutlinedTextField(port,{port=it},label={Text("Port")},singleLine=true,keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Number))
            OutlinedTextField(h.user,{h=h.copy(user=it)},label={Text("Username")},singleLine=true)
            OutlinedTextField(h.password,{h=h.copy(password=it)},label={Text(if(h.privateKey.isBlank()) "Password" else "Key passphrase")},singleLine=true,
                visualTransformation=PasswordVisualTransformation(),keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Password))
            TextButton(onClick={keyPicker.launch(arrayOf("*/*"))}) { Text(if(h.privateKey.isBlank()) "Choose private key" else "Replace private key") }
            if(h.privateKey.isNotBlank()) TextButton(onClick={h=h.copy(privateKey="")}) { Text("Use password instead") }
            if(error.isNotBlank()) Text(error,color=MaterialTheme.colorScheme.error)
        }},dismissButton={TextButton(onClick=close){Text("Cancel")}},confirmButton={
            TextButton(enabled=h.address.isNotBlank() && h.user.isNotBlank() && port.toIntOrNull() in 1..65535,onClick={
                val address=h.address.trim().removeSurrounding("[","]")
                save(h.copy(address=address,user=h.user.trim(),port=port.toInt(),name=h.name.trim().ifBlank{address}))
            }) { Text("Save host") }
        })
}
