package space.ondavi.android

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import io.github.jan.supabase.auth.SessionManager
import io.github.jan.supabase.auth.exception.NoSessionFoundException
import io.github.jan.supabase.auth.user.UserSession
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import java.io.FileNotFoundException
import java.security.GeneralSecurityException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal class EncryptedAccountSession(
    private val file: AtomicFile,
    private val keyName: String = "ondavi-auth-session"
) : SessionManager {
    private val lock = Mutex()
    private val codec = Json { ignoreUnknownKeys = true }

    override suspend fun saveSession(session: UserSession) = withContext(Dispatchers.IO) {
        lock.withLock {
            val cipher = Cipher.getInstance(TRANSFORMATION).apply { init(Cipher.ENCRYPT_MODE, key()) }
            check(cipher.iv.size == IV_BYTES)
            val payload = codec.encodeToString(UserSession.serializer(), session).encodeToByteArray()
            val bytes = byteArrayOf(VERSION) + cipher.iv + cipher.doFinal(payload)
            val stream = file.startWrite()
            try {
                stream.write(bytes)
                file.finishWrite(stream)
            } catch (error: Exception) {
                file.failWrite(stream)
                throw error
            }
        }
    }

    override suspend fun loadSession(): UserSession = withContext(Dispatchers.IO) {
        lock.withLock {
            val bytes = try {
                file.readFully()
            } catch (_: FileNotFoundException) {
                throw NoSessionFoundException()
            }
            if (bytes.size <= 1 + IV_BYTES || bytes[0] != VERSION) return@withLock invalidSession()
            try {
                val iv = bytes.copyOfRange(1, 1 + IV_BYTES)
                val cipher = Cipher.getInstance(TRANSFORMATION).apply {
                    init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, iv))
                }
                val json = cipher.doFinal(bytes, 1 + IV_BYTES, bytes.size - 1 - IV_BYTES).decodeToString()
                codec.decodeFromString(UserSession.serializer(), json)
            } catch (_: GeneralSecurityException) {
                invalidSession()
            } catch (_: SerializationException) {
                invalidSession()
            }
        }
    }

    override suspend fun deleteSession() = withContext(Dispatchers.IO) {
        lock.withLock { file.delete() }
    }

    private fun invalidSession(): Nothing {
        file.delete()
        throw NoSessionFoundException()
    }

    private fun key(): SecretKey {
        val existing = KeyStore.getInstance(KEYSTORE).apply { load(null) }.getKey(keyName, null)
        if (existing is SecretKey) return existing
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(keyName, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return generator.generateKey()
    }

    companion object {
        private const val KEYSTORE = "AndroidKeyStore"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val IV_BYTES = 12
        private const val VERSION: Byte = 1
    }
}
