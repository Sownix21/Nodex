package io.github.sownix21.nodex

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import java.io.File
import java.security.KeyStore
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import org.json.JSONArray
import org.json.JSONObject

data class Host(
    val id: String = UUID.randomUUID().toString(),
    val name: String = "",
    val address: String = "",
    val port: Int = 22,
    val user: String = "",
    val password: String = "",
    val privateKey: String = "",
    val group: String = "",
    val proxyHost: String = "",
    val proxyPort: Int = 1080,
    val proxyUser: String = "",
    val proxyPass: String = "",
    val desktop: String = "{}",
) {
    val endpoint
        get() = if (port == 22) address else "[$address]:$port"

    fun json() =
        JSONObject()
            .put("id", id)
            .put("name", name)
            .put("address", address)
            .put("port", port)
            .put("user", user)
            .put("password", password)
            .put("key", privateKey)
            .put("group", group)
            .put("proxyHost", proxyHost)
            .put("proxyPort", proxyPort)
            .put("proxyUser", proxyUser)
            .put("proxyPass", proxyPass)
            .put("desktop", desktop)
}

class Vault(context: Context) {
    private val file = AtomicFile(File(context.noBackupFilesDir, "hosts.enc"))
    private val alias = "nodex.inventory.v1"
    private val key: SecretKey by lazy {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(alias, null) as? SecretKey)
            ?: KeyGenerator.getInstance("AES", "AndroidKeyStore").run {
                init(
                    KeyGenParameterSpec.Builder(
                            alias,
                            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
                        )
                        .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                        .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                        .build()
                )
                generateKey()
            }
    }

    fun encrypt(bytes: ByteArray): ByteArray {
        val cipher =
            Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key) }
        return cipher.iv + cipher.doFinal(bytes)
    }

    fun decrypt(bytes: ByteArray): ByteArray {
        val cipher =
            Cipher.getInstance("AES/GCM/NoPadding").apply {
                init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, bytes.copyOfRange(0, 12)))
            }
        return cipher.doFinal(bytes, 12, bytes.size - 12)
    }

    data class Inventory(val hosts: List<Host>, val pins: Map<String, String>)

    fun read(): Inventory {
        val bytes =
            try {
                file.readFully()
            } catch (_: java.io.FileNotFoundException) {
                return Inventory(emptyList(), emptyMap())
            }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, bytes.copyOfRange(0, 12)))
        val data = JSONObject(String(cipher.doFinal(bytes, 12, bytes.size - 12), Charsets.UTF_8))
        val hosts = data.getJSONArray("hosts")
        val pins = data.getJSONObject("pins")
        return Inventory(
            List(hosts.length()) { i ->
                hosts.getJSONObject(i).run {
                    Host(
                        getString("id"),
                        getString("name"),
                        getString("address"),
                        getInt("port"),
                        getString("user"),
                        getString("password"),
                        getString("key"),
                        optString("group"),
                        optString("proxyHost"),
                        optInt("proxyPort", 1080),
                        optString("proxyUser"),
                        optString("proxyPass"),
                        optString("desktop", "{}"),
                    )
                }
            },
            pins.keys().asSequence().associateWith { pins.getString(it) },
        )
    }

    fun write(data: Inventory) {
        val json =
            JSONObject()
                .put("hosts", JSONArray().apply { data.hosts.forEach { put(it.json()) } })
                .put("pins", JSONObject(data.pins))
                .toString()
        val cipher =
            Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key) }
        val blob = cipher.iv + cipher.doFinal(json.toByteArray())
        val out = file.startWrite()
        try {
            out.write(blob)
            file.finishWrite(out)
        } catch (e: Exception) {
            file.failWrite(out)
            throw e
        }
    }
}
