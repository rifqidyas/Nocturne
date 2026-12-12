package dev.spooteer.data.account

import android.content.Context
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
import androidx.credentials.exceptions.NoCredentialException
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import dev.spooteer.i18n.tr

/**
 * Phone: Google's own account sheet (Credential Manager) gives a Google ID token, which
 * NocturneAccount exchanges for a Nocturne session. Windows has its own GoogleSignIn.kt.
 */
object GoogleSignIn {
    val available: Boolean get() = FirebaseKeys.googleWebClientId.isNotBlank()

    /** The Google ID token, or null if you closed the sheet. [context] must be an Activity. */
    suspend fun idToken(context: Context): String? {
        val option = GetSignInWithGoogleOption.Builder(FirebaseKeys.googleWebClientId).build()
        val request = GetCredentialRequest.Builder().addCredentialOption(option).build()
        val result = try {
            CredentialManager.create(context).getCredential(context, request)
        } catch (e: GetCredentialCancellationException) {
            return null
        } catch (e: NoCredentialException) {
            throw AccountException(tr("Tidak ada akun Google di HP ini", "No Google account on this phone"))
        } catch (e: GetCredentialException) {
            throw AccountException(tr("Login Google gagal: ${e.message ?: e.type}", "Google sign-in failed: ${e.message ?: e.type}"))
        }
        val cred = result.credential
        if (cred is CustomCredential && cred.type == GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
            return GoogleIdTokenCredential.createFrom(cred.data).idToken
        }
        throw AccountException(tr("Login Google gagal", "Google sign-in failed"))
    }
}
