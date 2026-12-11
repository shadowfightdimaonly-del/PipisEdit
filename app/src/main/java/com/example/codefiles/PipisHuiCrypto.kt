package com.example.codefiles

import org.bouncycastle.crypto.generators.Argon2BytesGenerator
import org.bouncycastle.crypto.params.Argon2Parameters
import java.io.ByteArrayInputStream
import java.io.DataInputStream
import java.io.File
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** Reads/writes the exact PIPISCR1 container used by Pipis Crypt. */
object PipisHuiCrypto {
    private val MAGIC = byteArrayOf(0x50, 0x49, 0x50, 0x49, 0x53, 0x43, 0x52, 0x31)
    private const val SALT_SIZE = 16
    private const val NONCE_SIZE = 12
    private const val KEY_SIZE = 32
    private const val TAG_BITS = 128
    private const val MAX_HUI_BYTES = 20 * 1024 * 1024

    /** GCM doFinal authenticates the complete payload before returning plaintext. */
    fun decryptFile(file: File, password: String): ByteArray {
        require(file.length() <= MAX_HUI_BYTES + 64) { "Файл слишком большой." }
        val input = DataInputStream(ByteArrayInputStream(file.readBytes()))
        val magic = ByteArray(MAGIC.size)
        input.readFully(magic)
        require(magic.contentEquals(MAGIC)) { "Неподдерживаемый формат .hui." }
        val salt = ByteArray(SALT_SIZE).also(input::readFully)
        val nonce = ByteArray(NONCE_SIZE).also(input::readFully)
        val ciphertext = ByteArray(input.available()).also(input::readFully)
        val key = deriveKey(password.toCharArray(), salt)
        return try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BITS, nonce))
            cipher.doFinal(ciphertext).also { require(it.size <= MAX_HUI_BYTES) { "Расшифрованный файл слишком большой." } }
        } finally { key.fill(0) }
    }

    fun encryptToFile(plain: ByteArray, output: File, password: String) {
        require(plain.size <= MAX_HUI_BYTES) { "Файл слишком большой." }
        val salt = ByteArray(SALT_SIZE).also(SecureRandom()::nextBytes)
        val nonce = ByteArray(NONCE_SIZE).also(SecureRandom()::nextBytes)
        val key = deriveKey(password.toCharArray(), salt)
        try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BITS, nonce))
            val encrypted = cipher.doFinal(plain)
            output.outputStream().buffered().use { out ->
                out.write(MAGIC); out.write(salt); out.write(nonce); out.write(encrypted); out.flush()
            }
        } finally { key.fill(0) }
    }

    private fun deriveKey(password: CharArray, salt: ByteArray): ByteArray {
        val parameters = Argon2Parameters.Builder(Argon2Parameters.ARGON2_id)
            .withVersion(Argon2Parameters.ARGON2_VERSION_13)
            .withIterations(3).withMemoryAsKB(32768).withParallelism(1).withSalt(salt).build()
        return ByteArray(KEY_SIZE).also { key ->
            Argon2BytesGenerator().apply { init(parameters) }.generateBytes(password, key)
            password.fill('\u0000')
        }
    }
}