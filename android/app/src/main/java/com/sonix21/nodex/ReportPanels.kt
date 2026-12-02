package com.sonix21.nodex

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val Amber = Color(0xffffc882)
private val Rose = Color(0xfff29b9e)

@Composable
internal fun StatePill(text: String, tint: Color) {
    Text(
        text,
        Modifier.background(tint.copy(alpha = .12f), CircleShape)
            .padding(horizontal = 10.dp, vertical = 4.dp),
        color = tint,
        fontSize = 11.sp,
        fontWeight = FontWeight.SemiBold,
    )
}

@Composable
private fun ScoreCard(title: String, score: Int?, caption: String) {
    val tint =
        when {
            score == null -> Muted
            score >= 75 -> Mint
            score >= 45 -> Amber
            else -> Rose
        }
    val arc = animateFloatAsState((score ?: 0) / 100f, label = "Score")
    Glass {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            Box(Modifier.size(78.dp), contentAlignment = Alignment.Center) {
                Canvas(Modifier.fillMaxSize().padding(5.dp)) {
                    val stroke = Stroke(5.dp.toPx(), cap = StrokeCap.Round)
                    drawArc(Rim, 135f, 270f, false, style = stroke)
                    if (score != null) drawArc(tint, 135f, 270f * arc.value, false, style = stroke)
                }
                Text(
                    score?.toString() ?: "—",
                    color = Paper,
                    fontSize = 27.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text(title, color = Paper, fontSize = 21.sp, fontWeight = FontWeight.SemiBold)
                Text(caption, color = Muted, fontSize = 13.sp)
            }
        }
    }
}

internal fun LazyListScope.auditPanel(audit: HostAudit) {
    item {
        ScoreCard(
            "Security score",
            audit.score,
            "Grade ${audit.grade}  ·  ${audit.checks.count { it.points == it.max }} of ${audit.checks.size} checks passed",
        )
    }
    items(audit.checks, key = { it.title }) { check ->
        val tint =
            when (check.points) {
                check.max -> Mint
                0 -> Rose
                else -> Amber
            }
        var expanded by remember { mutableStateOf(false) }
        val context = LocalContext.current
        Glass(onClick = { expanded = !expanded }) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(check.title, color = Paper, fontWeight = FontWeight.SemiBold)
                    Text(check.value, color = Muted, fontSize = 13.sp)
                }
                StatePill("${check.points} / ${check.max}", tint)
            }
            if (expanded) {
                HorizontalDivider(color = Rim)
                Text(check.hint, fontSize = 13.sp, color = Paper)
                Text(
                    check.inspect,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 12.sp,
                    color = Mint,
                )
                TextButton(
                    onClick = {
                        context
                            .getSystemService(ClipboardManager::class.java)
                            .setPrimaryClip(
                                ClipData.newPlainText(check.title, check.inspect),
                            )
                    },
                ) {
                    Text("Copy inspection command")
                }
            }
        }
    }
    if (audit.certificates.isNotEmpty()) item { SectionTitle("Certificates") }
    items(audit.certificates) { cert ->
        Glass {
            Text(cert.name, color = Paper, fontWeight = FontWeight.SemiBold)
            StatePill("Expires ${cert.expires}", if (cert.days <= 30) Amber else Mint)
        }
    }
}

private val historyDate =
    DateTimeFormatter.ofPattern("MMM d · HH:mm").withZone(ZoneId.systemDefault())

@Composable
private fun HistoryChart(history: HostHistory, days: Int) {
    Glass {
        Text("Resource history", fontWeight = FontWeight.SemiBold, color = Paper)
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            ChartLegend("CPU", Mint)
            ChartLegend("Memory", Iris)
        }
        val points = history.points
        if (points.isEmpty()) {
            Text(
                if (history.hasSadf) "No sysstat samples in this period."
                else "Sysstat history is unavailable on this host.",
                fontSize = 13.sp,
                color = Muted,
            )
        } else {
            Canvas(Modifier.fillMaxWidth().height(112.dp)) {
                val span = (points.last().time - points.first().time).coerceAtLeast(1)
                for (line in 0..4) {
                    val y = size.height * line / 4f
                    drawLine(Rim, Offset(0f, y), Offset(size.width, y), 1.dp.toPx())
                }
                fun trace(tint: Color, value: (HistorySample) -> Float?) {
                    var prev: Offset? = null
                    var last = 0L
                    for (sample in points) {
                        val percent = value(sample)
                        if (percent == null) {
                            prev = null
                            continue
                        }
                        val pos =
                            Offset(
                                size.width * (sample.time - points.first().time) / span,
                                size.height * (1f - percent / 100f),
                            )
                        val origin = prev
                        if (origin != null && sample.time - last <= days * 1200L)
                            drawLine(tint, origin, pos, 2.dp.toPx(), StrokeCap.Round)
                        else drawCircle(tint, 2.dp.toPx(), pos)
                        prev = pos
                        last = sample.time
                    }
                }
                trace(Mint) { it.cpu }
                trace(Iris) { it.memory }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Mono(historyDate.format(Instant.ofEpochSecond(points.first().time)))
                Mono(historyDate.format(Instant.ofEpochSecond(points.last().time)))
            }
        }
    }
}

