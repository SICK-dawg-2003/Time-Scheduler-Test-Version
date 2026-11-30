package com.example.time_scheduler.ui.navigation

import android.accounts.AccountManager
import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.util.Log
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.ManageAccounts
import androidx.compose.material.icons.filled.PersonAddAlt1
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.edit
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.GoogleAuthProvider
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import java.time.LocalTime
import java.time.format.DateTimeFormatter

private const val TAG = "UniSyncGoogleAuth"

data class SyncAccount(
    val name: String,
    val email: String,
    val provider: String = "Google",
    val badgeColorHex: Long = 0xFF1A73E8,
    val isFirebaseAuthenticated: Boolean = false
)

/**
 * Unwraps any Jetpack Compose ContextWrapper to locate the host Activity required by CredentialManager.
 */
tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

/**
 * Handles Google Play Services Credential Manager Sign-In and Firebase Authentication exchange.
 */
object GooglePlayAuthHelper {

    @SuppressLint("DiscouragedApi")
    private fun resolveWebClientId(context: Context): String? {
        val resId = context.resources.getIdentifier(
            "default_web_client_id",
            "string",
            context.packageName
        )
        return if (resId != 0) context.getString(resId) else null
    }

    suspend fun signInWithGooglePlay(
        context: Context,
        filterByAuthorizedAccounts: Boolean = false
    ): Result<SyncAccount> {
        val webClientId = resolveWebClientId(context)
            ?: return Result.failure(
                IllegalStateException("Missing default_web_client_id in google-services.json. Add your SHA-1 in Firebase Console and re-download google-services.json.")
            )

        // CredentialManager requires an Activity context on many OEM ROMs to return the token reliably
        val hostContext: Context = context.findActivity() ?: context
        val credentialManager = CredentialManager.create(hostContext)

        // Attempt 1: Explicit "Sign in with Google" dialog (shows all device Google accounts reliably)
        val primaryResult = runCatching {
            val signInWithGoogleOption = GetSignInWithGoogleOption.Builder(webClientId)
                .build()

            val request = GetCredentialRequest.Builder()
                .addCredentialOption(signInWithGoogleOption)
                .build()

            credentialManager.getCredential(request = request, context = hostContext)
        }

        // Attempt 2: Fallback to Credential Manager bottom sheet
        val credentialResponse = primaryResult.getOrElse { primaryError ->
            Log.w(TAG, "Primary GetSignInWithGoogleOption failed: ${primaryError.message}", primaryError)
            if (primaryError is GetCredentialCancellationException) {
                return Result.failure(primaryError)
            }
            try {
                val googleIdOption = GetGoogleIdOption.Builder()
                    .setFilterByAuthorizedAccounts(filterByAuthorizedAccounts)
                    .setServerClientId(webClientId)
                    .setAutoSelectEnabled(false)
                    .build()

                val fallbackRequest = GetCredentialRequest.Builder()
                    .addCredentialOption(googleIdOption)
                    .build()

                credentialManager.getCredential(request = fallbackRequest, context = hostContext)
            } catch (fallbackError: Exception) {
                Log.e(TAG, "Fallback GetGoogleIdOption failed: ${fallbackError.message}", fallbackError)
                return Result.failure(fallbackError)
            }
        }

        return try {
            val credential = credentialResponse.credential
            if (credential is CustomCredential &&
                credential.type == GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
            ) {
                val googleIdTokenCredential = GoogleIdTokenCredential.createFrom(credential.data)
                val idToken = googleIdTokenCredential.idToken
                if (idToken.isBlank()) {
                    return Result.failure(IllegalStateException("Google returned an empty ID token."))
                }

                val firebaseCredential = GoogleAuthProvider.getCredential(idToken, null)
                val authResult = FirebaseAuth.getInstance()
                    .signInWithCredential(firebaseCredential)
                    .await()

                val firebaseUser = authResult.user
                    ?: return Result.failure(IllegalStateException("FirebaseAuth returned null user after signInWithCredential."))

                val resolvedEmail = firebaseUser.email ?: googleIdTokenCredential.id
                val resolvedName = firebaseUser.displayName?.takeIf { it.isNotBlank() }
                    ?: googleIdTokenCredential.displayName?.takeIf { it.isNotBlank() }
                    ?: resolvedEmail.substringBefore("@").replace('.', ' ')
                        .replaceFirstChar { it.uppercase() }

                val account = SyncAccount(
                    name = resolvedName,
                    email = resolvedEmail,
                    provider = "Google",
                    badgeColorHex = AccountPrefsManager.pickColorForEmail(resolvedEmail),
                    isFirebaseAuthenticated = true
                )
                AccountPrefsManager.upsertAndActivateAccount(context, account)
                Log.d(TAG, "Successfully signed into Firebase as $resolvedEmail (uid=${firebaseUser.uid})")
                Result.success(account)
            } else {
                Result.failure(
                    IllegalStateException("Unexpected credential type: ${credential.type}")
                )
            }
        } catch (e: Exception) {
            Log.e(TAG, "Firebase signInWithCredential exchange failed: ${e.message}", e)
            Result.failure(e)
        }
    }

