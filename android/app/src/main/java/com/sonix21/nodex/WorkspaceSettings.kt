package com.sonix21.nodex

import android.util.Base64
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.*
import com.jcraft.jsch.Session
import kotlinx.coroutines.*
import org.json.JSONArray

@Composable
fun WorkspaceSettings(
    inv: Vault.Inventory,
    store: SessionStore,
    privacy: Boolean,
    setPrivacy: (Boolean) -> Unit,
    save: (Vault.Inventory) -> Boolean,
    close: () -> Unit,
) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("workspace", 0) }
    val scope = rememberCoroutineScope()
    val notifications =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    val latest by rememberUpdatedState(inv)
    var message by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var pass by remember { mutableStateOf("") }
    var mode by remember { mutableStateOf("") }
    var poll by remember { mutableIntStateOf(store.pollSeconds) }
    var threshold by remember { mutableIntStateOf(store.threshold) }
    val export =
        rememberLauncherForActivityResult(
            ActivityResultContracts.CreateDocument("application/octet-stream"),
        ) { uri ->
            val password = pass
            pass = ""
            mode = ""
            if (uri != null)
                scope.launch {
                    busy = true
                    try {
                        withContext(Dispatchers.IO) {
                            val bytes = Inventory.export(latest.hosts, password)
                            context.contentResolver.openOutputStream(uri, "wt")!!.use {
                                it.write(bytes)
                            }
                        }
                        message = "Encrypted inventory exported"
                    } catch (e: Exception) {
                        message = e.message.orEmpty()
                    } finally {
                        busy = false
                    }
                }
        }
    val import =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            val kind = mode
            val password = pass
            pass = ""
            mode = ""
            if (uri != null)
                scope.launch {
                    busy = true
                    try {
                        val hosts =
                            withContext(Dispatchers.IO) {
                                val bytes =
                                    context.contentResolver.openInputStream(uri)!!.use {
                                        it.bounded(8 * 1024 * 1024)
                                    }
                                if (kind == "Config")
                                    Inventory.config(bytes.toString(Charsets.UTF_8))
                                else Inventory.import(bytes, password)
                            }
                        val merged = latest.hosts.associateBy { it.id }.toMutableMap()
                        hosts.forEach { h ->
                            if (
                                kind != "Config" ||
                                    merged.values.none {
                                        it.address == h.address &&
                                            it.user == h.user &&
                                            it.port == h.port
                                    }
                            )
                                merged[h.id] = h
                        }
                        if (save(latest.copy(hosts = merged.values.toList()))) {
                            hosts.forEach { store.close(it.id) }
                            message =
                                "Read ${hosts.size} profiles. Review usernames and device-local keys before connecting."
                        }
                    } catch (e: Exception) {
                        message = e.message ?: "Incorrect passphrase or unreadable inventory"
                    } finally {
                        busy = false
                    }
                }
        }
    AlertDialog(
        onDismissRequest = { if (!busy) close() },
        title = { Text("Workspace settings") },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text("Monitoring interval", color = Paper)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(3, 5, 15).forEach { n ->
                        FilterChip(
                            poll == n,
                            {
                                poll = n
                                store.pollSeconds = n
                                prefs.edit().putInt("poll", n).apply()
                            },
                            { Text("${n}s") },
                        )
                    }
                }
                Text("Usage alert threshold", color = Paper)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(75, 85, 90).forEach { n ->
                        FilterChip(
                            threshold == n,
                            {
                                threshold = n
                                store.threshold = n
                                prefs.edit().putInt("threshold", n).apply()
                            },
                            { Text("${n}%") },
                        )
                    }
                }
                Row {
                    Text("Hide host addresses", Modifier.weight(1f))
                    Switch(privacy, setPrivacy)
                }
                Row {
                    Text("Keep SSH active in background", Modifier.weight(1f))
                    Switch(
                        store.keepAlive,
                        { on ->
                            store.keepAlive = on
                            prefs.edit().putBoolean("keepAlive", on).apply()
                            if (on && android.os.Build.VERSION.SDK_INT >= 33)
                                notifications.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                            if (!on || store.links.isNotEmpty()) SessionService.retain(context, on)
                        },
                    )
                }
                Row {
                    Text("Resume terminal with tmux", Modifier.weight(1f))
                    Switch(
                        store.tmux,
                        { on ->
                            store.tmux = on
                            prefs.edit().putBoolean("tmux", on).apply()
                        },
                    )
                }
                Text(
                    "tmux keeps the remote shell running through a network change when installed on the host.",
                    fontSize = 12.sp,
                    color = Muted,
                )
                HorizontalDivider(color = Rim)
                Text("Host inventory", color = Paper)
                TextButton(enabled = !busy, onClick = { mode = "Import" }) {
                    Text("Import encrypted inventory")
                }
                TextButton(
                    enabled = !busy && inv.hosts.isNotEmpty(),
                    onClick = { mode = "Export" },
                ) {
                    Text("Export encrypted inventory")
                }
                TextButton(
                    enabled = !busy,
                    onClick = {
                        mode = "Config"
                        import.launch(arrayOf("*/*"))
                    },
                ) {
                    Text("Import OpenSSH config")
                }
                if (busy) LinearProgressIndicator()
                if (message.isNotBlank()) Text(message, color = Mint)
            }
        },
        confirmButton = { TextButton(enabled = !busy, onClick = close) { Text("Done") } },
    )
    if (mode == "Export" || mode == "Import")
        AlertDialog(
            onDismissRequest = {
                mode = ""
                pass = ""
            },
            title = { Text(mode + " inventory") },
            text = {
                OutlinedTextField(
                    pass,
                    { pass = it },
                    label = { Text("Inventory passphrase") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                )
            },
            confirmButton = {
                TextButton(
                    enabled = pass.length >= 8,
                    onClick = {
                        if (mode == "Export") export.launch("nodex-inventory.zdsv")
                        else import.launch(arrayOf("*/*"))
                    },
                ) {
                    Text("Choose file")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        mode = ""
                        pass = ""
                    },
                ) {
                    Text("Cancel")
                }
            },
        )
}

