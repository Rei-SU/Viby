package space.ondavi.android

import android.content.Context
import android.util.AtomicFile
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.auth.Auth
import io.github.jan.supabase.auth.FlowType
import io.github.jan.supabase.auth.OtpType
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.auth.exception.AuthRestException
import io.github.jan.supabase.auth.providers.builtin.Email
import io.github.jan.supabase.auth.providers.builtin.OTP
import io.github.jan.supabase.auth.status.SessionStatus
import io.github.jan.supabase.auth.user.UserInfo
import io.github.jan.supabase.createSupabaseClient
import io.github.jan.supabase.functions.Functions
import io.github.jan.supabase.functions.functions
import io.github.jan.supabase.logging.LogLevel
import io.github.jan.supabase.postgrest.Postgrest
import io.github.jan.supabase.realtime.Realtime
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.http.isSuccess
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.FileNotFoundException
import java.util.UUID

internal enum class AccountCode { Signup, SignIn, Recovery }

internal sealed interface AndroidAccountStatus {
    data object Starting : AndroidAccountStatus
    data object SignedOut : AndroidAccountStatus
    data class WaitingForCode(val email: String, val reason: AccountCode) : AndroidAccountStatus
    data class SignedIn(val userId: UUID, val email: String) : AndroidAccountStatus
    data class Recovering(val email: String) : AndroidAccountStatus
}

