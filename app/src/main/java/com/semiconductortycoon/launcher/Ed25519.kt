package com.semiconductortycoon.launcher

import android.content.Context
import android.util.Base64
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.bouncycastle.crypto.params.Ed25519PublicKeyParameters
import org.bouncycastle.crypto.signers.Ed25519Signer

/**
 * 原版用 ed25519-dalek 校验 manifest.json / launcher-manifest.json 的分离签名。
 * 这里用 BouncyCastle 的轻量 API，行为等价。
 */
object Ed25519 {

    fun verify(publicKeyHex: String, message: ByteArray, signatureEncoded: String?): Boolean {
        if (signatureEncoded.isNullOrBlank()) return false
        val key = decodeHex(publicKeyHex) ?: return false
        if (key.size != 32) return false
        if (key.all { it == 0.toByte() }) return false
        for (sig in signatureCandidates(signatureEncoded)) {
            if (sig.size != 64) continue
            val ok = runCatching {
                val signer = Ed25519Signer()
                signer.init(false, Ed25519PublicKeyParameters(key, 0))
                signer.update(message, 0, message.size)
                signer.verifySignature(sig)
            }.getOrDefault(false)
            if (ok) return true
        }
        return false
    }

    fun signatureCandidates(value: String): List<ByteArray> {
        val out = ArrayList<ByteArray>(2)
        decodeHex(value)?.let { out.add(it) }
        decodeBase64(value)?.let { out.add(it) }
        return out
    }

    /**
     * 生成「去掉 signature 字段 + 递归键排序 + 紧凑」的规范 JSON。
     * 原版把 serde_json::Value 反序列化后 remove("signature") 再 to_vec()，
     * serde_json 默认 Map 是 BTreeMap，键天然有序，与此一致。
     */
    fun canonicalWithoutSignature(body: String): ByteArray? {
        val root = runCatching { appJson.parseToJsonElement(body) }.getOrNull() as? JsonObject ?: return null
        val stripped = root.filterKeys { it != "signature" }
        val sorted = sortKeys(JsonObject(stripped))
        return sorted.toString().toByteArray(Charsets.UTF_8)
    }

    private fun sortKeys(element: JsonElement): JsonElement = when (element) {
        is JsonObject -> {
            val sorted = element.entries.sortedBy { it.key }
            JsonObject(sorted.associate { it.key to sortKeys(it.value) })
        }
        is JsonArray -> JsonArray(element.map { sortKeys(it) })
        is JsonPrimitive -> element
        else -> element
    }

    fun decodeHex(value: String): ByteArray? {
        val s = value.trim().removePrefix("0x").removePrefix("0X")
        if (s.isEmpty() || s.length % 2 != 0) return null
        if (s.any { it !in "0123456789abcdefABCDEF" }) return null
        return ByteArray(s.length / 2) { i -> s.substring(i * 2, i * 2 + 2).toInt(16).toByte() }
    }

    private fun decodeBase64(value: String): ByteArray? = runCatching {
        Base64.decode(value.trim(), Base64.DEFAULT)
    }.getOrNull()?.takeIf { it.isNotEmpty() }

    fun toHex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it) }
}

/**
 * 公钥来自 assets/pubkey.txt（hex，64 字符）。
 * 原版把公钥硬编码进二进制，由 `stpack sync-keys` 在打包时写入；
 * 移植后改成一个资源文件，用 tools/sync-keys.py 写入。
 */
object Keyring {
    private const val ASSET = "pubkey.txt"
    @Volatile private var cached: String? = null

    const val EMPTY_MESSAGE = "启动器内置公钥无效，请先执行 stpack sync-keys"

    fun publicKey(ctx: Context): String {
        cached?.let { return it }
        val hex = runCatching {
            ctx.assets.open(ASSET).bufferedReader().use { it.readText() }.trim()
        }.getOrDefault("")
        val normalized = hex.replace(Regex("[^0-9a-fA-F]"), "")
        if (normalized.length != 64) {
            cached = ""
            return ""
        }
        cached = normalized
        return normalized
    }

    fun isConfigured(ctx: Context): Boolean = publicKey(ctx).length == 64
}
