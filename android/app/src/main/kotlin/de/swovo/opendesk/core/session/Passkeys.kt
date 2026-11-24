package de.swovo.opendesk.core.session

import android.app.Activity
import androidx.credentials.CreatePublicKeyCredentialRequest
import androidx.credentials.CreatePublicKeyCredentialResponse
import androidx.credentials.CredentialManager
import androidx.credentials.GetCredentialRequest
import androidx.credentials.GetPublicKeyCredentialOption
import androidx.credentials.PublicKeyCredential
import androidx.credentials.exceptions.CreateCredentialCancellationException
import androidx.credentials.exceptions.CreateCredentialException
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
import androidx.credentials.exceptions.NoCredentialException
import de.swovo.opendesk.core.net.ApiJson
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** What a passkey ceremony came back with. */
sealed interface PasskeyResult {
    /** The `AuthenticationResponseJSON` or `RegistrationResponseJSON` the server expects, as the system produced it. */
    class Ok(val credential: JsonElement) : PasskeyResult

    /** The person closed the system sheet: nothing to say. */
    data object Cancelled : PasskeyResult

    data class Failed(val reason: Reason) : PasskeyResult

    enum class Reason(val message: String) {
        BadOptions("The server sent passkey options the app can't use."),
        NoPasskey("No passkey for this server is on this phone. Sign in another way, then add one."),
        Failed("That passkey didn't work. Try again or use another sign-in option."),
    }
}

/** The system's passkeys (Credential Manager), or a test's. */
interface Passkeys {
    suspend fun assert(options: JsonElement, fallbackRpId: String): PasskeyResult
    suspend fun register(options: JsonElement, fallbackRpId: String): PasskeyResult
}

/**
 * The WebAuthn JSON between the server and Credential Manager. The server's options go to the
 * system unchanged (unwrapped from `publicKey`, with the RP ID filled in when the server left it
 * out); the system's answer already is the JSON the server verifies, so nothing is rebuilt by hand.
 */
object PasskeyJson {
    private const val MAX_CHALLENGE = 1024

    private fun unwrap(options: JsonElement): JsonObject? = ((options as? JsonObject)?.get("publicKey") ?: options) as? JsonObject

    private fun hasChallenge(o: JsonObject) =
        (o["challenge"] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull?.let { it.isNotEmpty() && it.length <= MAX_CHALLENGE } == true

    /** `PublicKeyCredentialRequestOptionsJSON` for a sign-in; null when the options are unusable. */
    fun requestOptions(options: JsonElement, fallbackRpId: String): String? {
        val o = unwrap(options)?.takeIf(::hasChallenge) ?: return null
        val withRp = if (o["rpId"] == null) JsonObject(o + ("rpId" to JsonPrimitive(fallbackRpId))) else o
        return withRp.toString()
    }

    /** `PublicKeyCredentialCreationOptionsJSON` for adding a passkey; needs a challenge, `rp` and `user`. */
    fun creationOptions(options: JsonElement): String? {
        val o = unwrap(options)?.takeIf(::hasChallenge) ?: return null
        if (o["rp"] !is JsonObject || o["user"] !is JsonObject) return null
        return o.toString()
    }
}

class CredentialManagerPasskeys(private val activity: Activity) : Passkeys {
    private val manager = CredentialManager.create(activity)

    override suspend fun assert(options: JsonElement, fallbackRpId: String): PasskeyResult {
        val json = PasskeyJson.requestOptions(options, fallbackRpId) ?: return PasskeyResult.Failed(PasskeyResult.Reason.BadOptions)
        return try {
            val response = manager.getCredential(activity, GetCredentialRequest(listOf(GetPublicKeyCredentialOption(json))))
            val credential = response.credential as? PublicKeyCredential ?: return PasskeyResult.Failed(PasskeyResult.Reason.Failed)
            PasskeyResult.Ok(ApiJson.parseToJsonElement(credential.authenticationResponseJson))
        } catch (_: GetCredentialCancellationException) {
            PasskeyResult.Cancelled
        } catch (_: NoCredentialException) {
            PasskeyResult.Failed(PasskeyResult.Reason.NoPasskey)
        } catch (error: CancellationException) {
            throw error
        } catch (_: GetCredentialException) {
            PasskeyResult.Failed(PasskeyResult.Reason.Failed)
        } catch (_: Exception) {
            PasskeyResult.Failed(PasskeyResult.Reason.Failed)
        }
    }

    override suspend fun register(options: JsonElement, fallbackRpId: String): PasskeyResult {
        val json = PasskeyJson.creationOptions(options) ?: return PasskeyResult.Failed(PasskeyResult.Reason.BadOptions)
        return try {
            val response = manager.createCredential(activity, CreatePublicKeyCredentialRequest(json)) as? CreatePublicKeyCredentialResponse
                ?: return PasskeyResult.Failed(PasskeyResult.Reason.Failed)
            PasskeyResult.Ok(ApiJson.parseToJsonElement(response.registrationResponseJson))
        } catch (_: CreateCredentialCancellationException) {
            PasskeyResult.Cancelled
        } catch (error: CancellationException) {
            throw error
        } catch (_: CreateCredentialException) {
            PasskeyResult.Failed(PasskeyResult.Reason.Failed)
        } catch (_: Exception) {
            PasskeyResult.Failed(PasskeyResult.Reason.Failed)
        }
    }
}