internal fun LazyListScope.historyPanel(history: HostHistory, days: Int) {
    item {
        ScoreCard(
            "Stability score",
            history.stability,
            if (history.stability == null) "Needs CPU, memory, swap and load history"
            else "Peak pressure over the selected period",
        )
    }
    item { HistoryChart(history, days) }
    if (history.peaks.isNotEmpty())
        item {
            Glass {
                Text("Peak pressure", color = Paper, fontWeight = FontWeight.SemiBold)
                Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    ResourceMeter("CPU", history.peaks["cpu"], Mint, Modifier.weight(1f))
                    ResourceMeter("Memory", history.peaks["memory"], Iris, Modifier.weight(1f))
                }
            }
        }
    item { SectionTitle("System events", "Recent error-level journal entries") }
    if (history.events.isEmpty()) item { Mono("No readable events for this period") }
    items(history.events) { line ->
        Glass {
            Mono(line.substringBefore(' '), Amber)
            Text(line.substringAfter(' '), color = Paper, fontSize = 13.sp)
        }
    }
    if (history.boots.isNotEmpty()) item { SectionTitle("Recent boots") }
    items(history.boots) { line ->
        Glass { Text(line.removePrefix("reboot").trim(), color = Paper, fontSize = 13.sp) }
    }
}

internal fun LazyListScope.storagePanel(mounts: List<MountedVolume>) {
    item {
        SectionTitle(
            "Mounted filesystems",
            if (mounts.isEmpty()) "No storage mounts reported" else "${mounts.size} reported",
        )
    }
    items(mounts) { volume ->
        Glass {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    volume.mount,
                    Modifier.weight(1f),
                    color = Paper,
                    fontWeight = FontWeight.SemiBold,
                    fontFamily = FontFamily.Monospace,
                )
                if (volume.mount == "/") StatePill("Root", Iris)
            }
            Mono(volume.source)
            ResourceMeter(
                "Space used",
                volume.percent,
                if (volume.percent >= 90) Amber else Mint,
                Modifier.fillMaxWidth(),
            )
            Text(
                "${volumeSize(volume.usedKiB)} of ${volumeSize(volume.sizeKiB)} · ${volumeSize(volume.availableKiB)} available",
                color = Muted,
                fontSize = 13.sp,
            )
        }
    }
}

internal fun LazyListScope.networkPanel(raw: String) {
    val sections = reportSections(raw)
    val interfaces = sections["INTERFACES"].orEmpty()
    val sockets = sections["SOCKETS"].orEmpty()
    item { SectionTitle("Interfaces", "${interfaces.size} reported") }
    items(interfaces) { line ->
        val fields = line.split(Regex("\\s+"), limit = 3)
        Glass {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    fields[0],
                    Modifier.weight(1f),
                    color = Paper,
                    fontWeight = FontWeight.SemiBold,
                )
                val state = fields.getOrNull(1).orEmpty()
                StatePill(state, if (state == "UP") Mint else Muted)
            }
            fields.getOrNull(2)?.let { Text(it, color = Muted, fontSize = 13.sp) }
        }
    }
    item { SectionTitle("Listening sockets", "${sockets.size} reported") }
    items(sockets) { line ->
        val f = line.split(Regex("\\s+"))
        if (f.size >= 5)
            Glass {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        f[4],
                        Modifier.weight(1f),
                        color = Paper,
                        fontFamily = FontFamily.Monospace,
                    )
                    StatePill(f[0].uppercase(), Iris)
                }
                Mono(f[1])
            }
    }
}

internal fun LazyListScope.schedulePanel(
    raw: String,
    crontab: String?,
    canEdit: Boolean,
    edit: () -> Unit,
) {
    val jobs =
        crontab
            .orEmpty()
            .lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith('#') }
            .toList()
    item {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) { SectionTitle("User crontab") }
            TextButton(enabled = canEdit, onClick = edit) { Text("Edit") }
        }
    }
    if (jobs.isEmpty())
        item { Mono(if (crontab == null) "Crontab unavailable" else "No scheduled jobs") }
    items(jobs) { line ->
        val parts = line.split(Regex("\\s+"), limit = if (line.startsWith('@')) 2 else 6)
        Glass {
            if (
                !line.substringBefore(' ').contains('=') &&
                    (parts.size == 6 || line.startsWith('@') && parts.size == 2)
            ) {
                StatePill(parts.dropLast(1).joinToString(" "), Iris)
                Text(
                    parts.last(),
                    color = Paper,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 13.sp,
                )
            } else Text(line, color = Muted, fontSize = 13.sp)
        }
    }
    val rows = timers(raw)
    item { SectionTitle("System timers", "${rows.size} reported") }
    items(rows) { row ->
        Glass {
            Text(row.unit, color = Paper, fontWeight = FontWeight.SemiBold)
            Text(row.next, color = Mint, fontSize = 14.sp)
            if (row.activates.isNotEmpty()) Mono(row.activates)
        }
    }
}
