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
import androidx.compose.ui.graphics.Color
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
        "ps -eo pid=,pcpu=,pmem=,user=,rss=,comm=",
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
    Storage("Storage", Mark.Storage, "Space by mounted filesystem", "LC_ALL=C df -Pk"),
    Network(
        "Network",
        Mark.Hub,
        "Listening sockets and interfaces",
        "printf '===INTERFACES===\\n'; ip -br address || exit 1; printf '===SOCKETS===\\n'; ss -Hlntu",
    ),
    Security(
        "Security",
        Mark.Shield,
        "SSH policy, firewall and certificates",
        "",
    ),
    Schedule(
        "Schedules",
        Mark.Schedule,
        "User crontab and system timers",
        "LC_ALL=C systemctl list-timers --all --no-pager --no-legend",
    ),
    History("History", Mark.History, "Sysstat samples and recent boots", ""),
    Commands("Commands", Mark.Code, "Quick commands and saved snippets", ""),
}

private data class Record(
    val key: String,
    val title: String,
    val detail: String,
    val status: String = "",
    val cpu: Float? = null,
    val memory: Float? = null,
)

private data class Action(val title: String, val command: String, val changes: Boolean = false)

private fun records(tool: Tool, raw: String) =
    raw.lineSequence()
        .filter { it.isNotBlank() }
        .mapNotNull { line ->
            val f = line.trim().split(Regex("\\s+"), limit = if (tool == Tool.Processes) 6 else 5)
            when (tool) {
                Tool.Processes ->
                    if (f.size == 6 && f[0].toLongOrNull() != null)
                        Record(
                            f[0],
                            f[5],
                            "PID ${f[0]}   ·   ${f[3]}   ·   ${(f[4].toLongOrNull() ?: 0L)/1024} MiB RSS",
                            cpu = f[1].toFloatOrNull(),
                            memory = f[2].toFloatOrNull(),
                        )
                    else null
                Tool.Services ->
                    if (f.size >= 4 && f[0].endsWith(".service"))
                        Record(
                            f[0],
                            f[0].removeSuffix(".service"),
                            f.drop(3).joinToString(" · "),
                            f[2],
                        )
                    else null
                Tool.Containers -> {
                    val d = line.split('|', limit = 4)
                    if (d.size == 4)
                        Record(d[0], d[1], d[2] + " · " + d[3], d[3].substringBefore(' '))
                    else null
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

internal data class ToolReport(
    val text: String,
    val crontab: String?,
    val audit: HostAudit? = null,
    val history: HostHistory? = null,
    val mounts: List<MountedVolume> = emptyList(),
)

private fun ToolReport.share(host: String, tool: Tool) = buildString {
    appendLine("# $host · ${tool.title}")
    appendLine()
    when {
        audit != null -> {
            appendLine("Security score: ${audit.score}/100 · Grade ${audit.grade}")
            for (check in audit.checks) {
                appendLine("\n## ${check.title} · ${check.points}/${check.max}")
                appendLine(check.value)
                appendLine(check.hint)
                appendLine(check.inspect)
            }
            for (cert in audit.certificates) appendLine("${cert.name} · expires ${cert.expires}")
        }
        history != null -> {
            appendLine(
                "Stability score: ${history.stability?.toString() ?: "Insufficient history"}",
            )
            for ((label, peak) in history.peaks) appendLine("Peak $label: $peak")
            appendLine("\nUTC time,CPU %,Memory %")
            for (point in history.points) appendLine(
                "${java.time.Instant.ofEpochSecond(point.time)},${point.cpu ?: ""},${point.memory ?: ""}",
            )
            appendLine("\nSystem events")
            history.events.forEach { appendLine(it) }
            appendLine("\nRecent boots")
            history.boots.forEach { appendLine(it) }
        }
        else -> {
            crontab?.let {
                appendLine("User crontab")
                appendLine(it)
            }
            append(text)
        }
    }
}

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
    var processOrder by remember { mutableIntStateOf(0) }
    val variant = if (tool == Tool.Processes) processOrder else days
    val report = remember(tool, variant) { reports.getOrPut(tool to variant) { PanelSnapshot() } }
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
    LaunchedEffect(session, report, refresh) {
        report.refresh(panelScope, force = refresh > 0) {
            fun asset(name: String) =
                context.assets.open(name).bufferedReader().use { it.readText() }
            val crontab =
                if (tool == Tool.Schedule) {
                    try {
                        execute(session, readCron)
                    } catch (_: IllegalStateException) {
                        null
                    }
                } else null
            val cmd =
                when (tool) {
                    Tool.History ->
                        "sh -c " + shellArg(asset("host-history.sh")) + " nodex $variant"
                    Tool.Security -> asset("security-audit.sh")
                    Tool.Processes ->
                        "export LC_ALL=C; rows=$(" +
                            tool.listing +
                            " --sort=" +
                            listOf("-pcpu", "-rss", "pid")[variant] +
                            ") || exit 1; printf '%s\\n' \"\$rows\" | head -100"
                    else -> tool.listing
                }
            val text = execute(session, cmd, seconds = if (tool == Tool.History) 90 else 30)
            ToolReport(
                text,
                crontab,
                if (tool == Tool.Security) parseAudit(text) else null,
                if (tool == Tool.History) parseHistory(text) else null,
                if (tool == Tool.Storage) parseVolumes(text) else emptyList(),
            )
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
                                        .putExtra(
                                            Intent.EXTRA_TEXT,
                                            report.value?.share(host.name, tool),
                                        ),
                                    tool.title,
                                ),
                            )
                        },
                    ) {
                        Glyph(Mark.Share, "Export report")
                    }
            }
        }
        if (loading && report.value == null)
            item { LinearProgressIndicator(Modifier.fillMaxWidth(), color = Mint) }
        if (error.isNotBlank()) item { Output(error) }
        if (report.error.isNotBlank()) item { Output(report.error) }
        report.value?.audit?.let { auditPanel(it) }
        if (tool == Tool.Schedule && report.value != null)
            schedulePanel(raw, report.value?.crontab, cronReady && !loading) { cron = baseCron }
        if (tool == Tool.Storage) report.value?.let { storagePanel(it.mounts) }
        if (tool == Tool.Network && report.value != null) networkPanel(raw)
        if (tool == Tool.History)
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(1, 7, 30).forEach {
                        FilterChip(days == it, { days = it }, { Text("${it}d") })
                    }
                }
            }
        report.value?.history?.let { historyPanel(it, days) }
        if (tool == Tool.Processes)
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("CPU", "Memory", "PID").forEachIndexed { index, label ->
                        FilterChip(processOrder == index, { processOrder = index }, { Text(label) })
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
            if (raw.isNotEmpty())
                item {
                    Mono(
                        when (tool) {
                            Tool.Processes -> "${rows.size} processes · up to 100 per query"
                            Tool.Services ->
                                "${rows.count { it.status == "active" }} active  ·  ${rows.count { it.status == "failed" }} failed"
                            else ->
                                "${rows.count { it.status == "Up" }} running  ·  ${rows.size} containers"
                        },
                    )
                }
            items(rows, key = { it.key }) { row ->
                Glass(onClick = { selected = row }) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            row.title,
                            Modifier.weight(1f),
                            fontWeight = FontWeight.SemiBold,
                            color = Paper,
                        )
                        if (row.status.isNotBlank())
                            StatePill(
                                row.status,
                                when (row.status) {
                                    "active",
                                    "Up" -> Mint
                                    "failed",
                                    "Exited" -> Color(0xffffac96)
                                    else -> Muted
                                },
                            )
                    }
                    Mono(row.detail)
                    if (tool == Tool.Processes)
                        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                            ResourceMeter("CPU", row.cpu, Mint, Modifier.weight(1f))
                            ResourceMeter("Memory", row.memory, Iris, Modifier.weight(1f))
                        }
                }
            }
        }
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
                            },
                        ) {
                            Text(a.title)
                        }
                    }
                    if (tool == Tool.Containers)
                        TextButton(
                            onClick = {
                                selected = null
                                onContainer(row.key)
                            },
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
                    },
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
                    },
                ) {
                    Text("Save")
                }
            },
            dismissButton = { TextButton(onClick = { cron = null }) { Text("Cancel") } },
        )
    }
}