    suspend fun signOut(context: Context) {
        runCatching {
            FirebaseAuth.getInstance().signOut()
            CredentialManager.create(context).clearCredentialState(ClearCredentialStateRequest())
        }
        AccountPrefsManager.markSignedOut(context)
    }
}

object AccountPrefsManager {
    private const val PREFS_NAME = "unisync_account_prefs"
    private const val KEY_ACTIVE_EMAIL = "active_email"
    private const val KEY_SAVED_ACCOUNTS = "saved_accounts"
    private const val KEY_LAST_SYNC = "last_sync_time"
    private const val KEY_CONSENT_ACCEPTED = "google_sync_consent_accepted"
    private const val LEGACY_SAMPLE_EMAIL = "student.sync@gmail.com"

    private val googleAvatarPalette = listOf(
        0xFF1A73E8, // Google Blue
        0xFF1E8E3E, // Google Green
        0xFF9334E6, // Google Purple
        0xFFD93025, // Google Red
        0xFFE37400  // Google Amber
    )

    fun pickColorForEmail(email: String): Long {
        val index = (email.hashCode() and 0x7FFFFFFF) % googleAvatarPalette.size
        return googleAvatarPalette[index]
    }

    fun hasAcceptedSignInAgreement(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getBoolean(KEY_CONSENT_ACCEPTED, false)
    }

