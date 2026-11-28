package io.github.sownix21.nodex

import android.os.SystemClock
import android.util.Base64
import com.jcraft.jsch.*
import java.io.ByteArrayOutputStream
import java.security.MessageDigest

class IdentityReview(val line: String, val fingerprint: String, val changed: Boolean) : Exception("Verify SSH host identity")

fun connect(host: Host, known: String?): Session {
    val ssh = JSch()
    ssh.setKnownHosts((known.orEmpty() + "\n").byteInputStream())
    val db = ssh.hostKeyRepository
    var review: IdentityReview? = null
    ssh.hostKeyRepository = object : HostKeyRepository by db {
        override fun check(address: String, bytes: ByteArray): Int {
            val result = db.check(address, bytes)
            if (result != HostKeyRepository.OK) {
                val key = HostKey(address, bytes)
                val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
                review = IdentityReview("$address ${key.type} ${key.key}", "SHA256:" +
                    Base64.encodeToString(digest, Base64.NO_PADDING or Base64.NO_WRAP), known != null)
            }
            return result
        }
    }
    if (host.privateKey.isNotBlank()) ssh.addIdentity("Nodex", host.privateKey.toByteArray(), null, host.password.takeIf { it.isNotEmpty() }?.toByteArray())
    val session = ssh.getSession(host.user, host.address, host.port)
    session.setConfig("StrictHostKeyChecking", "yes")
    session.setConfig("PreferredAuthentications", if (host.privateKey.isBlank()) "password" else "publickey")
    if (host.privateKey.isBlank()) session.setPassword(host.password)
    session.serverAliveInterval = 15000
    try { session.connect(10000); return session }
    catch (e: Exception) { session.disconnect(); throw review ?: e }
}

data class Sample(val at: Long, val total: Long, val idle: Long, val ram: Float?, val cpu: Float?)
fun readSample(session: Session, previous: Sample?): Sample {
    val channel = session.openChannel("exec") as ChannelExec
    channel.setCommand("head -1 /proc/stat && grep -E '^(MemTotal|MemAvailable):' /proc/meminfo")
    try {
        val stream = channel.inputStream
        channel.connect(8000)
        val deadline = SystemClock.elapsedRealtime() + 8000
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(1024)
        while (!channel.isClosed || stream.available() > 0) {
            check(SystemClock.elapsedRealtime() < deadline && out.size() < 4096) { "Linux metrics unavailable" }
            if (stream.available() > 0) { val n = stream.read(buffer); if (n > 0) out.write(buffer, 0, n) }
            else Thread.sleep(30)
        }
        val lines = out.toString("UTF-8").trim().lines()
        val counts = lines.first().trim().split(Regex("\\s+")).drop(1).take(8).map(String::toLong)
        require(counts.size >= 4) { "CPU counters unavailable" }
        val total = counts.sum()
        val idle = counts[3] + counts.getOrElse(4) { 0L }
        val mem = lines.drop(1).associate { val f = it.split(Regex("\\s+")); f[0] to f[1].toLong() }
        val capacity = mem["MemTotal:"] ?: 0
        val ram = mem["MemAvailable:"]?.takeIf { capacity > 0 }?.let { 100f * (capacity - it) / capacity }
        val cpu = previous?.takeIf { total > it.total && idle >= it.idle }?.let {
            (100f * (1f - (idle - it.idle).toFloat() / (total - it.total))).coerceIn(0f, 100f)
        }
        return Sample(SystemClock.elapsedRealtime(), total, idle, ram, cpu)
    } finally { channel.disconnect() }
}

data class RemoteEntry(val name: String, val dir: Boolean, val size: Long)
fun <T> withFiles(session: Session, action: (ChannelSftp) -> T): T {
    val ch = session.openChannel("sftp") as ChannelSftp
    try { ch.connect(8000); return action(ch) } finally { ch.disconnect() }
}
