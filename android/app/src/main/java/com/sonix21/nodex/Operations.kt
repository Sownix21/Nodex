package com.sonix21.nodex

import android.content.Intent
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import com.jcraft.jsch.Session
import kotlinx.coroutines.*

enum class Tool(val title: String, val glyph: Mark, val detail: String, val listing: String) {
    Processes(
        "Processes",
        Mark.Processes,
        "CPU and memory by process",
        "ps -eo pid=,pcpu=,pmem=,comm= --sort=-pcpu | head -100",
    ),
    Services(
        "Services",
        Mark.Settings,
        "Systemd units and journals",
        "systemctl list-units --type=service --all --no-pager --no-legend --plain | head -200",
    ),
    Containers(
        "Docker",
        Mark.Layers,
        "Containers, controls and logs",
        "docker ps -a --format '{{.ID}}|{{.Names}}|{{.Image}}|{{.Status}}'",
    ),
    Network(
        "Network",
        Mark.Hub,
        "Listening sockets and interfaces",
        "ip -br address && printf '\\n' && ss -lntu",
    ),
    Security(
        "Security",
        Mark.Shield,
        "SSH policy, firewall and certificates",
        """printf 'SSH POLICY\n'; (sshd -T 2>/dev/null || sudo -n sshd -T 2>/dev/null) | grep -E '^(permitrootlogin|passwordauthentication|pubkeyauthentication) ' || echo 'Policy unavailable'
printf '\nFIREWALL\n'; (ufw status 2>/dev/null || firewall-cmd --state 2>/dev/null || echo 'Firewall status unavailable')
printf '\nCERTIFICATES\n'; for cert in /etc/letsencrypt/live/*/fullchain.pem; do [ -r "${'$'}cert" ] || continue; openssl x509 -in "${'$'}cert" -noout -subject -enddate; done
printf '\nFAILED LOGINS\n'; journalctl -u ssh -u sshd --since yesterday --no-pager -n 100 2>/dev/null | grep 'Failed password' | tail -12 || true""",
    ),
    Schedule(
        "Schedules",
        Mark.Schedule,
        "User crontab and system timers",
        "systemctl list-timers --all --no-pager --no-legend",
    ),
    History("History", Mark.History, "Sysstat samples and recent boots", ""),
    Commands("Commands", Mark.Code, "Quick commands and saved snippets", ""),
}

private data class Record(val key: String, val title: String, val detail: String)

private data class Action(val title: String, val command: String, val changes: Boolean = false)

private fun records(tool: Tool, raw: String) =
    raw.lineSequence()
        .filter { it.isNotBlank() }
        .mapNotNull { line ->
            val f = line.trim().split(Regex("\\s+"), limit = 5)
            when (tool) {
                Tool.Processes ->
                    if (f.size >= 4 && f[0].toLongOrNull() != null)
                        Record(
                            f[0],
                            f.drop(3).joinToString(" "),
                            "PID ${f[0]}    CPU ${f[1]}%    RAM ${f[2]}%",
                        )
                    else null
                Tool.Services ->
                    if (f.size >= 4 && f[0].endsWith(".service"))
                        Record(f[0], f[0].removeSuffix(".service"), f.drop(2).joinToString(" · "))
                    else null
                Tool.Containers -> {
                    val d = line.split('|', limit = 4)
                    if (d.size == 4) Record(d[0], d[1], d[2] + " · " + d[3]) else null
                }
                else -> null
            }
        }
        .toList()

private fun actions(tool: Tool, row: Record): List<Action> {
    val id = shellArg(row.key)
    return when (tool) {
        Tool.Services ->
            listOf(Action("Journal", "journalctl -u $id --no-pager -n 80")) +
                listOf("start", "stop", "restart").map {
                    Action(
                        it.replaceFirstChar(Char::uppercase),
                        "systemctl $it $id || sudo -n systemctl $it $id",
                        true,
                    )
                }
        Tool.Containers ->
            listOf(Action("Logs", "docker logs --tail 100 $id 2>&1")) +
                listOf("start", "stop", "restart").map {
                    Action(it.replaceFirstChar(Char::uppercase), "docker $it $id", true)
                }
        Tool.Processes ->
            listOf(
                Action("Inspect", "ps -p $id -o pid,user,stat,etime,pcpu,pmem,args"),
                Action("Terminate", "kill -TERM $id", true),
            )
        else -> emptyList()
    }
}

