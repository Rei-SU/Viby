package space.ondavi.android

import android.util.AtomicFile
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.jan.supabase.auth.user.UserSession
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.security.KeyStore
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class EncryptedAccountSessionTest {
    @Test
    fun storesNoPlaintextAndRejectsTamperedCiphertext() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val base = File.createTempFile("auth-vault-test-", ".enc", context.cacheDir)
        val file = AtomicFile(base)
        val alias = "ondavi-test-${UUID.randomUUID()}"
        try {
            val vault = EncryptedAccountSession(file, alias)
            val session = UserSession(
                accessToken = "sample-not-a-real-access-token",
                refreshToken = "sample-not-a-real-refresh-token",
                expiresIn = 3600,
                tokenType = "bearer"
            )
            vault.saveSession(session)
            val bytes = file.readFully()
            assertFalse(bytes.decodeToString().contains(session.accessToken))
            assertEquals(session, EncryptedAccountSession(file, alias).loadSession())
            bytes[bytes.lastIndex] = (bytes.last().toInt() xor 1).toByte()
            base.writeBytes(bytes)
            assertNull(vault.loadSessionOrNull())
        } finally {
            file.delete()
            KeyStore.getInstance("AndroidKeyStore").apply { load(null); deleteEntry(alias) }
        }
    }
}
