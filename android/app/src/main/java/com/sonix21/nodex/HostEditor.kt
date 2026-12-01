package com.sonix21.nodex

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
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
    var keyMode by
        remember(initial) {
            mutableStateOf(
                initial.privateKey.isNotBlank() ||
                    org.json.JSONObject(initial.desktop).optString("authType") == "key"
            )
        }
    val password = remember(initial) { TextFieldState(if (keyMode) "" else initial.password) }
    val passphrase = remember(initial) { TextFieldState(if (keyMode) initial.password else "") }
    val proxyPassword = remember(initial) { TextFieldState(initial.proxyPass) }
    val importedKeyPath = org.json.JSONObject(initial.desktop).optString("keyPath")
    val valid =
        h.address.trim().removeSurrounding("[", "]").isNotBlank() &&
            h.user.isNotBlank() &&
            validFingerprint &&
            port.toIntOrNull() in 1..65535 &&
            (h.proxyHost.isBlank() || proxyPort.toIntOrNull() in 1..65535) &&
            (!keyMode || h.privateKey.isNotBlank() || importedKeyPath.isNotBlank())
    val creating = initial.address.isBlank()
    Dialog(
        onDismissRequest = close,
        properties =
            DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Box(
            Modifier.fillMaxSize().background(Ink).semantics { testTagsAsResourceId = true },
            contentAlignment = Alignment.TopCenter,
        ) {
            Ambient()
            Column(
                Modifier.safeDrawingPadding()
                    .imePadding()
                    .widthIn(max = 620.dp)
                    .fillMaxSize()
                    .padding(horizontal = 18.dp)
            ) {
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(
                        onClick = close,
                        modifier = Modifier.glassShell(RoundedCornerShape(17.dp)),
                    ) {
                        Glyph(Mark.ArrowBack, "Cancel")
                    }
                    Spacer(Modifier.width(12.dp))
                    Text(
                        if (creating) "Add host" else "Edit host",
                        color = Paper,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 24.sp,
                        letterSpacing = (-.7).sp,
                    )
                }
                Column(
                    Modifier.weight(1f).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Glass {
                        FormHeading(Mark.Dns, "Connection", Mint)
                        HostField(
                            h.name,
                            { h = h.copy(name = it) },
                            "Display name",
                            "display_name",
                            hint = "Optional",
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            HostField(
                                h.address,
                                { h = h.copy(address = it) },
                                "Hostname or IP",
                                "hostname",
                                Modifier.weight(1f),
                                keyboard = KeyboardType.Uri,
                            )
                            HostField(
                                port,
                                { port = it },
                                "Port",
                                "port",
                                Modifier.width(83.dp),
                                keyboard = KeyboardType.Number,
                                invalid = port.isNotEmpty() && port.toIntOrNull() !in 1..65535,
                            )
                        }
                        HostField(h.user, { h = h.copy(user = it) }, "Username", "username")
                    }
                    Glass {
                        FormHeading(Mark.Shield, "Authentication", Iris)
                        Row(
                            Modifier.fillMaxWidth()
                                .clip(RoundedCornerShape(16.dp))
                                .background(Ink.copy(alpha = .65f))
                                .padding(4.dp),
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            listOf("Password", "Private key").forEachIndexed { index, label ->
                                val selected = (index == 1) == keyMode
                                val fill by
                                    animateColorAsState(
                                        if (selected) Iris.copy(alpha = .18f)
                                        else Color.Transparent,
                                        tween(150),
                                        label = "Authentication mode",
                                    )
                                Box(
                                    Modifier.weight(1f)
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(fill)
                                        .clickable {
                                            keyMode = index == 1
                                            error = ""
                                        }
                                        .heightIn(min = 40.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        label,
                                        color = if (selected) Paper else Muted,
                                        fontWeight =
                                            if (selected) FontWeight.SemiBold
                                            else FontWeight.Normal,
                                        fontSize = 14.sp,
                                    )
                                }
                            }
                        }
                        AnimatedVisibility(keyMode) {
                            OutlinedButton(
                                onClick = { keyPicker.launch(arrayOf("*/*")) },
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Glyph(Mark.UploadFile, null, Iris, 16.dp)
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    if (h.privateKey.isEmpty()) "Choose private key"
                                    else "Replace private key"
                                )
                            }
                        }
                        SecretField(
                            if (keyMode) passphrase else password,
                            if (keyMode) "Key passphrase" else "Password",
                            "password",
                        )
                    }
                    Glass {
                        Row(
                            Modifier.fillMaxWidth()
                                .clip(RoundedCornerShape(16.dp))
                                .clickable { advanced = !advanced }
                                .heightIn(min = 46.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Glyph(Mark.Settings, null, Muted)
                            Spacer(Modifier.width(10.dp))
                            Text(
                                "Advanced connection settings",
                                Modifier.weight(1f),
                                color = Paper,
                                fontSize = 14.sp,
                            )
                            Text(if (advanced) "−" else "+", color = Mint, fontSize = 22.sp)
                        }
                        AnimatedVisibility(advanced) {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                HostField(h.group, { h = h.copy(group = it) }, "Group", "group")
                                HostField(
                                    fingerprint,
                                    { fingerprint = it },
                                    "Verified host fingerprint",
                                    "fingerprint",
                                    hint = "SHA256:…",
                                    invalid = !validFingerprint,
                                )
                                if (!validFingerprint)
                                    Text(
                                        "Use the SHA256 fingerprint from the server console.",
                                        color = MaterialTheme.colorScheme.error,
                                    )
                                HostField(
                                    h.proxyHost,
                                    { h = h.copy(proxyHost = it) },
                                    "SOCKS5 hostname",
                                    "proxy_host",
                                )
                                if (h.proxyHost.isNotBlank()) {
                                    HostField(
                                        proxyPort,
                                        { proxyPort = it },
                                        "Proxy port",
                                        "proxy_port",
                                        keyboard = KeyboardType.Number,
                                        invalid =
                                            proxyPort.isNotEmpty() &&
                                                proxyPort.toIntOrNull() !in 1..65535,
                                    )
                                    HostField(
                                        h.proxyUser,
                                        { h = h.copy(proxyUser = it) },
                                        "Proxy username",
                                        "proxy_user",
                                    )
                                    SecretField(proxyPassword, "Proxy password", "proxy_password")
                                }
                            }
                        }
                    }
                    if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error)
                    Spacer(Modifier.height(2.dp))
                }
                Button(
                    enabled = valid,
                    onClick = {
                        val address = h.address.trim().removeSurrounding("[", "]")
                        val metadata =
                            org.json
                                .JSONObject(h.desktop)
                                .put("fingerprint", fingerprint.trim())
                                .put("authType", if (keyMode) "key" else "password")
                        if (!keyMode) metadata.remove("keyPath")
                        save(
                            h.copy(
                                address = address,
                                user = h.user.trim(),
                                port = port.toInt(),
                                name = h.name.trim().ifBlank { address },
                                desktop = metadata.toString(),
                                privateKey = if (keyMode) h.privateKey else "",
                                password = (if (keyMode) passphrase else password).text.toString(),
                                proxyPass = proxyPassword.text.toString(),
                                proxyHost = h.proxyHost.trim(),
                                proxyPort = proxyPort.toIntOrNull() ?: 1080,
                            )
                        )
                    },
                    modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp).height(50.dp),
                    shape = RoundedCornerShape(18.dp),
                ) {
                    Text("Save host", fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@Composable
private fun FormHeading(mark: Mark, title: String, tint: Color) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        IconTile(mark, tint)
        Text(
            title,
            color = Paper,
            fontSize = 18.sp,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = (-.4).sp,
        )
    }
}