    fun setSignInAgreementAccepted(context: Context, accepted: Boolean) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit { putBoolean(KEY_CONSENT_ACCEPTED, accepted) }
    }

    fun loadAccounts(context: Context): List<SyncAccount> {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val currentFirebaseUser = runCatching { FirebaseAuth.getInstance().currentUser }.getOrNull()
        val merged = linkedMapOf<String, SyncAccount>()
        var hadLegacySample = false

        currentFirebaseUser?.email?.let { fbEmail ->
            if (!fbEmail.equals(LEGACY_SAMPLE_EMAIL, ignoreCase = true)) {
                val fbName = currentFirebaseUser.displayName?.takeIf { it.isNotBlank() }
                    ?: fbEmail.substringBefore("@").replace('.', ' ').replaceFirstChar { it.uppercase() }
                merged[fbEmail] = SyncAccount(
                    name = fbName,
                    email = fbEmail,
                    provider = "Google",
                    badgeColorHex = pickColorForEmail(fbEmail),
                    isFirebaseAuthenticated = true
                )
            }
        }

        val rawSet = prefs.getStringSet(KEY_SAVED_ACCOUNTS, emptySet()) ?: emptySet()
        rawSet.forEach { entry ->
            val parts = entry.split("|")
            if (parts.size >= 2) {
                val name = parts[0]
                val email = parts[1]
                if (email.equals(LEGACY_SAMPLE_EMAIL, ignoreCase = true)) {
                    hadLegacySample = true
                    return@forEach
                }
                val colorHex = parts.getOrNull(2)?.toLongOrNull() ?: pickColorForEmail(email)
                if (!merged.containsKey(email)) {
                    merged[email] = SyncAccount(
                        name = name,
                        email = email,
                        provider = "Google",
                        badgeColorHex = colorHex,
                        isFirebaseAuthenticated = currentFirebaseUser?.email.equals(email, ignoreCase = true)
                    )
                }
            }
        }

        if (hadLegacySample) {
            saveAccounts(context, merged.values.toList())
            if (prefs.getString(KEY_ACTIVE_EMAIL, null).equals(LEGACY_SAMPLE_EMAIL, ignoreCase = true)) {
                prefs.edit { remove(KEY_ACTIVE_EMAIL) }
            }
        }

        try {
            val deviceGoogleAccounts = AccountManager.get(context).getAccountsByType("com.google")
            deviceGoogleAccounts.forEach { acct ->
                if (!acct.name.equals(LEGACY_SAMPLE_EMAIL, ignoreCase = true) && !merged.containsKey(acct.name)) {
                    val displayName = acct.name.substringBefore("@")
                        .replace('.', ' ')
                        .replaceFirstChar { it.uppercase() }
                    merged[acct.name] = SyncAccount(
                        name = displayName,
                        email = acct.name,
                        provider = "Google",
                        badgeColorHex = pickColorForEmail(acct.name),
                        isFirebaseAuthenticated = false
                    )
                }
            }
        } catch (_: SecurityException) {
            // Ignored when OEM restricts AccountManager
        }

        return merged.values.toList()
    }

    fun saveAccounts(context: Context, accounts: List<SyncAccount>) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val serialized = accounts
            .filterNot { it.email.equals(LEGACY_SAMPLE_EMAIL, ignoreCase = true) }
            .map { "${it.name}|${it.email}|${it.badgeColorHex}" }
            .toSet()
        prefs.edit { putStringSet(KEY_SAVED_ACCOUNTS, serialized) }
    }

    fun getActiveAccount(context: Context, accounts: List<SyncAccount>): SyncAccount? {
        val currentFirebaseUser = runCatching { FirebaseAuth.getInstance().currentUser }.getOrNull()
        if (currentFirebaseUser?.email != null &&
            !currentFirebaseUser.email.equals(LEGACY_SAMPLE_EMAIL, ignoreCase = true)
        ) {
            val email = currentFirebaseUser.email!!
            return accounts.find { it.email.equals(email, ignoreCase = true) }?.copy(isFirebaseAuthenticated = true)
                ?: SyncAccount(
                    name = currentFirebaseUser.displayName?.takeIf { it.isNotBlank() }
                        ?: email.substringBefore("@").replace('.', ' ').replaceFirstChar { it.uppercase() },
                    email = email,
                    provider = "Google",
                    badgeColorHex = pickColorForEmail(email),
                    isFirebaseAuthenticated = true
                )
        }
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val activeEmail = prefs.getString(KEY_ACTIVE_EMAIL, null) ?: return null
        if (activeEmail.equals(LEGACY_SAMPLE_EMAIL, ignoreCase = true)) {
            prefs.edit { remove(KEY_ACTIVE_EMAIL) }
            return null
        }
        return accounts.find { it.email.equals(activeEmail, ignoreCase = true) }
    }

    fun upsertAndActivateAccount(context: Context, account: SyncAccount) {
        if (account.email.equals(LEGACY_SAMPLE_EMAIL, ignoreCase = true)) return
        val current = loadAccounts(context).toMutableList()
        current.removeAll { it.email.equals(account.email, ignoreCase = true) }
        current.add(0, account.copy(isFirebaseAuthenticated = true))
        saveAccounts(context, current)

        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit {
            putString(KEY_ACTIVE_EMAIL, account.email)
            putString(KEY_LAST_SYNC, LocalTime.now().format(DateTimeFormatter.ofPattern("h:mm a")))
        }
    }

    fun markSignedOut(context: Context) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit {
            remove(KEY_ACTIVE_EMAIL)
            putString(KEY_LAST_SYNC, "Local only")
        }
    }

    fun recordSyncTimestamp(context: Context) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit {
            putString(KEY_LAST_SYNC, LocalTime.now().format(DateTimeFormatter.ofPattern("h:mm a")))
        }
    }
}