internal class AccountAuth private constructor(context: Context) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Mutex()
    private val network = NetworkMode.get(context)
    private val vault = EncryptedAccountSession(AtomicFile(File(context.noBackupFilesDir, "account-session")))
    private val pendingFile = AtomicFile(File(context.noBackupFilesDir, "account-code"))
    private var pending: AndroidAccountStatus.WaitingForCode? = null
    private val status = MutableStateFlow<AndroidAccountStatus>(AndroidAccountStatus.Starting)
    val state = status.asStateFlow()
    val client: SupabaseClient = createSupabaseClient(BuildConfig.ACCOUNT_URL, BuildConfig.ACCOUNT_PUBLIC_KEY) {
        httpEngine = OkHttp.create()
        defaultLogLevel = LogLevel.NONE
        install(Auth) {
            sessionManager = vault
            flowType = FlowType.PKCE
        }
        install(Postgrest)
        install(Functions)
        install(Realtime)
    }
    private val auth get() = client.auth

    init {
        scope.launch {
            lock.withLock {
                pending = readPending()
                auth.awaitInitialization()
                publish()
            }
            auth.sessionStatus.collect {
                lock.withLock { publish() }
            }
        }
    }

    suspend fun signUp(email: String, password: String) = action {
        requireSignedOut()
        val address = email.trim()
        val user = auth.signUpWith(Email, redirectUrl = null) {
            this.email = address
            this.password = password
        }
        if (user?.identities?.isEmpty() == true) {
            error("An account already uses that address. Sign in instead.")
        }
        savePending(if (auth.currentUserOrNull() == null) {
            AndroidAccountStatus.WaitingForCode(address, AccountCode.Signup)
        } else null)
    }

    suspend fun signIn(email: String, password: String) = action {
        requireSignedOut()
        val address = email.trim()
        try {
            auth.signInWith(Email, redirectUrl = null) {
                this.email = address
                this.password = password
            }
            savePending(null)
        } catch (error: AuthRestException) {
            if (error.error != "email_not_confirmed") throw error
            savePending(AndroidAccountStatus.WaitingForCode(address, AccountCode.Signup))
            try {
                auth.resendEmail(OtpType.Email.SIGNUP, address, redirectUrl = null)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // The code screen keeps the resend action available.
            }
        }
    }

    suspend fun sendCode(email: String, reason: AccountCode) = action {
        requireSignedOut()
        requestCode(email.trim(), reason)
    }

    suspend fun resend() = action {
        requireSignedOut()
        val request = checkNotNull(pending) { "Request a code first." }
        requestCode(request.email, request.reason)
    }

    suspend fun verify(code: String) = action {
        requireSignedOut()
        val request = checkNotNull(pending) { "Request a code first." }
        val digits = code.filter { it in '0'..'9' }.take(10)
        require(digits.length >= 6) { "Enter the code from the email." }
        val type = when (request.reason) {
            AccountCode.Signup -> OtpType.Email.SIGNUP
            AccountCode.SignIn -> OtpType.Email.EMAIL
            AccountCode.Recovery -> OtpType.Email.RECOVERY
        }
        try {
            auth.verifyEmailOtp(type, request.email, digits)
        } catch (error: AuthRestException) {
            if (type == OtpType.Email.RECOVERY || error.error != "otp_expired") throw error
            val alternate = if (type == OtpType.Email.SIGNUP) OtpType.Email.EMAIL else OtpType.Email.SIGNUP
            auth.verifyEmailOtp(alternate, request.email, digits)
        }
        check(auth.currentUserOrNull() != null) { "Request a new verification code." }
        if (request.reason != AccountCode.Recovery) savePending(null)
    }

    suspend fun updatePassword(password: String) = action {
        require(auth.currentUserOrNull() != null) { "Sign in again to update your password." }
        auth.updateUser(redirectUrl = null) { this.password = password }
        savePending(null)
    }

    suspend fun signOut() = action {
        try {
            if (network.state.value.offline) auth.clearSession() else auth.signOut()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            auth.clearSession()
        }
        vault.deleteSession()
        savePending(null)
    }

    suspend fun deleteAccount(id: UUID) = action {
        check((status.value as? AndroidAccountStatus.SignedIn)?.userId == id &&
            auth.currentUserOrNull()?.id == id.toString()) { "Sign in again to delete this account." }
        val response = client.functions.invoke("delete-account")
        check(response.status.isSuccess()) { "Couldn’t delete this account. Try again." }
        auth.clearSession()
        vault.deleteSession()
        savePending(null)
    }

    private suspend fun requestCode(email: String, reason: AccountCode) {
        require(email.isNotBlank()) { "Enter your email address." }
        when (reason) {
            AccountCode.Signup -> auth.resendEmail(OtpType.Email.SIGNUP, email, redirectUrl = null)
            AccountCode.SignIn -> auth.signInWith(OTP, redirectUrl = null) {
                this.email = email
                createUser = false
            }
            AccountCode.Recovery -> auth.resetPasswordForEmail(email, redirectUrl = null)
        }
        savePending(AndroidAccountStatus.WaitingForCode(email, reason))
    }

    private suspend fun action(run: suspend () -> Unit) = withContext(Dispatchers.IO) {
        lock.withLock {
            auth.awaitInitialization()
            if (status.value == AndroidAccountStatus.Starting) pending = readPending()
            try {
                run()
            } finally {
                publish()
            }
        }
    }

    private fun requireSignedOut() {
        check(auth.currentUserOrNull() == null && status.value !is AndroidAccountStatus.SignedIn &&
            status.value !is AndroidAccountStatus.Recovering) { "Sign out of the current account first." }
    }

    private suspend fun publish() {
        val user = when (val current = auth.sessionStatus.value) {
            SessionStatus.Initializing -> return
            is SessionStatus.Authenticated -> current.session.user
            is SessionStatus.RefreshFailure -> vault.loadSessionOrNull()?.user
            is SessionStatus.NotAuthenticated -> null
        }
        status.value = user?.let(::identity) ?: pending ?: AndroidAccountStatus.SignedOut
    }

    private fun identity(user: UserInfo): AndroidAccountStatus? {
        val userId = runCatching { UUID.fromString(user.id) }.getOrNull() ?: return null
        val email = user.email.orEmpty()
        return if (pending?.reason == AccountCode.Recovery) AndroidAccountStatus.Recovering(email)
        else AndroidAccountStatus.SignedIn(userId, email)
    }

    private fun readPending(): AndroidAccountStatus.WaitingForCode? {
        val raw = try {
            pendingFile.readFully().decodeToString()
        } catch (_: FileNotFoundException) {
            return null
        }
        val json = JSONObject(raw)
        val email = json.getString("email")
        val reason = AccountCode.entries.firstOrNull { it.name == json.getString("reason") } ?: return null
        return AndroidAccountStatus.WaitingForCode(email, reason)
    }

    private fun savePending(next: AndroidAccountStatus.WaitingForCode?) {
        if (next == null) pendingFile.delete() else {
            val bytes = JSONObject().put("email", next.email).put("reason", next.reason.name).toString().encodeToByteArray()
            val stream = pendingFile.startWrite()
            try {
                stream.write(bytes)
                pendingFile.finishWrite(stream)
            } catch (error: Exception) {
                pendingFile.failWrite(stream)
                throw error
            }
        }
        pending = next
    }

    companion object {
        @Volatile private var instance: AccountAuth? = null

        fun get(context: Context): AccountAuth = instance ?: synchronized(this) {
            instance ?: AccountAuth(context.applicationContext).also { instance = it }
        }
    }
}
