package com.sonix21.nodex

import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

internal data class MountedVolume(
    val mount: String,
    val source: String,
    val sizeKiB: Long,
    val usedKiB: Long,
    val availableKiB: Long,
    val percent: Float,
)

private val volumeLine = Regex("""^\s*(.+?)\s+(\d+)\s+(\d+)\s+(-?\d+)\s+(\d+)%\s+(.+)$""")

internal fun parseVolumes(raw: String): List<MountedVolume> =
    raw.lineSequence()
        .mapNotNull { line ->
            val fields = volumeLine.matchEntire(line)?.groupValues ?: return@mapNotNull null
            val mount = fields[6].trimEnd()
            if (
                mount != "/" &&
                    (fields[1] in setOf("tmpfs", "devtmpfs", "shm") ||
                        mount.startsWith("/snap/") ||
                        mount.startsWith("/sys/") ||
                        mount.startsWith("/proc/") ||
                        mount.startsWith("/dev/"))
            )
                return@mapNotNull null
            MountedVolume(
                mount,
                fields[1],
                fields[2].toLongOrNull() ?: return@mapNotNull null,
                fields[3].toLongOrNull() ?: return@mapNotNull null,
                fields[4].toLongOrNull() ?: return@mapNotNull null,
                fields[5].toFloatOrNull() ?: return@mapNotNull null,
            )
        }
        .sortedWith(
            compareByDescending<MountedVolume> { it.mount == "/" }
                .thenByDescending { it.percent }
                .thenBy { it.mount },
        )
        .toList()

internal fun volumeSize(kib: Long): String {
    val units = listOf("KiB", "MiB", "GiB", "TiB", "PiB", "EiB")
    var value = kib.toDouble()
    var unit = 0
    while (kotlin.math.abs(value) >= 1024 && unit < units.lastIndex) {
        value /= 1024
        unit++
    }
    return if (unit == 0) "$kib KiB"
    else String.format(Locale.getDefault(), "%.1f %s", value, units[unit])
}

internal data class AuditCheck(
    val title: String,
    val value: String,
    val points: Int,
    val max: Int,
    val hint: String,
    val inspect: String,
)

internal data class Certificate(val name: String, val expires: String, val days: Long)

internal data class HostAudit(val checks: List<AuditCheck>, val certificates: List<Certificate>) {
    val score = checks.sumOf { it.points }
    val grade =
        when {
            score >= 90 -> "A"
            score >= 75 -> "B"
            score >= 60 -> "C"
            score >= 45 -> "D"
            else -> "F"
        }
}

internal fun reportSections(text: String): Map<String, List<String>> {
    val sections = mutableMapOf<String, MutableList<String>>()
    var current: MutableList<String>? = null
    for (line in text.lineSequence()) {
        if (line.startsWith("===") && line.endsWith("==="))
            current = sections.getOrPut(line.trim('=')) { mutableListOf() }
        else if (line.isNotBlank()) current?.add(line.trim())
    }
    return sections
}

