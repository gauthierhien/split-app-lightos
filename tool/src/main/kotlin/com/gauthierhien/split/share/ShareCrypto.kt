package com.gauthierhien.split.share

import com.gauthierhien.split.model.Person
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.net.URI
import java.security.SecureRandom
import java.util.Base64
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * What two phones share (spec section 7.3): the group's id on the relay and the AES-256 key.
 * Both travel only in the QR code. The relay never sees [key]. The code also says who showed
 * it ([owner]), so the phone that scans it becomes the other person; [owner] is not stored, the
 * phone showing the code fills it in.
 */
data class ShareLink(val listId: String, val key: ByteArray, val owner: Person = Person.A) {
    init {
        require(LIST_ID.matches(listId)) { "bad list id" }
        require(key.size == KEY_BYTES) { "bad key" }
    }

    /** `split://v1?id=...&k=...&p=a`, the text of the QR code. */
    fun toUri(): String = "$SCHEME://v1?id=$listId&k=${b64url(key)}&p=${if (owner == Person.A) "a" else "b"}"

    /** The relay token: HMAC-SHA256 of a fixed label under the key, so it reveals nothing of the key. */
    fun token(): String {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        return b64url(mac.doFinal(TOKEN_LABEL.toByteArray(Charsets.UTF_8)))
    }

    override fun equals(other: Any?) = other is ShareLink && listId == other.listId && key.contentEquals(other.key)
    override fun hashCode() = 31 * listId.hashCode() + key.contentHashCode()
    override fun toString() = "ShareLink($listId)"

    companion object {
        const val SCHEME = "split"
        const val KEY_BYTES = 32
        private const val ID_BYTES = 16
        private const val TOKEN_LABEL = "split relay token v1"
        private val LIST_ID = Regex("^[A-Za-z0-9_-]{22,64}$")

        /** A new group id (128 random bits) and key (256 random bits). */
        fun create(owner: Person, random: SecureRandom = SecureRandom()): ShareLink {
            val id = ByteArray(ID_BYTES).also(random::nextBytes)
            val key = ByteArray(KEY_BYTES).also(random::nextBytes)
            return ShareLink(b64url(id), key, owner)
        }

        /** Null for anything that isn't a Split code (another QR code, a damaged one). */
        fun parse(text: String): ShareLink? = runCatching {
            val uri = URI(text.trim())
            if (uri.scheme != SCHEME || uri.host != "v1") return null
            val params = uri.rawQuery.split("&").associate { it.substringBefore("=") to it.substringAfter("=", "") }
            ShareLink(params.getValue("id"), Base64.getUrlDecoder().decode(params.getValue("k")), if (params["p"] == "b") Person.B else Person.A)
        }.getOrNull()

        fun b64url(bytes: ByteArray): String = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }
}

/**
 * The group as the relay stores it: gzip, then AES-256-GCM with a random 96-bit nonce and the
 * group id as associated data (a blob can't be moved to another group). Layout: version byte,
 * nonce, ciphertext with its tag.
 */
object ShareCrypto {
    private const val VERSION: Byte = 1
    private const val NONCE_BYTES = 12
    private const val TAG_BITS = 128
    private val random = SecureRandom()

    fun seal(link: ShareLink, plain: ByteArray): ByteArray {
        val nonce = ByteArray(NONCE_BYTES).also(random::nextBytes)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(link.key, "AES"), GCMParameterSpec(TAG_BITS, nonce))
        cipher.updateAAD(link.listId.toByteArray(Charsets.UTF_8))
        return byteArrayOf(VERSION) + nonce + cipher.doFinal(gzip(plain))
    }

    /** Throws when the blob was not sealed with this link (wrong key, wrong list, altered). */
    fun open(link: ShareLink, sealed: ByteArray): ByteArray {
        require(sealed.size > 1 + NONCE_BYTES && sealed[0] == VERSION) { "unknown blob" }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(
            Cipher.DECRYPT_MODE,
            SecretKeySpec(link.key, "AES"),
            GCMParameterSpec(TAG_BITS, sealed, 1, NONCE_BYTES),
        )
        cipher.updateAAD(link.listId.toByteArray(Charsets.UTF_8))
        return gunzip(cipher.doFinal(sealed, 1 + NONCE_BYTES, sealed.size - 1 - NONCE_BYTES))
    }

    private fun gzip(bytes: ByteArray): ByteArray =
        ByteArrayOutputStream().also { out -> GZIPOutputStream(out).use { it.write(bytes) } }.toByteArray()

    private fun gunzip(bytes: ByteArray): ByteArray = GZIPInputStream(ByteArrayInputStream(bytes)).use { it.readBytes() }
}
