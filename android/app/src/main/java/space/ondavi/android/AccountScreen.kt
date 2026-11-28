package space.ondavi.android

import android.text.format.DateFormat
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.jan.supabase.auth.exception.AuthRestException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Date
import java.util.UUID

private enum class AccountForm(val action: String, val needsPassword: Boolean = false) {
    SignIn("Sign in", true),
    SignUp("Create account", true),
    EmailCode("Send sign-in code"),
    ResetPassword("Send recovery code")
}

@Composable
internal fun AccountScreen(account: AccountCoordinator, offline: Boolean, onBack: () -> Unit, modifier: Modifier = Modifier) {
    val status by account.status.collectAsStateWithLifecycle()
    val profile by account.profile.collectAsStateWithLifecycle()
    val sync by account.sync.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var form by remember { mutableStateOf(AccountForm.SignIn) }
    var email by remember { mutableStateOf("") }
    var password by remember(status) { mutableStateOf("") }
    var code by remember(status) { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember(status) { mutableStateOf<String?>(null) }
    var exported by remember(status) { mutableStateOf(false) }
    var exportingAccount by rememberSaveable { mutableStateOf<String?>(null) }
    var exportingGeneration by rememberSaveable { mutableStateOf<Long?>(null) }
    var deleteProfile by remember { mutableStateOf<AccountProfile.Ready?>(null) }

    fun submit(failureMessage: String? = null, work: suspend () -> Unit) {
        if (busy) return
        busy = true
        error = null
        exported = false
        scope.launch {
            try {
                work()
                password = ""
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                error = failureMessage ?: accountError(failure)
            } finally {
                busy = false
            }
        }
    }

    fun signOut() = submit {
        withContext(NonCancellable) { account.auth.signOut() }
        form = AccountForm.SignIn
    }

    val exportFile = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        val id = exportingAccount?.let { UUID.fromString(it) }
        val generation = exportingGeneration
        exportingAccount = null
        exportingGeneration = null
        if (uri != null && id != null && generation != null && account.readyProfile() == AccountProfile.Ready(id, generation)) {
            submit("Couldn’t save the library export. Try choosing another file.") {
                account.exportTo(id, uri)
                exported = true
            }
        }
    }

    Column(modifier.verticalScroll(rememberScrollState())) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            OndaviBackButton(onBack, Modifier.padding(horizontal = 10.dp))
            Text("Account", style = MaterialTheme.typography.headlineSmall)
        }
        Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            when (val current = status) {
                AndroidAccountStatus.Starting -> LinearProgressIndicator(Modifier.fillMaxWidth())
                AndroidAccountStatus.SignedOut -> {
                    Text("Sign in to keep your library in sync with Ondavi on another device.")
                    OutlinedTextField(
                        email, { email = it }, Modifier.fillMaxWidth(), enabled = !busy,
                        label = { Text("Email") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email)
                    )
                    if (form.needsPassword) AccountPasswordField(password, { password = it }, !busy)
                    Button(
                        enabled = !busy && !offline && email.isNotBlank() &&
                            (!form.needsPassword || password.isNotEmpty()),
                        onClick = {
                            submit {
                                when (form) {
                                    AccountForm.SignIn -> account.auth.signIn(email, password)
                                    AccountForm.SignUp -> account.auth.signUp(email, password)
                                    AccountForm.EmailCode -> account.auth.sendCode(email, AccountCode.SignIn)
                                    AccountForm.ResetPassword -> account.auth.sendCode(email, AccountCode.Recovery)
                                }
                            }
                        }
                    ) { Text(form.action) }
                    if (form == AccountForm.SignIn) {
                        TextButton(enabled = !busy, onClick = { form = AccountForm.SignUp; error = null }) {
                            Text("Create account")
                        }
                        TextButton(enabled = !busy, onClick = { form = AccountForm.EmailCode; error = null }) {
                            Text("Use an email code")
                        }
                        TextButton(enabled = !busy, onClick = { form = AccountForm.ResetPassword; error = null }) {
                            Text("Forgot password?")
                        }
                    } else {
                        TextButton(enabled = !busy, onClick = { form = AccountForm.SignIn; error = null }) {
                            Text("Back to sign in")
                        }
                    }
                }
                is AndroidAccountStatus.WaitingForCode -> {
                    Text("Enter the code sent to ${current.email}.")
                    OutlinedTextField(
                        code, { text -> code = text.filter { it in '0'..'9' }.take(10) }, Modifier.fillMaxWidth(),
                        enabled = !busy, label = { Text("Email code") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
                    )
                    Button(enabled = code.length >= 6 && !busy && !offline, onClick = { submit { account.auth.verify(code) } }) {
                        Text("Verify code")
                    }
                    TextButton(enabled = !busy && !offline, onClick = { submit { account.auth.resend() } }) {
                        Text("Resend code")
                    }
                    TextButton(enabled = !busy, onClick = ::signOut) { Text("Use a different email") }
                }
                is AndroidAccountStatus.Recovering -> {
                    Text("Choose a new password for ${current.email}.")
                    AccountPasswordField(password, { password = it }, !busy, label = "New password")
                    Button(
                        enabled = password.isNotEmpty() && !busy && !offline,
                        onClick = { submit { account.auth.updatePassword(password) } }
                    ) { Text("Set password") }
                    TextButton(enabled = !busy, onClick = ::signOut) { Text("Cancel recovery") }
                }
                is AndroidAccountStatus.SignedIn -> {
                    Text(current.email.ifBlank { "Your Ondavi account" }, style = MaterialTheme.typography.titleLarge)
                    when {
                        profile == AccountProfile.Unavailable -> AccountProfileRetry(account::retryProfile)
                        (profile as? AccountProfile.Ready)?.id != current.userId ->
                            LinearProgressIndicator(Modifier.fillMaxWidth())
                        else -> {
                            AccountSyncDetails(
                                sync.takeIf { it.account == current.userId }, !busy && !offline, account::requestSync
                            ) { submit { account.clearConflicts() } }
                            TextButton(enabled = !busy, onClick = {
                                val active = account.readyProfile()?.takeIf { it.id == current.userId }
                                    ?: return@TextButton
                                exportingAccount = current.userId.toString()
                                exportingGeneration = active.generation
                                exportFile.launch("ondavi-library.json")
                            }) { Text("Export library") }
                            if (exported) Text("Library exported.")
                            TextButton(enabled = !busy && !offline, onClick = {
                                deleteProfile = account.readyProfile()?.takeIf { it.id == current.userId }
                            }) { Text("Delete account", color = MaterialTheme.colorScheme.error) }
                        }
                    }
                    TextButton(enabled = !busy, onClick = ::signOut) { Text("Sign out") }
                }
            }
            if (profile == AccountProfile.Unavailable && status == AndroidAccountStatus.SignedOut) {
                AccountProfileRetry(account::retryProfile)
            }
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (offline && status !is AndroidAccountStatus.SignedIn) Text("Connect to manage your account.")
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        }
    }
    deleteProfile?.takeIf { it == profile }?.let { expected ->
        AlertDialog(
            onDismissRequest = { deleteProfile = null },
            title = { Text("Delete account?") },
            text = { Text("This permanently deletes your Ondavi account and its synced library.") },
            confirmButton = {
                TextButton(
                    enabled = !busy && !offline,
                    onClick = {
                        deleteProfile = null
                        if (account.readyProfile() == expected) {
                            submit("Couldn’t complete account deletion. Try again.") {
                                withContext(NonCancellable) { account.deleteCurrentAccount() }
                            }
                        }
                    }
                ) { Text("Delete account", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { deleteProfile = null }) { Text("Cancel") } }
        )
    }
}

