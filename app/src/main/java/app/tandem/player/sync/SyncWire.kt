package app.tandem.player.sync

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** What a TV's pairing code says: where it is, and a secret only someone who can see the screen knows. */
data class PairCode(val host: String, val port: Int, val key: String) {
    /** 26 letters and digits, in groups for typing. */
    fun text(): String {
        val ip = host.split('.').map { it.toInt().toByte() }.toByteArray()
        return Base32.encode(ip + byteArrayOf((port shr 8).toByte(), port.toByte()) + Base32.decode(key)!!)
    }

    companion object {
        const val PREFIX = "TANDEM:"
        const val KEY_BYTES = 10

        fun newKey(): String = Base32.encode(ByteArray(KEY_BYTES).also(SecureRandom()::nextBytes))

        fun parse(input: String): PairCode? {
            val b = Base32.decode(input.trim().uppercase().removePrefix(PREFIX)) ?: return null
            if (b.size != 6 + KEY_BYTES) return null
            val host = b.take(4).joinToString(".") { (it.toInt() and 0xFF).toString() }
            val port = ((b[4].toInt() and 0xFF) shl 8) or (b[5].toInt() and 0xFF)
            return PairCode(host, port, Base32.encode(b.copyOfRange(6, b.size)))
        }
    }
}

/** Base 32 without letters that look like digits. */
object Base32 {
    private const val LETTERS = "0123456789ABCDEFGHJKMNPQRSTVWXYZ"

    fun encode(bytes: ByteArray): String {
        val out = StringBuilder()
        var held = 0
        var bits = 0
        for (b in bytes) {
            held = (held shl 8) or (b.toInt() and 0xFF)
            bits += 8
            while (bits >= 5) { bits -= 5; out.append(LETTERS[(held shr bits) and 31]) }
            held = held and ((1 shl bits) - 1)
        }
        if (bits > 0) out.append(LETTERS[(held shl (5 - bits)) and 31])
        return out.toString()
    }

    fun decode(text: String): ByteArray? {
        val out = ArrayList<Byte>()
        var held = 0
        var bits = 0
        for (c in text) {
            if (c == ' ' || c == '-') continue
            val v = LETTERS.indexOf(when (c) { 'O' -> '0'; 'I', 'L' -> '1'; else -> c })
            if (v < 0) return null
            held = (held shl 5) or v
            bits += 5
            if (bits >= 8) { bits -= 8; out += (held shr bits).toByte() }
            held = held and ((1 shl bits) - 1)
        }
        return out.toByteArray()
    }
}

/** One encrypted message each way. Anything not made with the pairing secret is refused. */
object Wire {
    private const val MAX = 8 * 1024 * 1024

    private fun cipher(mode: Int, secret: String, iv: ByteArray, from: String) = Cipher.getInstance("AES/GCM/NoPadding").apply {
        val key = MessageDigest.getInstance("SHA-256").digest("tandem-sync-1:$secret".encodeToByteArray())
        init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
        updateAAD(from.encodeToByteArray())
    }

    fun send(out: OutputStream, secret: String, from: String, text: String) {
        val packed = java.io.ByteArrayOutputStream().also { b -> GZIPOutputStream(b).use { it.write(text.encodeToByteArray()) } }.toByteArray()
        val iv = ByteArray(12).also(SecureRandom()::nextBytes)
        val body = cipher(Cipher.ENCRYPT_MODE, secret, iv, from).doFinal(packed)
        DataOutputStream(out).run { writeInt(iv.size + body.size); write(iv); write(body); flush() }
    }

    fun receive(input: InputStream, secret: String, from: String): String {
        val data = DataInputStream(input)
        val size = data.readInt()
        if (size !in 13..MAX) throw IOException("Bad message")
        val all = ByteArray(size).also(data::readFully)
        val packed = cipher(Cipher.DECRYPT_MODE, secret, all.copyOf(12), from).doFinal(all, 12, size - 12)
        val text = GZIPInputStream(packed.inputStream()).use { it.readBytes() }
        return text.decodeToString()
    }
}