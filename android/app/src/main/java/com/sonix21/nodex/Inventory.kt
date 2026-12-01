package com.sonix21.nodex

import android.util.Base64
import java.security.SecureRandom
import java.time.Instant
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import org.bouncycastle.crypto.generators.Argon2BytesGenerator
import org.bouncycastle.crypto.params.Argon2Parameters
import org.json.JSONArray
import org.json.JSONObject

/** Wire format shared with export_import.go. Header bytes are authenticated as AES-GCM AAD. */
object Inventory {
    private val magic = "ZDVAULT".toByteArray() + byteArrayOf(1)

    // Public format identifiers shared with upstream .zdvault exports.
    private val v2Magic = byteArrayOf(0x89.toByte()) + "ZDVLT".toByteArray() + byteArrayOf(0, 2)
    private const val V2_DOMAIN = "ZentraDeck::Exclusive::Vault::v2::c94f8a1e7b3d2056::OfflineOnly"
    private const val V2_AAD = "ZentraDeck::Vault::v2::AuthenticatedContainer"

    private fun cipher(pass: String, header: ByteArray, nonce: ByteArray, mode: Int): Cipher {
        require(pass.toByteArray().size >= 8) { "Use a passphrase of at least eight bytes" }
        val params =
            Argon2Parameters.Builder(Argon2Parameters.ARGON2_id)
                .withSalt(header.copyOfRange(8, 24))
                .withIterations(3)
                .withMemoryAsKB(32768)
                .withParallelism(4)
                .build()
        val binaryVault = header[7] == 2.toByte()
        val secret = if (binaryVault) {
            Mac.getInstance("HmacSHA256").apply {
                init(SecretKeySpec(V2_DOMAIN.toByteArray(), "HmacSHA256"))
                update("zentradeck-vault-v2:".toByteArray())
            }.doFinal(pass.toByteArray())
        } else pass.toByteArray()
        val key = ByteArray(32)
        try {
            Argon2BytesGenerator().apply { init(params) }.generateBytes(secret, key)
            return Cipher.getInstance("AES/GCM/NoPadding").apply {
                init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
                updateAAD(header)
                if (binaryVault) updateAAD(V2_AAD.toByteArray())
            }
        } finally {
            key.fill(0)
            secret.fill(0)
        }
    }

    fun export(hosts: List<Host>, password: String): ByteArray {
        val random = SecureRandom()
        val header = magic + ByteArray(16).also(random::nextBytes)
        val nonce = ByteArray(12).also(random::nextBytes)
        val rows = JSONArray()
        hosts.forEach { h ->
            rows.put(
                JSONObject(h.desktop)
                    .put("id", h.id)
                    .put("name", h.name)
                    .put("host", h.address)
                    .put("port", h.port)
                    .put("username", h.user)
                    .put("password", h.password)
                    .put(
                        "authType",
                        if (
                            h.privateKey.isNotBlank() ||
                                JSONObject(h.desktop).optString("keyPath").isNotBlank()
                        )
                            "key"
                        else "password",
                    )
                    .put("privateKey", h.privateKey)
                    .put("group", h.group)
                    .put("useProxy", h.proxyHost.isNotBlank())
                    .put("proxyHost", h.proxyHost)
                    .put("proxyPort", h.proxyPort)
                    .put("proxyUser", h.proxyUser)
                    .put("proxyPass", h.proxyPass)
            )
        }
        val payload =
            JSONObject()
                .put("version", 1)
                .put("exportedAt", Instant.now().toString())
                .put("servers", rows)
        return Base64.encode(
            header +
                nonce +
                cipher(password, header, nonce, Cipher.ENCRYPT_MODE)
                    .doFinal(payload.toString().toByteArray()),
            Base64.NO_WRAP,
        )
    }

    fun import(bytes: ByteArray, password: String): List<Host> {
        val binaryVault = bytes.firstOrNull() == v2Magic[0]
        val raw = if (binaryVault) bytes else Base64.decode(bytes, Base64.DEFAULT)
        val expectedMagic = if (binaryVault) v2Magic else magic
        require(raw.size >= 52 && raw.copyOfRange(0, 8).contentEquals(expectedMagic)) {
            "Unsupported Nodex inventory"
        }
        val plain =
            cipher(password, raw.copyOfRange(0, 24), raw.copyOfRange(24, 36), Cipher.DECRYPT_MODE)
                .doFinal(raw, 36, raw.size - 36)
        val payload = JSONObject(plain.toString(Charsets.UTF_8))
        require(payload.getInt("version") in 1..2) { "Unsupported inventory payload version" }
        val rows = payload.getJSONArray("servers")
        return (0 until rows.length()).mapNotNull { i ->
            rows.getJSONObject(i).run {
                if (optBoolean("isDemo") || optString("id").startsWith("demo-")) return@run null
                val host = getString("host").trim()
                val port = optInt("port", 22)
                require(
                    host.isNotEmpty() && port in 1..65535 && getString("username").isNotBlank()
                ) {
                    "Invalid profile in inventory"
                }
                Host(
                    optString("id").ifBlank { java.util.UUID.randomUUID().toString() },
                    optString("name").ifBlank { host },
                    host,
                    port,
                    getString("username"),
                    optString("password"),
                    optString("privateKey"),
                    optString("group"),
                    if (optBoolean("useProxy")) optString("proxyHost") else "",
                    optInt("proxyPort", 1080),
                    optString("proxyUser"),
                    optString("proxyPass"),
                    toString(),
                )
            }
        }
    }

    fun config(text: String): List<Host> {
        val hosts = mutableListOf<Host>()
        var aliases = emptyList<String>()
        var props = mutableMapOf<String, String>()
        fun flush() {
            for (alias in aliases) {
                val user = props["user"].orEmpty()
                val port = props["port"]?.toIntOrNull() ?: 22
                if (port in 1..65535)
                    hosts +=
                        Host(
                            name = alias,
                            address = props["hostname"] ?: alias,
                            user = user,
                            port = port,
                        )
            }
        }
        for (line in text.lineSequence()) {
            val f = line.substringBefore('#').trim().split(Regex("[=\\s]+"), limit = 2)
            if (f.size != 2) continue
            val name = f[0].lowercase()
            val value = f[1].trim().trim('"')
            if (name == "host" || name == "match") {
                flush()
                aliases =
                    if (name == "host")
                        value.split(Regex("\\s+")).filter { a -> a.none { it in "*?!" } }
                    else emptyList()
                props = mutableMapOf()
            } else props.putIfAbsent(name, value)
        }
        flush()
        return hosts
    }
}
