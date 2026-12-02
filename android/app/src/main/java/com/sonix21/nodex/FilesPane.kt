package com.sonix21.nodex

import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import com.jcraft.jsch.*
import java.io.*
import java.util.UUID
import kotlinx.coroutines.*

fun InputStream.bounded(limit: Int): ByteArray {
    val out = ByteArrayOutputStream()
    val buf = ByteArray(8192)
    while (true) {
        val n = read(buf)
        if (n < 0) break
        require(out.size() + n <= limit) { "File exceeds size limit" }
        out.write(buf, 0, n)
    }
    return out.toByteArray()
}

private fun literal(path: String) =
    path.replace("\\", "\\\\").replace("*", "\\*").replace("?", "\\?")

private fun validName(name: String) =
    name.isNotBlank() && name != "." && name != ".." && '/' !in name && '\u0000' !in name

private fun child(path: String, name: String) = path.trimEnd('/') + "/" + name

private fun unique(ch: ChannelSftp, path: String) {
    try {
        ch.lstat(literal(path))
        error("Destination already exists")
    } catch (e: SftpException) {
        if (e.id != ChannelSftp.SSH_FX_NO_SUCH_FILE) throw e
    }
}

private data class Edit(val path: String, val original: ByteArray, val text: String)

@Composable
internal fun FilesPane(
    session: Session,
    path: String,
    navigate: (String) -> Unit,
    listing: PanelSnapshot<Pair<String, List<RemoteEntry>>>,
    panelScope: CoroutineScope,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val absolute = listing.value?.first.orEmpty()
    val entries = listing.value?.second.orEmpty()
    var query by remember(path) { mutableStateOf("") }
    var showHidden by remember { mutableStateOf(true) }
    val visibleEntries =
        remember(entries, query, showHidden) {
            entries.filter {
                (showHidden || !it.name.startsWith(".")) &&
                    it.name.contains(query, ignoreCase = true)
            }
        }
    var selected by remember { mutableStateOf<RemoteEntry?>(null) }
    var action by remember { mutableStateOf("") }
    var name by remember { mutableStateOf("") }
    var edit by remember { mutableStateOf<Edit?>(null) }
    var original by remember { mutableStateOf("") }
    var message by remember { mutableStateOf("") }
    var working by remember { mutableStateOf(false) }
    val busy = working || listing.loading || listing.value == null
    var refresh by remember { mutableIntStateOf(0) }
    fun operation(done: String, work: (ChannelSftp) -> Unit) {
        if (busy) return
        working = true
        message = ""
        scope.launch {
            try {
                withContext(Dispatchers.IO) { withFiles(session, work) }
                message = done
                refresh++
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                message = e.localizedMessage ?: "SFTP operation failed"
            } finally {
                working = false
            }
        }
    }
    val download =
        rememberLauncherForActivityResult(
            ActivityResultContracts.CreateDocument("application/octet-stream"),
        ) { uri ->
            if (uri != null) {
                val source = original
                operation("Downloaded " + source.substringAfterLast('/')) { ch ->
                    context.contentResolver.openOutputStream(uri, "wt")!!.use {
                        ch.get(literal(source), it)
                    }
                }
            }
        }
    val upload =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) {
                val parent = absolute
                operation("Upload complete") { ch ->
                    val filename =
                        context.contentResolver
                            .query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                            ?.use { if (it.moveToFirst()) it.getString(0) else null }
                            ?: error("Filename unavailable")
                    require(validName(filename))
                    val target = child(parent, filename)
                    unique(ch, target)
                    val tmp = child(parent, ".nodex-" + UUID.randomUUID())
                    try {
                        context.contentResolver.openInputStream(uri)!!.use {
                            ch.put(it, literal(tmp))
                        }
                        unique(ch, target)
                        ch.rename(literal(tmp), target)
                    } finally {
                        runCatching { ch.rm(literal(tmp)) }
                    }
                }
            }
        }
    val backupKey =
        remember(session, original) {
            java.security.MessageDigest.getInstance("SHA-256")
                .digest(
                    (session.userName + "@" + session.host + ":" + session.port + original)
                        .toByteArray(),
                )
                .joinToString("") { "%02x".format(it) }
        }
    val backup =
        remember(backupKey) { context.getSharedPreferences("sftp-backups", 0) to backupKey }
    val vault = remember { Vault(context) }
    LaunchedEffect(session, path, refresh) {
        listing.refresh(panelScope, force = refresh > 0) {
            withFiles(session) { ch ->
                val dir = ch.realpath(path)
                val rows = mutableListOf<RemoteEntry>()
                ch.ls(
                    literal(dir),
                    ChannelSftp.LsEntrySelector { e ->
                        if (e.filename != "." && e.filename != "..")
                            rows += RemoteEntry(e.filename, e.attrs.isDir, e.attrs.size)
                        ChannelSftp.LsEntrySelector.CONTINUE
                    },
                )
                dir to
                    rows.sortedWith(compareByDescending<RemoteEntry> { it.dir }.thenBy { it.name })
            }
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionTitle("Remote files", listing.value?.let { "${entries.size} entries" })
        Glass {
            Mono(absolute.ifBlank { path }, Mint)
            Row(
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth(),
            ) {
                IconButton(
                    enabled =
                        !working &&
                            !listing.loading &&
                            absolute.ifBlank { path } !in listOf("/", "."),
                    onClick = {
                        navigate(absolute.ifBlank { path }.substringBeforeLast('/').ifEmpty { "/" })
                    },
                ) {
                    Glyph(Mark.DriveFolderUpload, "Parent directory")
                }
                IconButton(enabled = !busy, onClick = { upload.launch(arrayOf("*/*")) }) {
                    Glyph(Mark.UploadFile, "Upload file")
                }
                IconButton(
                    enabled = !busy,
                    onClick = {
                        action = "New folder"
                        name = ""
                    },
                ) {
                    Glyph(Mark.CreateNewFolder, "New folder")
                }
                IconButton(
                    enabled = !busy,
                    onClick = {
                        action = "New file"
                        name = ""
                    },
                ) {
                    Glyph(Mark.NoteAdd, "New file")
                }
                IconButton(enabled = !working && !listing.loading, onClick = { refresh++ }) {
                    Glyph(Mark.Refresh, "Refresh")
                }
            }
        }
        if (working || (listing.loading && listing.value == null))
            LinearProgressIndicator(Modifier.fillMaxWidth())
        if (message.isNotBlank()) Text(message, color = Muted, fontSize = 12.sp)
        if (listing.error.isNotBlank()) Text(listing.error, color = MaterialTheme.colorScheme.error)
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedTextField(
                query,
                { query = it },
                Modifier.weight(1f),
                singleLine = true,
                label = { Text("Filter files") },
                shape = SurfaceShape,
            )
            FilterChip(showHidden, { showHidden = !showHidden }, { Text("Hidden") })
        }
        if (!busy && visibleEntries.isEmpty())
            Text(if (entries.isEmpty()) "No entries" else "No matching files", color = Muted)
        LazyColumn {
            items(visibleEntries, key = { it.name }) { e ->
                Row(
                    Modifier.fillMaxWidth()
                        .clickable(enabled = !busy) {
                            if (e.dir) navigate(child(absolute, e.name))
                            else {
                                selected = e
                                original = child(absolute, e.name)
                            }
                        }
                        .padding(vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    IconTile(
                        if (e.dir) Mark.Folder else Mark.Description,
                        if (e.dir) Iris else Mint,
                    )
                    Column(Modifier.weight(1f)) {
                        Text(e.name, color = Paper, fontWeight = FontWeight.Medium)
                        Mono(if (e.dir) "Directory" else "${e.size} bytes")
                    }
                    IconButton(
                        enabled = !busy,
                        onClick = {
                            selected = e
                            original = child(absolute, e.name)
                        },
                    ) {
                        Glyph(Mark.MoreVert, "File actions", Muted)
                    }
                }
                HorizontalDivider(color = Rim)
            }
        }
    }
    selected?.let { e ->
        AlertDialog(
            onDismissRequest = { selected = null },
            title = { Text(e.name) },
            text = {
                Column {
                    if (!e.dir) {
                        TextButton(
                            onClick = {
                                selected = null
                                download.launch(e.name)
                            },
                        ) {
                            Text("Download")
                        }
                        TextButton(
                            onClick = {
                                selected = null
                                working = true
                                val target = original
                                scope.launch {
                                    try {
                                        val bytes =
                                            withContext(Dispatchers.IO) {
                                                withFiles(session) { ch ->
                                                    val attrs = ch.lstat(literal(target))
                                                    require(attrs.isReg && !attrs.isLink) {
                                                        "Choose a regular file"
                                                    }
                                                    ch.get(literal(target)).use {
                                                        it.bounded(256 * 1024)
                                                    }
                                                }
                                            }
                                        val text =
                                            bytes.decodeToString(throwOnInvalidSequence = true)
                                        require('\u0000' !in text) { "Binary file" }
                                        edit = Edit(target, bytes, text)
                                    } catch (e: Exception) {
                                        message = e.message.orEmpty()
                                    } finally {
                                        working = false
                                    }
                                }
                            },
                        ) {
                            Text("Edit text")
                        }
                    }
                    TextButton(
                        onClick = {
                            selected = null
                            action = "Rename"
                            name = e.name
                        },
                    ) {
                        Text("Rename")
                    }
                    TextButton(
                        onClick = {
                            selected = null
                            action = if (e.dir) "Remove empty folder" else "Remove file"
                            name = e.name
                        },
                    ) {
                        Text("Remove")
                    }
                }
            },
            confirmButton = { TextButton(onClick = { selected = null }) { Text("Close") } },
        )
    }
    if (action.isNotBlank())
        AlertDialog(
            onDismissRequest = { action = "" },
            title = { Text(action) },
            text = {
                if (action.startsWith("Remove")) Text(original)
                else
                    OutlinedTextField(
                        name,
                        { name = it },
                        label = { Text("Name") },
                        singleLine = true,
                    )
            },
            confirmButton = {
                TextButton(
                    enabled = validName(name),
                    onClick = {
                        val kind = action
                        val target = child(absolute, name)
                        val source = original
                        action = ""
                        operation(kind + " complete") { ch ->
                            when (kind) {
                                "New folder" -> {
                                    unique(ch, target)
                                    ch.mkdir(target)
                                }
                                "New file" -> {
                                    unique(ch, target)
                                    ch.put(ByteArrayInputStream(byteArrayOf()), literal(target))
                                }
                                "Rename" -> {
                                    unique(ch, target)
                                    ch.rename(literal(source), target)
                                }
                                "Remove file" -> ch.rm(literal(source))
                                "Remove empty folder" -> ch.rmdir(literal(source))
                            }
                        }
                    },
                ) {
                    Text(if (action.startsWith("Remove")) "Remove" else "Save")
                }
            },
            dismissButton = { TextButton(onClick = { action = "" }) { Text("Cancel") } },
        )
    edit?.let { draft ->
        AlertDialog(
            onDismissRequest = { edit = null },
            title = { Text(draft.path.substringAfterLast('/')) },
            text = {
                Column {
                    OutlinedTextField(
                        draft.text,
                        { edit = draft.copy(text = it) },
                        minLines = 6,
                        maxLines = 18,
                        textStyle =
                            LocalTextStyle.current.copy(
                                fontFamily = FontFamily.Monospace,
                                fontSize = 13.sp,
                            ),
                    )
                    if (backup.first.contains(backup.second))
                        TextButton(
                            onClick = {
                                runCatching {
                                    val sealed =
                                        android.util.Base64.decode(
                                            backup.first.getString(backup.second, null),
                                            android.util.Base64.NO_WRAP,
                                        )
                                    edit =
                                        draft.copy(
                                            text = vault.decrypt(sealed).toString(Charsets.UTF_8),
                                        )
                                }
                                    .onFailure { message = it.message.orEmpty() }
                            },
                        ) {
                            Text("Restore previous text")
                        }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val restored = draft.text.toByteArray()
                        if (restored.size > 256 * 1024) {
                            message = "Text exceeds 256 KiB"
                            return@TextButton
                        }
                        edit = null
                        operation("Saved with a local backup") { ch ->
                            val target = literal(draft.path)
                            val attrs = ch.lstat(target)
                            check(
                                attrs.isReg &&
                                    ch.get(target)
                                        .use { it.bounded(256 * 1024) }
                                        .contentEquals(draft.original),
                            ) {
                                "File changed remotely. Reopen it before saving."
                            }
                            val sealed =
                                android.util.Base64.encodeToString(
                                    vault.encrypt(draft.original),
                                    android.util.Base64.NO_WRAP,
                                )
                            check(backup.first.edit().putString(backup.second, sealed).commit()) {
                                "Cannot save local backup"
                            }
                            val tmp =
                                child(
                                    draft.path.substringBeforeLast('/'),
                                    ".nodex-" + UUID.randomUUID(),
                                )
                            try {
                                ch.put(ByteArrayInputStream(restored), tmp)
                                ch.chmod(attrs.permissions and 511, tmp)
                                ch.rename(tmp, draft.path)
                            } finally {
                                runCatching { ch.rm(tmp) }
                            }
                        }
                    },
                ) {
                    Text("Save")
                }
            },
            dismissButton = { TextButton(onClick = { edit = null }) { Text("Cancel") } },
        )
    }
}
