package io.github.sownix21.nodex

import android.os.SystemClock
import android.util.Base64
import com.jcraft.jsch.*
import java.io.ByteArrayOutputStream
import java.security.MessageDigest

class IdentityReview(val line: String, val fingerprint: String, val changed: Boolean) :
    Exception("Verify SSH host identity")

fun connect(host: Host, known: String?): Session {
    val desktop = org.json.JSONObject(host.desktop)
    require(host.privateKey.isNotBlank() || desktop.optString("authType") != "key") {
        "Select the private key on this device in Edit host."
    }
    val expected = desktop.optString("fingerprint").trim()
    var fingerprintMismatch = false
    val ssh = JSch()
    ssh.setKnownHosts((known.orEmpty() + "\n").byteInputStream())
    val db = ssh.hostKeyRepository
    var review: IdentityReview? = null
    ssh.hostKeyRepository =
        object : HostKeyRepository by db {
            override fun check(address: String, bytes: ByteArray): Int {
                val fingerprint =
                    "SHA256:" +
                        Base64.encodeToString(
                            MessageDigest.getInstance("SHA-256").digest(bytes),
                            Base64.NO_PADDING or Base64.NO_WRAP,
                        )
                if (expected.isNotEmpty() && expected != fingerprint) {
                    fingerprintMismatch = true
                    return HostKeyRepository.CHANGED
                }
                val result = db.check(address, bytes)
                if (result != HostKeyRepository.OK) {
                    val key = HostKey(address, bytes)
                    val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
                    review =
                        IdentityReview(
                            "$address ${key.type} ${key.key}",
                            "SHA256:" +
                                Base64.encodeToString(digest, Base64.NO_PADDING or Base64.NO_WRAP),
                            known != null,
                        )
                }
                return result
            }
        }
    if (host.privateKey.isNotBlank())
        ssh.addIdentity(
            "Nodex",
            host.privateKey.toByteArray(),
            null,
            host.password.takeIf { it.isNotEmpty() }?.toByteArray(),
        )
    val session = ssh.getSession(host.user, host.address, host.port)
    session.setConfig("StrictHostKeyChecking", "yes")
    session.setConfig(
        "PreferredAuthentications",
        if (host.privateKey.isBlank()) "password" else "publickey",
    )
    if (host.privateKey.isBlank()) session.setPassword(host.password.toByteArray())
    if (host.proxyHost.isNotBlank())
        session.setProxy(
            ProxySOCKS5(host.proxyHost, host.proxyPort).apply {
                if (host.proxyUser.isNotEmpty()) setUserPasswd(host.proxyUser, host.proxyPass)
            }
        )
    session.serverAliveCountMax = 4
    session.serverAliveInterval = 20000
    try {
        session.connect(15000)
        session.serverAliveInterval = 20000
        return session
    } catch (e: Exception) {
        session.disconnect()
        check(!fingerprintMismatch) {
            "Server identity differs from the verified fingerprint in the imported profile. Check the VPS console and update the profile before reconnecting."
        }
        throw review ?: e
    }
}

data class Sample(
    val at: Long,
    val total: Long,
    val idle: Long,
    val ram: Float?,
    val cpu: Float?,
    val disk: Float?,
    val load: String,
    val uptime: String,
    val os: String,
    val rx: Long,
    val tx: Long,
    val rxRate: Double?,
    val txRate: Double?,
)