@Composable
private fun HostField(
    value: String,
    change: (String) -> Unit,
    label: String,
    tag: String,
    modifier: Modifier = Modifier,
    hint: String = "",
    keyboard: KeyboardType = KeyboardType.Text,
    invalid: Boolean = false,
) {
    OutlinedTextField(
        value,
        change,
        modifier.fillMaxWidth().testTag(tag),
        singleLine = true,
        isError = invalid,
        label = { Text(label, maxLines = 1) },
        placeholder =
            if (hint.isEmpty()) null
            else {
                { Text(hint) }
            },
        shape = RoundedCornerShape(15.dp),
        colors = hostFieldColors(),
        keyboardOptions = KeyboardOptions(keyboardType = keyboard, imeAction = ImeAction.Next),
    )
}

@Composable
private fun hostFieldColors() =
    OutlinedTextFieldDefaults.colors(
        unfocusedBorderColor = Rim,
        focusedBorderColor = Mint,
        unfocusedContainerColor = Ink.copy(alpha = .42f),
        focusedContainerColor = Ink.copy(alpha = .58f),
    )

@Composable
private fun SecretField(state: TextFieldState, label: String, tag: String) {
    OutlinedSecureTextField(
        state = state,
        modifier = Modifier.fillMaxWidth().testTag(tag),
        label = { Text(label, maxLines = 1) },
        shape = RoundedCornerShape(15.dp),
        colors = hostFieldColors(),
        textObfuscationMode = TextObfuscationMode.Hidden,
        keyboardOptions =
            KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
    )
}
