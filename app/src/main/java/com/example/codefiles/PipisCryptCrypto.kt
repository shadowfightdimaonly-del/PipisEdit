package com.example.codefiles

import org.bouncycastle.crypto.generators.Argon2BytesGenerator
import org.bouncycastle.crypto.params.Argon2Parameters
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** Streaming reader for Pipis Crypt's PIPISCR1 AES-256-GCM container. */
object PipisCryptCrypto {
    private val MAGIC = byteArrayOf(0x50, 0x49, 0x50, 0x49, 0x53, 0x43, 0x52, 0x31)
    private const val SALT_SIZE = 16
    private const val NONCE_SIZE = 12
    private const val KEY_SIZE = 32
    private const val TAG_BITS = 128
    private const val BUFFER_SIZE = 64 * 1024

    /** Writes only into app-private cache. A failed GCM tag check deletes the temporary plaintext. */
    fun decryptToTemp(encryptedFile: File, cacheDir: File, password: String): File {
        require(encryptedFile.isFile && encryptedFile.length() >= 52L) { "Файл слишком короткий или повреждён." }
        val temp = File.createTempFile("pipis-archive-", ".zip", cacheDir)
        try {
            DataInputStream(BufferedInputStream(FileInputStream(encryptedFile))).use { input ->
                val magic = ByteArray(MAGIC.size)
                input.readFully(magic)
                require(magic.contentEquals(MAGIC)) { "Неверный формат Pipis Crypt." }
                val salt = ByteArray(SALT_SIZE).also(input::readFully)
                val nonce = ByteArray(NONCE_SIZE).also(input::readFully)
                val key = deriveKey(password.toCharArray(), salt)
                try {
                    val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                    cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BITS, nonce))
                    BufferedOutputStream(FileOutputStream(temp)).use { output ->
                        val buffer = ByteArray(BUFFER_SIZE)
                        while (true) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            val plain = cipher.update(buffer, 0, count)
                            if (plain != null && plain.isNotEmpty()) output.write(plain)
                        }
                        // doFinal validates the GCM authentication tag before the file is accepted.
                        val finalBytes = cipher.doFinal()
                        if (finalBytes.isNotEmpty()) output.write(finalBytes)
                        output.flush()
                    }
                } finally {
                    key.fill(0)
                }
            }
            return temp
        } catch (e: Exception) {
            temp.delete()
            throw IllegalArgumentException("Неверный пароль или повреждённый архив.", e)
        }
    }

    private fun deriveKey(password: CharArray, salt: ByteArray): ByteArray {
        val params = Argon2Parameters.Builder(Argon2Parameters.ARGON2_id)
            .withVersion(Argon2Parameters.ARGON2_VERSION_13)
            .withIterations(3)
            .withMemoryAsKB(32768)
            .withParallelism(1)
            .withSalt(salt)
            .build()
        return ByteArray(KEY_SIZE).also { key ->
            try {
                Argon2BytesGenerator().apply { init(params) }.generateBytes(password, key)
            } finally {
                password.fill(0.toChar())
            }
        }
    }
}