@Composable
fun Output(text: String) {
    SelectionContainer {
        Text(
            text.ifEmpty { "No entries" },
            Modifier.fillMaxWidth()
                .background(Ink.copy(alpha = .75f), RoundedCornerShape(12.dp))
                .padding(12.dp),
            color = Paper,
            fontSize = 12.sp,
            lineHeight = 18.sp,
            fontFamily = FontFamily.Monospace,
        )
    }
}

internal data class ToolReport(val text: String, val crontab: String?)

@Composable
internal fun Operations(
    session: Session,
    tool: Tool,
    host: Host,
    reports: MutableMap<Pair<Tool, Int>, PanelSnapshot<ToolReport>>,
    panelScope: CoroutineScope,
    onContainer: (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var refresh by remember { mutableIntStateOf(0) }
    var error by remember { mutableStateOf("") }
    var acting by remember { mutableStateOf(false) }
    var filter by remember { mutableStateOf("") }
    var selected by remember { mutableStateOf<Record?>(null) }
    var pending by remember { mutableStateOf<Action?>(null) }
    var result by remember { mutableStateOf<String?>(null) }
    var days by remember { mutableIntStateOf(1) }
    var cron by remember { mutableStateOf<String?>(null) }
    val report = remember(tool, days) { reports.getOrPut(tool to days) { PanelSnapshot() } }
    val raw = report.value?.text.orEmpty()
    val baseCron = report.value?.crontab.orEmpty()
    val cronReady = report.value?.crontab != null && report.error.isBlank()
    val loading = acting || report.loading
    val readCron =
        """v=$(LC_ALL=C crontab -l 2>&1); r=$?; if [ "${'$'}r" = 0 ]; then printf '%s' "${'$'}v"; elif ! printf '%s' "${'$'}v" | grep -q 'no crontab for'; then printf '%s' "${'$'}v" >&2; exit 1; fi"""
    val context = LocalContext.current
    val listTool = tool in listOf(Tool.Services, Tool.Processes, Tool.Containers)
    fun run(a: Action) {
        scope.launch {
            acting = true
            error = ""
            try {
                val out = withContext(Dispatchers.IO) { execute(session, a.command) }
                result = out.ifBlank { a.title + " completed" }
                if (a.changes) refresh++
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = e.message.orEmpty()
            } finally {
                acting = false
            }
        }
    }
    LaunchedEffect(session, tool, refresh, days) {
        report.refresh(panelScope, force = refresh > 0) {
            val crontab = if (tool == Tool.Schedule) execute(session, readCron) else null
            val cmd =
                when (tool) {
                    Tool.History ->
                        """printf 'RECENT BOOTS\n'; last -x reboot 2>/dev/null | head -6; printf '\nCPU HISTORY · UTC\n'; if command -v sadf >/dev/null; then for n in $(seq ${days-1} -1 0); do d=$(date -d "${'$'}n days ago" +%d); for f in "/var/log/sysstat/sa${'$'}d" "/var/log/sa/sa${'$'}d"; do [ -r "${'$'}f" ] || continue; sadf -d "${'$'}f" -- -u 2>/dev/null | awk -F';' 'NF >= 8 && $1 !~ /^#/ && NR % 6 == 0 {printf "%s  %5.1f%%\n",$3,100-${'$'}NF}'; break; done; done; else printf 'Install sysstat and enable its collection timer to retain CPU history on this host.'; fi"""
                    else -> tool.listing
                }
            ToolReport(execute(session, cmd), crontab)
        }
    }
    val rows =
        remember(tool, raw, filter) {
            if (listTool)
                records(tool, raw).filter { (it.title + it.detail).contains(filter, true) }
            else emptyList()
        }
    LazyColumn(
        verticalArrangement = Arrangement.spacedBy(9.dp),
        contentPadding = PaddingValues(bottom = 12.dp),
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) { SectionTitle(tool.title, host.name) }
                IconButton(enabled = !loading, onClick = { refresh++ }) {
                    Glyph(Mark.Refresh, "Refresh")
                }
                if (raw.isNotBlank())
                    IconButton(
                        onClick = {
                            context.startActivity(
                                Intent.createChooser(
                                    Intent(Intent.ACTION_SEND)
                                        .setType("text/plain")
                                        .putExtra(Intent.EXTRA_TEXT, raw),
                                    tool.title,
                                )
                            )
                        }
                    ) {
                        Glyph(Mark.Share, "Export report")
                    }
            }
        }
        if (loading && report.value == null)
            item { LinearProgressIndicator(Modifier.fillMaxWidth(), color = Mint) }
        if (error.isNotBlank()) item { Output(error) }
        if (report.error.isNotBlank()) item { Output(report.error) }
        if (tool == Tool.Schedule)
            item {
                Glass {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("User crontab", Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
                        TextButton(enabled = cronReady && !loading, onClick = { cron = baseCron }) {
                            Text("Edit")
                        }
                    }
                    Output(baseCron.ifBlank { "No scheduled jobs" })
                    Text("System timers", color = Mint)
                }
            }
        if (tool == Tool.History)
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(1, 7, 30).forEach {
                        FilterChip(days == it, { days = it }, { Text("${it}d") })
                    }
                }
            }
        if (listTool) {
            item {
                OutlinedTextField(
                    filter,
                    { filter = it },
                    Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text("Filter " + tool.title.lowercase()) },
                )
            }
            if (!loading && error.isBlank() && rows.isEmpty())
                item { Text("No matching entries", color = Muted) }
            items(rows) { row ->
                Glass(onClick = { selected = row }) {
                    Text(row.title, fontWeight = FontWeight.SemiBold, color = Paper)
                    Mono(row.detail)
                }
            }
        } else if (raw.isNotEmpty()) item { Output(raw) }
    }
    selected?.let { row ->
        AlertDialog(
            onDismissRequest = { selected = null },
            title = { Text(row.title) },
            text = {
                Column {
                    Mono(row.detail)
                    actions(tool, row).forEach { a ->
                        TextButton(
                            onClick = {
                                selected = null
                                if (a.changes) pending = a else run(a)
                            }
                        ) {
                            Text(a.title)
                        }
                    }
                    if (tool == Tool.Containers)
                        TextButton(
                            onClick = {
                                selected = null
                                onContainer(row.key)
                            }
                        ) {
                            Text("Open container shell")
                        }
                }
            },
            confirmButton = { TextButton(onClick = { selected = null }) { Text("Close") } },
        )
    }
    pending?.let { a ->
        AlertDialog(
            onDismissRequest = { pending = null },
            title = { Text(a.title + " on " + host.name + "?") },
            text = { Output(a.command) },
            confirmButton = {
                TextButton(
                    onClick = {
                        pending = null
                        run(a)
                    }
                ) {
                    Text("Run")
                }
            },
            dismissButton = { TextButton(onClick = { pending = null }) { Text("Cancel") } },
        )
    }
    result?.let { text ->
        AlertDialog(
            onDismissRequest = { result = null },
            title = { Text(tool.title) },
            text = { Column(Modifier.verticalScroll(rememberScrollState())) { Output(text) } },
            confirmButton = { TextButton(onClick = { result = null }) { Text("Done") } },
        )
    }
    cron?.let { draft ->
        AlertDialog(
            onDismissRequest = { cron = null },
            title = { Text("Edit user crontab") },
            text = { OutlinedTextField(draft, { cron = it }, minLines = 5, maxLines = 14) },
            confirmButton = {
                TextButton(
                    onClick = {
                        val expected = shellArg(baseCron.trimEnd('\n'))
                        val cmd =
                            "current=\$(" +
                                readCron +
                                ") || exit 1; [ \"\$current\" = " +
                                expected +
                                " ] || { echo 'Crontab changed. Refresh and retry.' >&2; exit 1; }; printf '%s\\n' " +
                                shellArg(draft) +
                                " | crontab -"
                        cron = null
                        run(Action("Save crontab", cmd, true))
                    }
                ) {
                    Text("Save")
                }
            },
            dismissButton = { TextButton(onClick = { cron = null }) { Text("Cancel") } },
        )
    }
}