@Composable
fun GoogleRingAvatar(
    name: String,
    badgeColor: Color,
    size: Dp = 42.dp,
    fontSizeSp: Float = 16f
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier.size(size)
    ) {
        Canvas(modifier = Modifier.size(size)) {
            val strokeWidth = 2.4.dp.toPx()
            val ringColors = listOf(
                Color(0xFFEA4335) to 90f,
                Color(0xFF4285F4) to 110f,
                Color(0xFF34A853) to 95f,
                Color(0xFFFBBC05) to 65f
            )
            var startAngle = -135f
            ringColors.forEach { (color, sweep) ->
                drawArc(
                    color = color,
                    startAngle = startAngle,
                    sweepAngle = sweep,
                    useCenter = false,
                    style = Stroke(width = strokeWidth, cap = StrokeCap.Butt)
                )
                startAngle += sweep
            }
        }

        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(size - 8.dp)
                .clip(CircleShape)
                .background(badgeColor)
        ) {
            Text(
                text = name.firstOrNull()?.uppercase() ?: "G",
                color = Color.White,
                fontWeight = FontWeight.Bold,
                fontSize = fontSizeSp.sp
            )
        }
    }
}

@Composable
fun GoogleWordmarkText(fontSizeSp: Float = 20f) {
    val wordmark = buildAnnotatedString {
        withStyle(SpanStyle(color = Color(0xFF4285F4), fontWeight = FontWeight.Bold)) { append("G") }
        withStyle(SpanStyle(color = Color(0xFFEA4335), fontWeight = FontWeight.Bold)) { append("o") }
        withStyle(SpanStyle(color = Color(0xFFFBBC05), fontWeight = FontWeight.Bold)) { append("o") }
        withStyle(SpanStyle(color = Color(0xFF4285F4), fontWeight = FontWeight.Bold)) { append("g") }
        withStyle(SpanStyle(color = Color(0xFF34A853), fontWeight = FontWeight.Bold)) { append("l") }
        withStyle(SpanStyle(color = Color(0xFFEA4335), fontWeight = FontWeight.Bold)) { append("e") }
    }
    Text(text = wordmark, fontSize = fontSizeSp.sp)
}

