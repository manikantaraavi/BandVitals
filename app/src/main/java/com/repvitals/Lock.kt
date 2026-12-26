package com.repvitals

import java.security.SecureRandom
import java.text.Normalizer
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * A password on a backup file: AES-256-GCM, with the key made from the password by PBKDF2. The file is a mark, a salt, a nonce and the locked
 * bytes. GCM also notices any change to the file. The password itself is never saved, so nobody can bring back a forgotten one.
 */
object Lock {
    class Key(val salt: ByteArray, val bytes: ByteArray)
    private val MARK = "BVLOCK01".toByteArray()
    private const val ROUNDS = 310_000
    const val SHORTEST = 8

    fun locked(b: ByteArray) = b.size > MARK.size + 16 + 12 + 16 && MARK.indices.all { b[it] == MARK[it] }
    fun key(password: String, salt: ByteArray = ByteArray(16).also(SecureRandom()::nextBytes)): Key {
        // The same letters can be typed as different codes on another keyboard.
        val spec = PBEKeySpec(Normalizer.normalize(password, Normalizer.Form.NFKC).toCharArray(), salt, ROUNDS, 256)
        try { return Key(salt, SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded) } finally { spec.clearPassword() }
    }
    private fun cipher(mode: Int, k: Key, nonce: ByteArray) = Cipher.getInstance("AES/GCM/NoPadding").apply { init(mode, SecretKeySpec(k.bytes, "AES"), GCMParameterSpec(128, nonce)); updateAAD(MARK); updateAAD(k.salt) }
    fun close(b: ByteArray, k: Key): ByteArray { val nonce = ByteArray(12).also(SecureRandom()::nextBytes); return MARK + k.salt + nonce + cipher(Cipher.ENCRYPT_MODE, k, nonce).doFinal(b) }
    fun salt(b: ByteArray) = b.copyOfRange(MARK.size, MARK.size + 16)
    /** Throws words for the user when the password is wrong or the file was changed. The two can't be told apart. */
    fun open(b: ByteArray, k: Key): ByteArray { val at = MARK.size + 16
        return try { cipher(Cipher.DECRYPT_MODE, k, b.copyOfRange(at, at + 12)).doFinal(b, at + 12, b.size - at - 12) } catch (e: java.security.GeneralSecurityException) { throw BackupException("That password doesn't open this backup, or the file is damaged") } }
}