@Composable
private fun AccountProfileRetry(onRetry: () -> Unit) {
    Text("Couldn’t open your library.", color = MaterialTheme.colorScheme.error)
    TextButton(onClick = onRetry) { Text("Retry") }
}

@Composable
private fun AccountSyncDetails(
    sync: AccountSyncStatus?, enabled: Boolean, onSync: () -> Unit, onClear: () -> Unit
) {
    val context = LocalContext.current
    Text(when (sync?.phase) {
        AccountSyncPhase.Offline -> "Offline. Changes will sync when you reconnect."
        AccountSyncPhase.Syncing -> "Syncing library…"
        AccountSyncPhase.Failed -> "Couldn’t sync the library. Your changes are saved on this device."
        else -> "Library sync is ready."
    })
    sync?.lastSyncedAt?.let {
        val date = Date(it)
        val day = DateFormat.getMediumDateFormat(context).format(date)
        val time = DateFormat.getTimeFormat(context).format(date)
        Text("Last synced $day at $time")
    }
    if (sync != null && sync.pending > 0) Text("${count(sync.pending, "change")} waiting to sync")
    Button(enabled = enabled && sync?.phase != AccountSyncPhase.Syncing, onClick = onSync) { Text("Sync now") }
    if (sync != null && sync.conflicts.isNotEmpty()) {
        Text("Replaced changes", style = MaterialTheme.typography.titleMedium)
        sync.conflicts.take(10).forEach { conflict ->
            Text("${conflict.kind.wireName.replace('_', ' ')} · ${conflict.recordId}")
        }
        if (sync.conflicts.size > 10) Text("${sync.conflicts.size - 10} more")
        TextButton(onClick = onClear) { Text("Clear replaced changes") }
    }
}

@Composable
private fun AccountPasswordField(value: String, update: (String) -> Unit, enabled: Boolean, label: String = "Password") {
    OutlinedTextField(
        value, update, Modifier.fillMaxWidth(), enabled = enabled, label = { Text(label) },
        singleLine = true, visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password)
    )
}

private fun accountError(error: Exception): String {
    if (error is AuthRestException) return when (error.error) {
        "invalid_credentials" -> "Check your email and password."
        "otp_expired" -> "That code is invalid or expired. Request a new one."
        "over_email_send_rate_limit", "over_request_rate_limit" -> "Too many requests. Try again in a minute."
        "weak_password" -> "Choose a stronger password."
        "user_already_exists" -> "An account already uses that address."
        else -> "Couldn’t complete the account request. Try again."
    }
    return when (error.message) {
        "An account already uses that address. Sign in instead." -> "An account already uses that address. Sign in instead."
        "Enter the code from the email." -> "Enter the code from the email."
        else -> "Couldn’t complete the account request. Check your connection and try again."
    }
}
