package com.example.pockettrack.auth

import android.content.Context
import androidx.credentials.CredentialManager
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.NoCredentialException
import com.example.pockettrack.R
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.GoogleAuthProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.tasks.await

/**
 * Wraps Google Sign-In (via Credential Manager, the current recommended API — not the
 * deprecated GoogleSignInClient) and Firebase Auth. A real Google identity is required
 * (as opposed to anonymous auth) so cloud data survives an app uninstall/reinstall and
 * is reachable from a second device.
 */
class AuthRepository(private val context: Context) {
    private val auth = FirebaseAuth.getInstance()

    val currentUser: Flow<FirebaseUser?> = callbackFlow {
        val listener = FirebaseAuth.AuthStateListener { trySend(it.currentUser) }
        auth.addAuthStateListener(listener)
        awaitClose { auth.removeAuthStateListener(listener) }
    }

    fun currentUserOrNull(): FirebaseUser? = auth.currentUser

    /**
     * [activityContext] must be an Activity context — required by Credential Manager's UI.
     *
     * Uses GetGoogleIdOption (not GetSignInWithGoogleOption) — the latter routes through
     * Play Services' "assisted sign-in" reauth path, which fails with a raw "[16] Account
     * reauth failed" on some devices/Play Services versions with no real recovery. Tries
     * accounts already used with this app first (fast path), then falls back to the full
     * account chooser for a first-time sign-in.
     */
    suspend fun signInWithGoogle(activityContext: Context): Result<FirebaseUser> = try {
        val credentialManager = CredentialManager.create(activityContext)
        val webClientId = context.getString(R.string.default_web_client_id)

        val response = try {
            credentialManager.getCredential(activityContext, authorizedAccountsRequest(webClientId))
        } catch (e: NoCredentialException) {
            credentialManager.getCredential(activityContext, allAccountsRequest(webClientId))
        }

        val googleIdTokenCredential = GoogleIdTokenCredential.createFrom(response.credential.data)
        val firebaseCredential = GoogleAuthProvider.getCredential(googleIdTokenCredential.idToken, null)
        val authResult = auth.signInWithCredential(firebaseCredential).await()

        authResult.user?.let { Result.success(it) }
            ?: Result.failure(IllegalStateException("Sign-in returned no user"))
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Result.failure(e)
    }

    private fun authorizedAccountsRequest(webClientId: String) = GetCredentialRequest.Builder()
        .addCredentialOption(
            GetGoogleIdOption.Builder()
                .setServerClientId(webClientId)
                .setFilterByAuthorizedAccounts(true)
                .build()
        ).build()

    private fun allAccountsRequest(webClientId: String) = GetCredentialRequest.Builder()
        .addCredentialOption(
            GetGoogleIdOption.Builder()
                .setServerClientId(webClientId)
                .setFilterByAuthorizedAccounts(false)
                .build()
        ).build()

    fun signOut() {
        auth.signOut()
    }
}