@Composable
fun CommandPane(session: Session, vault: Vault) {
    val prefs = LocalContext.current.getSharedPreferences("command-library", 0)
    var snippets by remember { mutableStateOf(listOf<String>()) }
    var command by remember { mutableStateOf("") }
    var result by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) {
        prefs.getString("snippets", null)?.let {
            runCatching {
                val a =
                    JSONArray(
                        vault.decrypt(Base64.decode(it, Base64.DEFAULT)).toString(Charsets.UTF_8),
                    )
                snippets = List(a.length()) { i -> a.getString(i) }
            }
                .onFailure { result = "Cannot open saved snippets" }
        }
    }
    fun persist(values: List<String>) {
        val bytes = vault.encrypt(JSONArray(values).toString().toByteArray())
        if (
            prefs
                .edit()
                .putString("snippets", Base64.encodeToString(bytes, Base64.NO_WRAP))
                .commit()
        )
            snippets = values
    }
    Column(
        Modifier.verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        SectionTitle("Quick commands")
        Glass {
            OutlinedTextField(
                command,
                { command = it },
                Modifier.fillMaxWidth(),
                label = { Text("Shell command") },
                maxLines = 5,
            )
            Row {
                Button(
                    enabled = command.isNotBlank() && !busy,
                    onClick = {
                        val cmd = command
                        busy = true
                        scope.launch {
                            try {
                                result =
                                    withContext(Dispatchers.IO) { execute(session, cmd) }
                                        .ifBlank { "Command completed" }
                            } catch (e: Exception) {
                                result = e.message.orEmpty()
                            } finally {
                                busy = false
                            }
                        }
                    },
                ) {
                    Text("Run")
                }
                TextButton(
                    enabled = command.isNotBlank() && command !in snippets,
                    onClick = { persist((snippets + command).takeLast(50)) },
                ) {
                    Text("Save snippet")
                }
            }
        }
        SectionTitle("Command library")
        listOf("uptime", "df -h", "free -h").plus(snippets).distinct().forEach { s ->
            Glass(onClick = { command = s }) {
                Row {
                    Column(Modifier.weight(1f)) { Mono(s, Mint) }
                    if (s in snippets)
                        TextButton(onClick = { persist(snippets - s) }) { Text("Remove") }
                }
            }
        }
        if (busy) LinearProgressIndicator()
        if (result.isNotEmpty())
            Glass {
                Text("Output", color = Paper)
                Output(result)
            }
    }
}

@Composable
fun BroadcastPane(store: SessionStore, close: () -> Unit) {
    val scope = rememberCoroutineScope()
    var selected by remember { mutableStateOf(setOf<String>()) }
    var cmd by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = { if (!busy) close() },
        title = { Text("Broadcast command") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text("Choose the connected hosts for this command.", color = Muted)
                store.links.values
                    .filter { it.session != null }
                    .forEach { l ->
                        Row {
                            Checkbox(
                                l.host.id in selected,
                                { checked ->
                                    selected =
                                        if (checked) selected + l.host.id else selected - l.host.id
                                },
                            )
                            Text(l.host.name, Modifier.padding(top = 13.dp))
                        }
                    }
                OutlinedTextField(cmd, { cmd = it }, label = { Text("Command") }, enabled = !busy)
                if (busy) LinearProgressIndicator()
                if (result.isNotEmpty()) Output(result)
            }
        },
        confirmButton = {
            TextButton(
                enabled = !busy && cmd.isNotBlank() && selected.isNotEmpty(),
                onClick = { confirm = true },
            ) {
                Text("Review")
            }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = close) { Text("Close") } },
    )
    if (confirm)
        AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text("Run on ${selected.size} hosts?") },
            text = { Output(cmd) },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirm = false
                        busy = true
                        result = ""
                        val targets =
                            selected
                                .mapNotNull { store.links[it] }
                                .map { it.host.name to it.session }
                        val command = cmd
                        scope.launch {
                            try {
                                for ((name, s) in targets) {
                                    val response =
                                        try {
                                            withContext(Dispatchers.IO) {
                                                execute(
                                                    requireNotNull(s) { "Disconnected" },
                                                    command,
                                                    32768,
                                                )
                                            }
                                        } catch (e: CancellationException) {
                                            throw e
                                        } catch (e: Exception) {
                                            e.message.orEmpty()
                                        }
                                    result += "$name\n$response\n"
                                }
                            } finally {
                                busy = false
                            }
                        }
                    },
                ) {
                    Text("Run on selected hosts")
                }
            },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text("Cancel") } },
        )
}