internal fun parseAudit(text: String, now: Long = System.currentTimeMillis()): HostAudit {
    val sections = reportSections(text)
    require(sections.keys.containsAll(listOf("SSH", "F2B", "FW", "UPDATES", "SSL"))) {
        "Incomplete security audit"
    }
    fun value(section: String, key: String) =
        sections[section]
            .orEmpty()
            .firstOrNull { it.startsWith("$key=") }
            ?.substringAfter('=')
            .orEmpty()
    val root = value("SSH", "ROOT").lowercase()
    val password = value("SSH", "PASS").lowercase()
    val jail = value("F2B", "ACTIVE") == "1"
    val firewall = value("FW", "FW")
    val updates = value("UPDATES", "SEC_UPD").toIntOrNull()?.takeIf { it >= 0 }
    val date = DateTimeFormatter.ofPattern("MMM d HH:mm:ss yyyy z", Locale.US)
    val certs =
        sections["SSL"]
            .orEmpty()
            .mapNotNull { row ->
                val fields = row.split('|', limit = 3)
                if (fields.size != 3) return@mapNotNull null
                val end =
                    runCatching {
                        ZonedDateTime.parse(fields[2].trim().replace(Regex("\\s+"), " "), date)
                    }
                        .getOrNull() ?: return@mapNotNull null
                Certificate(
                    fields[1].ifBlank { fields[0] },
                    end.toLocalDate().toString(),
                    (end.toInstant().toEpochMilli() - now) / 86_400_000,
                )
            }
            .sortedBy { it.days }
    val earliest = certs.firstOrNull()?.days
    return HostAudit(
        listOf(
            AuditCheck(
                "Root SSH login",
                root.ifBlank { "Default policy" },
                when (root) {
                    "no",
                    "prohibit-password",
                    "without-password" -> 20
                    "",
                    "default" -> 12
                    else -> 0
                },
                20,
                "Review the effective root login policy.",
                "sudo sshd -T | grep '^permitrootlogin '",
            ),
            AuditCheck(
                "Password authentication",
                password.ifBlank { "Default policy" },
                if (password == "no") 20 else 5,
                20,
                "Verify key-based access before disabling password login.",
                "sudo sshd -T | grep '^passwordauthentication '",
            ),
            AuditCheck(
                "Fail2ban",
                if (jail) "Active" else "Not detected",
                if (jail) 15 else 0,
                15,
                "Review the enabled jails.",
                "sudo fail2ban-client status",
            ),
            AuditCheck(
                "Firewall",
                if (firewall in listOf("", "none")) "No active firewall detected" else firewall,
                if (firewall in listOf("", "none")) 0 else 15,
                15,
                "Inspect the host firewall rules.",
                when (firewall) {
                    "ufw" -> "sudo ufw status verbose"
                    "firewalld" -> "sudo firewall-cmd --list-all"
                    "iptables" -> "sudo iptables -S"
                    else -> "sudo nft list ruleset"
                },
            ),
            AuditCheck(
                "Security updates",
                updates?.let { "$it pending" } ?: "Unavailable",
                when {
                    updates == null -> 10
                    updates == 0 -> 15
                    updates <= 5 -> 8
                    else -> 0
                },
                15,
                "Review available security updates in the host package manager.",
                "if command -v apt-get >/dev/null; then apt-get -s upgrade; elif command -v dnf >/dev/null; then dnf check-update --security; fi",
            ),
            AuditCheck(
                "TLS certificates",
                when {
                    earliest == null -> "No readable local certificates"
                    earliest <= 0 -> "Expiry due"
                    else -> "Earliest expiry in ${earliest}d"
                },
                when {
                    earliest == null -> 15
                    earliest <= 0 -> 0
                    earliest <= 30 -> 7
                    else -> 15
                },
                15,
                "Check the configured certificate renewal timer.",
                "systemctl status certbot.timer",
            ),
        ),
        certs,
    )
}

internal data class HistorySample(val time: Long, val cpu: Float?, val memory: Float?)

internal data class HostHistory(
    val points: List<HistorySample>,
    val events: List<String>,
    val boots: List<String>,
    val hasSadf: Boolean,
    val peaks: Map<String, Float>,
    val stability: Int?,
)

internal fun parseHistory(text: String): HostHistory {
    val sections = reportSections(text)
    val points =
        sections["SAMPLES"]
            .orEmpty()
            .mapNotNull { line ->
                val f = line.split('|')
                if (f.size != 3) return@mapNotNull null
                val at = f[0].toLongOrNull() ?: return@mapNotNull null
                fun percent(s: String) = s.toFloatOrNull()?.takeIf { it in 0f..100f }
                HistorySample(at, percent(f[1]), percent(f[2]))
            }
            .sortedBy { it.time }
    val peaks =
        sections["PEAKS"]
            .orEmpty()
            .mapNotNull {
                it.substringAfter('=').toFloatOrNull()?.let { n -> it.substringBefore('=') to n }
            }
            .toMap()
    val stability =
        if (peaks.keys.containsAll(listOf("cpu", "memory", "swap", "iowait", "steal", "load"))) {
            fun penalty(key: String, high: Int, severe: Int, low: Int, mild: Int) =
                when {
                    peaks.getValue(key) >= high -> severe
                    peaks.getValue(key) >= low -> mild
                    else -> 0
                }
            100 -
                penalty("cpu", 90, 12, 80, 6) -
                penalty("memory", 90, 15, 85, 8) -
                penalty("swap", 30, 8, 30, 8) -
                penalty("iowait", 20, 14, 10, 7) -
                penalty("steal", 10, 14, 5, 8) -
                penalty("load", 4, 8, 4, 8)
        } else null
    return HostHistory(
        points,
        sections["EVENTS"].orEmpty(),
        sections["BOOTS"].orEmpty(),
        sections["META"].orEmpty().contains("sadf=1"),
        peaks,
        stability,
    )
}

internal data class TimerRow(val unit: String, val next: String, val activates: String)

internal fun timers(text: String) =
    text
        .lineSequence()
        .mapNotNull { line ->
            val fields = line.trim().split(Regex("\\s+"))
            val i = fields.indexOfFirst { it.endsWith(".timer") }
            if (i < 1) return@mapNotNull null
            TimerRow(
                fields[i],
                if (fields[0] in listOf("-", "n/a")) "Unscheduled"
                else fields.take(3).joinToString(" "),
                fields.getOrNull(i + 1).orEmpty(),
            )
        }
        .toList()