fun readSample(session: Session, previous: Sample?): Sample {
    val raw =
        execute(
            session,
            """
        head -1 /proc/stat
        awk '/^MemTotal:|^MemAvailable:/ {print $1,$2}' /proc/meminfo
        df -Pk / | awk 'END{print "disk",$5}'
        awk '{print "load",$1,$2,$3}' /proc/loadavg
        awk '{print "uptime",$1}' /proc/uptime
        awk -F: '/:/ && $1 !~ /^[[:space:]]*lo$/ {gsub(/^ +/,"",$2); split($2,f,/ +/); rx+=f[1]; tx+=f[9]} END{printf "net %.0f %.0f\n",rx,tx}' /proc/net/dev
        uname -sr
    """
                .trimIndent(),
            8192,
        )
    val lines = raw.trim().lines()
    val fields = lines.first().trim().split(Regex("\\s+"))
    require(fields.first() == "cpu" && fields.size >= 5) { "Linux CPU counters unavailable" }
    val cpu = fields.drop(1).take(8).map(String::toLong)
    val total = cpu.sum()
    val idle = cpu[3] + cpu.getOrElse(4) { 0 }
    fun value(prefix: String) =
        lines.firstOrNull { it.startsWith(prefix + " ") }?.substringAfter(' ').orEmpty()
    val mem = value("MemTotal:").toDoubleOrNull()
    val free = value("MemAvailable:").toDoubleOrNull()
    val delta =
        previous?.takeIf {
            total > it.total && idle >= it.idle && idle - it.idle <= total - it.total
        }
    val now = SystemClock.elapsedRealtime()
    val net = value("net").split(' ')
    val rx = net.firstOrNull()?.toLongOrNull() ?: 0
    val tx = net.getOrNull(1)?.toLongOrNull() ?: 0
    fun rate(n: Long, old: Long?) =
        if (old != null && n >= old && now > previous!!.at)
            (n - old) * 1000.0 / (now - previous.at) / 1024
        else null
    val minutes = (value("uptime").toDoubleOrNull()?.toLong() ?: 0) / 60
    return Sample(
        now,
        total,
        idle,
        if (mem != null && mem > 0 && free != null) (100 * (1 - free / mem)).toFloat() else null,
        delta?.let { 100f * (1f - (idle - it.idle).toFloat() / (total - it.total)) },
        value("disk").trimEnd('%').toFloatOrNull(),
        value("load"),
        if (minutes >= 1440) "${minutes/1440}d ${minutes%1440/60}h"
        else "${minutes/60}h ${minutes%60}m",
        lines.last(),
        rx,
        tx,
        rate(rx, previous?.rx),
        rate(tx, previous?.tx),
    )
}

fun shellArg(value: String) =
    "'" + value.replace("'", "'" + 34.toChar() + "'" + 34.toChar() + "'") + "'"

/** A fresh channel per request; closing a slow command never closes the shared transport. */
fun execute(session: Session, command: String, limit: Int = 131072, seconds: Int = 20): String {
    val channel = session.openChannel("exec") as ChannelExec
    try {
        channel.setCommand(command)
        val stream = channel.inputStream
        val errors = channel.extInputStream
        val out = ByteArrayOutputStream()
        val err = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        channel.connect(10000)
        val deadline = SystemClock.elapsedRealtime() + seconds * 1000L
        while (true) {
            val closed = channel.isClosed
            for ((source, dest) in listOf(stream to out, errors to err)) {
                while (source.available() > 0) {
                    val n = source.read(buf, 0, minOf(buf.size, source.available()))
                    if (n <= 0) break
                    check(out.size() + err.size() + n <= limit) {
                        "Output exceeds the display limit"
                    }
                    dest.write(buf, 0, n)
                }
            }
            if (closed) break
            check(SystemClock.elapsedRealtime() < deadline) { "Command timed out" }
            Thread.sleep(25)
        }
        val message = err.toString("UTF-8").trim()
        check(channel.exitStatus == 0) {
            message.ifBlank { out.toString("UTF-8").ifBlank { "Exit ${channel.exitStatus}" } }
        }
        return out.toString("UTF-8") + if (message.isEmpty()) "" else "\n$message"
    } finally {
        channel.disconnect()
    }
}

data class RemoteEntry(val name: String, val dir: Boolean, val size: Long)

fun <T> withFiles(session: Session, action: (ChannelSftp) -> T): T {
    val ch = session.openChannel("sftp") as ChannelSftp
    try {
        ch.connect(8000)
        return action(ch)
    } finally {
        ch.disconnect()
    }
}