@Composable
fun DrawerProfileFooter(
    activeAccount: SyncAccount?,
    syncStatusLabel: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var liveAccount by remember(activeAccount) { mutableStateOf(activeAccount) }

    // Keep footer synchronized directly with FirebaseAuth state changes
    DisposableEffect(Unit) {
        val auth = FirebaseAuth.getInstance()
        val listener = FirebaseAuth.AuthStateListener { firebaseAuth ->
            val user = firebaseAuth.currentUser
            if (user?.email != null) {
                val updatedList = AccountPrefsManager.loadAccounts(context)
                liveAccount = AccountPrefsManager.getActiveAccount(context, updatedList)
            } else {
                liveAccount = activeAccount
            }
        }
        auth.addAuthStateListener(listener)
        onDispose { auth.removeAuthStateListener(listener) }
    }

    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.8f),
        shape = RoundedCornerShape(16.dp),
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp)
        ) {
            val account = liveAccount
            if (account != null) {
                GoogleRingAvatar(
                    name = account.name,
                    badgeColor = Color(account.badgeColorHex),
                    size = 40.dp,
                    fontSizeSp = 15f
                )

                Spacer(modifier = Modifier.width(12.dp))

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = account.email,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = if (account.isFirebaseAuthenticated) {
                                Icons.Default.CloudDone
                            } else {
                                Icons.Default.CloudOff
                            },
                            contentDescription = null,
                            tint = if (account.isFirebaseAuthenticated) {
                                Color(0xFF34A853)
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            modifier = Modifier.size(13.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = syncStatusLabel,
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            } else {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primaryContainer)
                ) {
                    Icon(
                        imageVector = Icons.Default.PersonAddAlt1,
                        contentDescription = "Sign in with Google",
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp)
                    )
                }

                Spacer(modifier = Modifier.width(12.dp))

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Sign in with Google",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "Sync schedule across devices",
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Icon(
                imageVector = Icons.Default.KeyboardArrowUp,
                contentDescription = "Open Google Account Switcher",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

@Composable
fun GoogleSignInAgreementDialog(
    onDismiss: () -> Unit,
    onAgreeAndContinue: (rememberChoice: Boolean) -> Unit
) {
    var rememberAgreement by remember { mutableStateOf(true) }

    AlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Icon(
                imageVector = Icons.Default.Security,
                contentDescription = "Google Sign-In Permission",
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(28.dp)
            )
        },
        title = {
            Text(
                text = "Connect Your Google Account",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "By continuing, you allow UniSync Schedule to sign in using your device's Google Account via Google Play Services.",
                    fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.onSurface
                )

                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = "• Account Profile: Reads your name and email address to identify your schedule profile.",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = "• Cloud Backup: Syncs your tasks and class reminders securely to your private Firebase Cloud Firestore storage.",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = "• Full Control: You can switch accounts or sign out of Google sync at any time.",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { rememberAgreement = !rememberAgreement }
                ) {
                    Checkbox(
                        checked = rememberAgreement,
                        onCheckedChange = { rememberAgreement = it }
                    )
                    Text(
                        text = "I agree and don't show this notice again",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onAgreeAndContinue(rememberAgreement) }
            ) {
                Text("Agree & Continue", fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}

@Composable
fun AccountSwitcherDialog(
    accounts: List<SyncAccount>,
    activeAccount: SyncAccount?,
    syncStatusLabel: String,
    onDismiss: () -> Unit,
    onAccountAuthenticated: (SyncAccount) -> Unit,
    onSignedOut: () -> Unit,
    onSyncNow: () -> Unit
) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    var isMoreAccountsExpanded by remember { mutableStateOf(true) }
    var isAuthenticating by remember { mutableStateOf(false) }
    var isAgreementDialogOpen by remember { mutableStateOf(false) }
    var lastErrorMessage by remember { mutableStateOf<String?>(null) }
    val scrollState = rememberScrollState()

    // Live state inside the dialog so selecting an account immediately updates the header card
    var currentActiveAccount by remember(activeAccount) { mutableStateOf(activeAccount) }
    var currentAccountsList by remember(accounts) { mutableStateOf(accounts) }

    val otherAccounts = remember(currentAccountsList, currentActiveAccount) {
        val active = currentActiveAccount
        if (active == null) currentAccountsList
        else currentAccountsList.filter { !it.email.equals(active.email, ignoreCase = true) }
    }

    fun launchGoogleCredentialPicker() {
        if (isAuthenticating) return
        lastErrorMessage = null
        coroutineScope.launch {
            isAuthenticating = true
            val result = GooglePlayAuthHelper.signInWithGooglePlay(
                context = context,
                filterByAuthorizedAccounts = false
            )
            isAuthenticating = false
            result.onSuccess { signedInAccount ->
                currentActiveAccount = signedInAccount
                currentAccountsList = AccountPrefsManager.loadAccounts(context)
                onAccountAuthenticated(signedInAccount)
                Toast.makeText(
                    context,
                    "Signed in & synced as ${signedInAccount.email}",
                    Toast.LENGTH_SHORT
                ).show()
            }.onFailure { err ->
                if (err !is GetCredentialCancellationException) {
                    val msg = err.message ?: "Google Sign-In failed"
                    lastErrorMessage = msg
                    Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    fun requestGoogleAccountSelection() {
        if (AccountPrefsManager.hasAcceptedSignInAgreement(context)) {
            launchGoogleCredentialPicker()
        } else {
            isAgreementDialogOpen = true
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            shape = RoundedCornerShape(28.dp),
            tonalElevation = 6.dp,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 24.dp)
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(scrollState)
                    .padding(16.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.size(36.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Close Account Switcher",
                            tint = MaterialTheme.colorScheme.onSurface
                        )
                    }
                    Spacer(modifier = Modifier.weight(1f))
                    GoogleWordmarkText(fontSizeSp = 21f)
                    Spacer(modifier = Modifier.weight(1f))
                    Spacer(modifier = Modifier.width(36.dp))
                }

                Spacer(modifier = Modifier.height(8.dp))

                if (isAuthenticating) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 12.dp)
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            strokeWidth = 2.dp
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(
                            text = "Connecting Google Account to UniSync...",
                            fontSize = 13.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                // Displays the exact reason if Google Sign-In or Firebase Auth rejected the token
                lastErrorMessage?.let { errorText ->
                    Surface(
                        color = MaterialTheme.colorScheme.errorContainer,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 12.dp)
                    ) {
                        Text(
                            text = errorText,
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.padding(12.dp)
                        )
                    }
                }

                val active = currentActiveAccount
                if (active != null) {
                    GoogleRingAvatar(
                        name = active.name,
                        badgeColor = Color(active.badgeColorHex),
                        size = 76.dp,
                        fontSizeSp = 28f
                    )

                    Spacer(modifier = Modifier.height(10.dp))

                    val firstName = active.name.substringBefore(" ")
                    Text(
                        text = "Hi, $firstName!",
                        fontSize = 20.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )

                    Text(
                        text = active.email,
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )

                    Spacer(modifier = Modifier.height(14.dp))

                    OutlinedButton(
                        onClick = {
                            try {
                                val intent = Intent(
                                    Intent.ACTION_VIEW,
                                    Uri.parse("https://myaccount.google.com/")
                                )
                                context.startActivity(intent)
                            } catch (_: Exception) {
                                Toast.makeText(
                                    context,
                                    "Unable to open Google Account settings",
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                        },
                        shape = CircleShape,
                        modifier = Modifier.padding(horizontal = 12.dp)
                    ) {
                        Text(
                            text = "Manage your Google Account",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }

                    Spacer(modifier = Modifier.height(16.dp))
                } else {
                    Text(
                        text = "Back up & sync your UniSync schedule",
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "Choose a Google Account on your phone to sync classes and reminders across devices.",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 12.dp)
                    )
                    Spacer(modifier = Modifier.height(14.dp))
                }

                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    shape = RoundedCornerShape(22.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(enabled = active != null) {
                                    onSyncNow()
                                    Toast.makeText(
                                        context,
                                        "Syncing schedule with Cloud Firestore...",
                                        Toast.LENGTH_SHORT
                                    ).show()
                                }
                                .padding(horizontal = 18.dp, vertical = 14.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Sync,
                                contentDescription = "Sync Schedule",
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(modifier = Modifier.width(14.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "UniSync Cloud Backup",
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = syncStatusLabel,
                                    fontSize = 12.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            if (active != null) {
                                Surface(
                                    color = MaterialTheme.colorScheme.primaryContainer,
                                    shape = CircleShape
                                ) {
                                    Text(
                                        text = "Sync now",
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                                    )
                                }
                            }
                        }

                        HorizontalDivider(
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
                        )

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { isMoreAccountsExpanded = !isMoreAccountsExpanded }
                                .padding(horizontal = 18.dp, vertical = 14.dp)
                        ) {
                            Text(
                                text = if (isMoreAccountsExpanded) "Hide more accounts" else "Show more accounts",
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.weight(1f)
                            )

                            Surface(
                                color = MaterialTheme.colorScheme.surfaceContainerLow,
                                shape = CircleShape,
                                modifier = Modifier.size(28.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = if (isMoreAccountsExpanded) {
                                            Icons.Default.KeyboardArrowUp
                                        } else {
                                            Icons.Default.KeyboardArrowDown
                                        },
                                        contentDescription = "Toggle Accounts",
                                        tint = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        }

                        AnimatedVisibility(visible = isMoreAccountsExpanded) {
                            Column(modifier = Modifier.fillMaxWidth()) {
                                HorizontalDivider(
                                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
                                )

                                otherAccounts.forEach { account ->
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable { requestGoogleAccountSelection() }
                                            .padding(horizontal = 18.dp, vertical = 12.dp)
                                    ) {
                                        Box(
                                            contentAlignment = Alignment.Center,
                                            modifier = Modifier
                                                .size(36.dp)
                                                .clip(CircleShape)
                                                .background(Color(account.badgeColorHex))
                                        ) {
                                            Text(
                                                text = account.name.firstOrNull()?.uppercase() ?: "G",
                                                color = Color.White,
                                                fontWeight = FontWeight.Bold,
                                                fontSize = 14.sp
                                            )
                                        }

                                        Spacer(modifier = Modifier.width(14.dp))

                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = account.name,
                                                fontSize = 14.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                color = MaterialTheme.colorScheme.onSurface,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Text(
                                                text = account.email,
                                                fontSize = 12.sp,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                }

                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { requestGoogleAccountSelection() }
                                        .padding(horizontal = 20.dp, vertical = 14.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.PersonAddAlt1,
                                        contentDescription = "Choose Google Account",
                                        tint = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.size(20.dp)
                                    )
                                    Spacer(modifier = Modifier.width(16.dp))
                                    Text(
                                        text = if (active == null) {
                                            "Sign in with a Google Account"
                                        } else {
                                            "Switch or add another account"
                                        },
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                }

                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            try {
                                                context.startActivity(Intent(Settings.ACTION_SYNC_SETTINGS))
                                            } catch (_: Exception) {
                                                Toast.makeText(
                                                    context,
                                                    "Unable to open device account settings",
                                                    Toast.LENGTH_SHORT
                                                ).show()
                                            }
                                        }
                                        .padding(horizontal = 20.dp, vertical = 14.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.ManageAccounts,
                                        contentDescription = "Manage accounts on this device",
                                        tint = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.size(20.dp)
                                    )
                                    Spacer(modifier = Modifier.width(16.dp))
                                    Text(
                                        text = "Manage accounts on this device",
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                }

                                if (active != null) {
                                    HorizontalDivider(
                                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
                                    )
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable {
                                                coroutineScope.launch {
                                                    GooglePlayAuthHelper.signOut(context)
                                                    currentActiveAccount = null
                                                    currentAccountsList = AccountPrefsManager.loadAccounts(context)
                                                    onSignedOut()
                                                    Toast.makeText(
                                                        context,
                                                        "Signed out of Google sync",
                                                        Toast.LENGTH_SHORT
                                                    ).show()
                                                }
                                            }
                                            .padding(horizontal = 20.dp, vertical = 14.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.AutoMirrored.Filled.Logout,
                                            contentDescription = "Sign out",
                                            tint = MaterialTheme.colorScheme.error,
                                            modifier = Modifier.size(20.dp)
                                        )
                                        Spacer(modifier = Modifier.width(16.dp))
                                        Text(
                                            text = "Sign out of Google sync",
                                            fontSize = 14.sp,
                                            fontWeight = FontWeight.Medium,
                                            color = MaterialTheme.colorScheme.error
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))

                Row(
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "Privacy Policy",
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.clickable {
                            runCatching {
                                context.startActivity(
                                    Intent(Intent.ACTION_VIEW, Uri.parse("https://policies.google.com/privacy"))
                                )
                            }
                        }
                    )
                    Text(
                        text = "  •  ",
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = "Terms of Service",
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.clickable {
                            runCatching {
                                context.startActivity(
                                    Intent(Intent.ACTION_VIEW, Uri.parse("https://policies.google.com/terms"))
                                )
                            }
                        }
                    )
                }
            }
        }
    }

    if (isAgreementDialogOpen) {
        GoogleSignInAgreementDialog(
            onDismiss = { isAgreementDialogOpen = false },
            onAgreeAndContinue = { rememberChoice ->
                if (rememberChoice) {
                    AccountPrefsManager.setSignInAgreementAccepted(context, true)
                }
                isAgreementDialogOpen = false
                launchGoogleCredentialPicker()
            }
        )
    }
}