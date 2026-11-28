package io.github.sownix21.nodex

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*

@Composable
fun HostEditor(initial: Host, close: () -> Unit, save: (Host) -> Unit) {
    var h by remember(initial) { mutableStateOf(initial) }
    var port by remember { mutableStateOf(h.port.toString()) }
    var fingerprint by
        remember(initial) {
            mutableStateOf(org.json.JSONObject(initial.desktop).optString("fingerprint"))
        }
    val validFingerprint =
        fingerprint.isBlank() || fingerprint.trim().matches(Regex("SHA256:[A-Za-z0-9+/]{43}"))
    var advanced by remember {
        mutableStateOf(
            initial.proxyHost.isNotEmpty() || initial.group.isNotEmpty() || fingerprint.isNotBlank()
        )
    }
    var proxyPort by remember { mutableStateOf(h.proxyPort.toString()) }
    var error by remember { mutableStateOf("") }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val keyPicker =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null)
                scope.launch {
                    try {
                        val key =
                            withContext(Dispatchers.IO) {
                                context.contentResolver
                                    .openInputStream(uri)!!
                                    .bufferedReader()
                                    .use {
                                        val chars = CharArray(65537)
                                        var used = 0
                                        while (used < chars.size) {
                                            val n = it.read(chars, used, chars.size - used)
                                            if (n < 0) break
                                            used += n
                                        }
                                        require(used in 1..65536) {
                                            "Select a private key under 64 KiB"
                                        }
                                        String(chars, 0, used)
                                    }
                            }
                        h = h.copy(privateKey = key)
                        error = ""
                    } catch (e: Exception) {
                        error = e.localizedMessage.orEmpty()
                    }
                }
        }
    AlertDialog(
        onDismissRequest = close,
        title = { Text(if (initial.address.isEmpty()) "Add host" else "Edit host") },
        text = {
            Column(
                Modifier.semantics { testTagsAsResourceId = true }
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                OutlinedTextField(
                    h.name,
                    { h = h.copy(name = it) },
                    modifier = Modifier.testTag("display_name"),
                    label = { Text("Display name") },
                    singleLine = true,
                )
                OutlinedTextField(
                    h.address,
                    { h = h.copy(address = it) },
                    modifier = Modifier.testTag("hostname"),
                    label = { Text("Hostname or IP") },
                    singleLine = true,
                )
                OutlinedTextField(
                    port,
                    { port = it },
                    modifier = Modifier.testTag("port"),
                    label = { Text("Port") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                )
                OutlinedTextField(
                    h.user,
                    { h = h.copy(user = it) },
                    modifier = Modifier.testTag("username"),
                    label = { Text("Username") },
                    singleLine = true,
                )
                OutlinedTextField(
                    h.password,
                    { h = h.copy(password = it) },
                    modifier = Modifier.testTag("password"),
                    label = { Text(if (h.privateKey.isBlank()) "Password" else "Key passphrase") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                )
                TextButton(onClick = { keyPicker.launch(arrayOf("*/*")) }) {
                    Text(
                        if (h.privateKey.isBlank()) "Choose private key" else "Replace private key"
                    )
                }
                if (
                    h.privateKey.isNotBlank() ||
                        org.json.JSONObject(h.desktop).optString("authType") == "key"
                )
                    TextButton(
                        onClick = {
                            h =
                                h.copy(
                                    privateKey = "",
                                    password = "",
                                    desktop =
                                        org.json
                                            .JSONObject(h.desktop)
                                            .put("authType", "password")
                                            .put("keyPath", "")
                                            .toString(),
                                )
                        }
                    ) {
                        Text("Use password instead")
                    }
                TextButton(onClick = { advanced = !advanced }) {
                    Text("Advanced connection settings")
                }
                if (advanced) {
                    OutlinedTextField(
                        fingerprint,
                        { fingerprint = it },
                        label = { Text("Verified host fingerprint") },
                        placeholder = { Text("SHA256:…") },
                        isError = !validFingerprint,
                        singleLine = true,
                    )
                    if (!validFingerprint)
                        Text(
                            "Use the SHA256 fingerprint from the server console.",
                            color = MaterialTheme.colorScheme.error,
                        )

                    OutlinedTextField(
                        h.group,
                        { h = h.copy(group = it) },
                        label = { Text("Group") },
                        singleLine = true,
                    )
                    OutlinedTextField(
                        h.proxyHost,
                        { h = h.copy(proxyHost = it) },
                        label = { Text("SOCKS5 hostname") },
                        singleLine = true,
                    )
                    if (h.proxyHost.isNotBlank()) {
                        OutlinedTextField(
                            proxyPort,
                            { proxyPort = it },
                            label = { Text("Proxy port") },
                            singleLine = true,
                        )
                        OutlinedTextField(
                            h.proxyUser,
                            { h = h.copy(proxyUser = it) },
                            label = { Text("Proxy username") },
                            singleLine = true,
                        )
                        OutlinedTextField(
                            h.proxyPass,
                            { h = h.copy(proxyPass = it) },
                            label = { Text("Proxy password") },
                            singleLine = true,
                            visualTransformation = PasswordVisualTransformation(),
                        )
                    }
                }
                if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = { TextButton(onClick = close) { Text("Cancel") } },
        confirmButton = {
            TextButton(
                enabled =
                    h.address.isNotBlank() &&
                        h.user.isNotBlank() &&
                        validFingerprint &&
                        port.toIntOrNull() in 1..65535 &&
                        (h.proxyHost.isBlank() || proxyPort.toIntOrNull() in 1..65535),
                onClick = {
                    val address = h.address.trim().removeSurrounding("[", "]")
                    save(
                        h.copy(
                            desktop =
                                org.json
                                    .JSONObject(h.desktop)
                                    .put("fingerprint", fingerprint.trim())
                                    .toString(),
                            proxyHost = h.proxyHost.trim(),
                            proxyPort = proxyPort.toIntOrNull() ?: 1080,
                            address = address,
                            user = h.user.trim(),
                            port = port.toInt(),
                            name = h.name.trim().ifBlank { address },
                        )
                    )
                },
            ) {
                Text("Save host")
            }
        },
    )
}
