package de.swovo.opendesk.ui.auth

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import kotlinx.serialization.json.JsonElement
import de.swovo.opendesk.core.instance.Instance
import de.swovo.opendesk.core.instance.InstanceException
import de.swovo.opendesk.core.instance.InstanceUrlError
import de.swovo.opendesk.core.model.AuthConfig
import de.swovo.opendesk.core.net.ApiError
import de.swovo.opendesk.core.session.AuthActions
import de.swovo.opendesk.core.session.AuthFlowState
import de.swovo.opendesk.core.session.SignInOutcome
import de.swovo.opendesk.core.support.Secret
import de.swovo.opendesk.ui.theme.OpendeskTheme
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

class FakeActions(config: AuthConfig? = AuthConfig(signupEnabled = true)) : AuthActions {
    override val state = MutableStateFlow(AuthFlowState(Instance.CLOUD, config))
    val calls = mutableListOf<String>()
    var outcome: SignInOutcome = SignInOutcome.SignedIn()
    var failure: Exception? = null
    var serverFailure: Exception? = null

    override suspend fun loadAuthConfig() { calls += "loadAuthConfig" }
    override suspend fun chooseServer(raw: String) { calls += "server:$raw"; serverFailure?.let { throw it } }
    override suspend fun signIn(email: String, password: String, humanToken: String?): SignInOutcome { calls += "signIn:$email:$humanToken"; failure?.let { throw it }; return outcome }
    override suspend fun verifyMfa(token: Secret, code: String) { calls += "mfa:${token.reveal()}:$code"; failure?.let { throw it } }
    override suspend fun register(name: String, email: String, password: String, humanToken: String?): SignInOutcome { calls += "register:$name:$email:$humanToken"; failure?.let { throw it }; return outcome }
    override suspend fun forgotPassword(email: String, humanToken: String?) { calls += "forgot:$email:$humanToken"; failure?.let { throw it } }
    val results = kotlinx.coroutines.flow.MutableSharedFlow<de.swovo.opendesk.core.session.OAuthOutcome>(extraBufferCapacity = 4)
    override val oauthResults: kotlinx.coroutines.flow.SharedFlow<de.swovo.opendesk.core.session.OAuthOutcome> = results
    override fun oauthStartUrl(provider: String): String { calls += "oauthStart:$provider"; return "https://api.example/v1/auth/oauth/$provider/start" }
    override suspend fun exchangeOAuth(code: Secret, verifier: Secret): SignInOutcome { calls += "exchange:${code.reveal()}:${verifier.reveal()}"; failure?.let { throw it }; return outcome }
    var passkeyBegins = 0
    override suspend fun beginPasskey(): de.swovo.opendesk.core.model.PasskeyBegin { passkeyBegins++; calls += "passkeyBegin"; return de.swovo.opendesk.core.model.PasskeyBegin(kotlinx.serialization.json.JsonObject(emptyMap()), Secret("pk-token")) }
    override suspend fun finishPasskey(token: Secret, credential: JsonElement): SignInOutcome { calls += "passkeyFinish:${token.reveal()}"; failure?.let { throw it }; return outcome }
    override suspend fun linkAccount(token: Secret, password: String): SignInOutcome { calls += "link:${token.reveal()}"; failure?.let { throw it }; return outcome }
}

/** A stand-in for the Turnstile widget: one button that completes the check. */
val FakeCheck: HumanCheck = { _, _, onToken, onError ->
    Column {
        Button(onClick = { onToken("tok") }, modifier = androidx.compose.ui.Modifier.testTag("pass-check")) { Text("pass-check") }
        Button(onClick = onError, modifier = androidx.compose.ui.Modifier.testTag("fail-check")) { Text("fail-check") }
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w400dp-h1000dp-xhdpi")
class AuthScreenTest {
    @get:Rule val rule = createComposeRule()

    private fun show(actions: AuthActions, adding: Boolean = false, onClose: (() -> Unit)? = null, onSignedIn: () -> Unit = {}) {
        rule.setContent { OpendeskTheme { AuthHost(actions, FakeCheck, adding, onClose, onSignedIn) } }
    }

    private fun type(tag: String, text: String) = rule.onNodeWithTag(tag).performTextInput(text)
    private fun click(tag: String) { rule.onNodeWithTag(tag).performClick(); rule.waitForIdle() }

    @Test fun fieldsDeclareInputTypesAndAutofillHints() {
        for (kind in FieldKind.entries) assertEquals("$kind", kind in setOf(FieldKind.RecoveryCode, FieldKind.Address, FieldKind.Number, FieldKind.Decimal), contentTypeFor(kind) == null)
        assertEquals(KeyboardType.Email, keyboardTypeFor(FieldKind.Email))
        assertEquals(KeyboardType.Password, keyboardTypeFor(FieldKind.Password))
        assertEquals(KeyboardType.Password, keyboardTypeFor(FieldKind.NewPassword))
        assertEquals(KeyboardType.NumberPassword, keyboardTypeFor(FieldKind.OneTimeCode))
        assertEquals(KeyboardType.Uri, keyboardTypeFor(FieldKind.Address))
        assertEquals("a number box has a number keyboard, never a spinner", KeyboardType.Number, keyboardTypeFor(FieldKind.Number))
        assertEquals(KeyboardType.Decimal, keyboardTypeFor(FieldKind.Decimal))
        assertTrue(isSecret(FieldKind.Password) && isSecret(FieldKind.NewPassword) && isSecret(FieldKind.RecoveryCode))
        assertTrue(!isSecret(FieldKind.Email))
        show(FakeActions())
        rule.onNodeWithTag("email").assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.ContentType))
        rule.onNodeWithTag("password").assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.ContentType))
        rule.onNodeWithTag("password").assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Password))
        rule.onNodeWithTag("password").assert(SemanticsMatcher.expectValue(SemanticsProperties.ImeAction, ImeAction.Go))
    }

    @Test fun theEyeShowsThePasswordAndHidesItAgain() {
        show(FakeActions())
        rule.onNodeWithTag("password-reveal").assert(SemanticsMatcher.expectValue(SemanticsProperties.ContentDescription, listOf("Show password")))
        click("password-reveal")
        rule.onNodeWithTag("password-reveal").assert(SemanticsMatcher.expectValue(SemanticsProperties.ContentDescription, listOf("Hide password")))
        click("password-reveal")
        rule.onNodeWithTag("password-reveal").assert(SemanticsMatcher.expectValue(SemanticsProperties.ContentDescription, listOf("Show password")))
        rule.onAllNodesWithTag("email-reveal").assertCountEquals(0)
    }

    @Test fun newPasswordAndNameHintsOnRegister() {
        show(FakeActions())
        click("register")
        rule.onNodeWithTag("name").assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.ContentType))
        rule.onNodeWithTag("password").assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.ContentType))
    }

    @Test fun signInNeedsBothFieldsThenCallsTheFlow() {
        val actions = FakeActions(AuthConfig())
        show(actions)
        rule.onNodeWithTag("sign-in").assertIsNotEnabled()
        type("email", " ada@acme.com ")
        rule.onNodeWithTag("sign-in").assertIsNotEnabled()
        type("password", "secret")
        rule.onNodeWithTag("sign-in").assertIsEnabled()
        click("sign-in")
        assertEquals(listOf("signIn:ada@acme.com:null"), actions.calls.filter { it.startsWith("signIn") })
    }

    @Test fun theHumanCheckAppearsOnlyWithASiteKeyAndGatesTheButton() {
        val none = FakeActions(AuthConfig())
        show(none)
        rule.onAllNodesWithTag("human-check").assertCountIsZero()
    }

    @Test fun withASiteKeyTheTokenIsRequiredSentAndRenewed() {
        val actions = FakeActions(AuthConfig(turnstileSiteKey = "0x4AAA"))
        show(actions)
        rule.onNodeWithTag("human-check").assertIsDisplayed()
        type("email", "a@b.co")
        type("password", "pw")
        rule.onNodeWithTag("sign-in").assertIsNotEnabled()
        click("pass-check")
        rule.onNodeWithTag("sign-in").assertIsEnabled()
        click("sign-in")
        assertEquals("signIn:a@b.co:tok", actions.calls.last { it.startsWith("signIn") })
        rule.onNodeWithTag("sign-in").assertIsNotEnabled()
    }

    @Test fun aFailedChallengeSaysSo() {
        show(FakeActions(AuthConfig(turnstileSiteKey = "0x4AAA")))
        click("fail-check")
        rule.onNodeWithText("The check didn't finish. Try again in a moment.").assertIsDisplayed()
    }

    @Test fun serverErrorsShowTheirMessageAndNeverTheTypedPassword() {
        val actions = FakeActions(AuthConfig()).also { it.failure = ApiError.Problem(401, "invalid_credentials", null, null) }
        show(actions)
        type("email", "a@b.co")
        type("password", "hunter2-secret")
        click("sign-in")
        rule.onNodeWithTag("error").assertTextEquals("That email and password don't match.")
        // What is typed is masked in the tree an accessibility service reads (`InputText` is the framework's autofill copy).
        rule.onNodeWithTag("password").assert(SemanticsMatcher("masked") { node ->
            node.config.getOrNull(SemanticsProperties.EditableText)?.text?.all { it == '\u2022' } == true && node.config.getOrNull(SemanticsProperties.Password) != null
        })
        rule.onAllNodesWithTag("error").assertCountEquals(1)
    }

    @Test fun providersAreButtonsAboveTheEmailForm() {
        val actions = FakeActions(AuthConfig(providers = listOf(de.swovo.opendesk.core.model.AuthProvider("google", "Google"), de.swovo.opendesk.core.model.AuthProvider("github", "GitHub"))))
        val opened = mutableListOf<String>()
        rule.setContent { OpendeskTheme { AuthHost(actions, FakeCheck, onOpenBrowser = { opened += it }) } }
        rule.onNodeWithText("Continue with Google").assertIsDisplayed()
        click("provider-github")
        assertEquals(listOf("https://api.example/v1/auth/oauth/github/start"), opened)
        assertTrue(actions.calls.contains("oauthStart:github"))
    }

    @Test fun aProviderCodeIsExchangedOnlyByTheScreenThatStartedIt() {
        val actions = FakeActions(AuthConfig(providers = listOf(de.swovo.opendesk.core.model.AuthProvider("github", "GitHub"))))
        var signedIn = 0
        rule.setContent { OpendeskTheme { AuthHost(actions, FakeCheck, onSignedIn = { signedIn++ }) } }
        // A callback nobody here started is ignored.
        actions.results.tryEmit(de.swovo.opendesk.core.session.OAuthOutcome.Code(Secret("stray"), Secret("v0")))
        rule.waitForIdle()
        assertTrue(actions.calls.none { it.startsWith("exchange") })
        click("provider-github")
        actions.results.tryEmit(de.swovo.opendesk.core.session.OAuthOutcome.Code(Secret("c1"), Secret("v1")))
        rule.waitForIdle()
        assertEquals(listOf("exchange:c1:v1"), actions.calls.filter { it.startsWith("exchange") })
        assertEquals(1, signedIn)
    }

    @Test fun aFailedProviderSignInShowsItsMessage() {
        val actions = FakeActions(AuthConfig(providers = listOf(de.swovo.opendesk.core.model.AuthProvider("github", "GitHub"))))
        show(actions)
        click("provider-github")
        actions.results.tryEmit(de.swovo.opendesk.core.session.OAuthOutcome.Failure(de.swovo.opendesk.core.session.OAuthOutcome.Reason.Provider, "signup_disabled"))
        rule.waitForIdle()
        rule.onNodeWithTag("error").assertTextEquals("This server only accepts invited people.")
    }

    private class FakePasskeys(var result: de.swovo.opendesk.core.session.PasskeyResult) : de.swovo.opendesk.core.session.Passkeys {
        var asserted = 0
        override suspend fun assert(options: JsonElement, fallbackRpId: String): de.swovo.opendesk.core.session.PasskeyResult { asserted++; return result }
        override suspend fun register(options: JsonElement, fallbackRpId: String) = result
    }

    private fun showWithPasskeys(actions: FakeActions, system: de.swovo.opendesk.core.session.Passkeys?, onSignedIn: () -> Unit = {}) {
        rule.setContent { OpendeskTheme { AuthHost(actions, FakeCheck, onSignedIn = onSignedIn, passkeys = system) } }
    }

    @Test fun thePasskeyButtonNeedsTheServerTheInstanceAndTheSystem() {
        val ok = de.swovo.opendesk.core.session.PasskeyResult.Ok(kotlinx.serialization.json.JsonObject(emptyMap()))
        showWithPasskeys(FakeActions(AuthConfig(passkeys = true)), FakePasskeys(ok))
        rule.onNodeWithTag("passkey").assertIsDisplayed()
    }

    @Test fun noPasskeyButtonWithoutTheServersSupportOrOnASelfHostedInstance() {
        val ok = de.swovo.opendesk.core.session.PasskeyResult.Ok(kotlinx.serialization.json.JsonObject(emptyMap()))
        showWithPasskeys(FakeActions(AuthConfig(passkeys = false)), FakePasskeys(ok))
        rule.onAllNodesWithTag("passkey").assertCountEquals(0)
    }

    @Test fun noPasskeyButtonOnASelfHostedInstance() {
        val ok = de.swovo.opendesk.core.session.PasskeyResult.Ok(kotlinx.serialization.json.JsonObject(emptyMap()))
        val actions = FakeActions(AuthConfig(passkeys = true)).also { it.state.value = it.state.value.copy(instance = Instance.CLOUD.copy(selfHosted = true)) }
        showWithPasskeys(actions, FakePasskeys(ok))
        rule.onAllNodesWithTag("passkey").assertCountEquals(0)
    }

    @Test fun noPasskeyButtonWithoutAPasskeySystem() {
        showWithPasskeys(FakeActions(AuthConfig(passkeys = true)), null)
        rule.onAllNodesWithTag("passkey").assertCountEquals(0)
    }

    @Test fun aPasskeySignInBeginsAssertsAndFinishes() {
        val actions = FakeActions(AuthConfig(passkeys = true))
        var signedIn = 0
        showWithPasskeys(actions, FakePasskeys(de.swovo.opendesk.core.session.PasskeyResult.Ok(kotlinx.serialization.json.JsonObject(emptyMap()))), { signedIn++ })
        click("passkey")
        assertEquals(listOf("passkeyBegin", "passkeyFinish:pk-token"), actions.calls.filter { it.startsWith("passkey") })
        assertEquals(1, signedIn)
    }

    @Test fun cancellingTheSystemSheetSaysNothing() {
        val actions = FakeActions(AuthConfig(passkeys = true))
        showWithPasskeys(actions, FakePasskeys(de.swovo.opendesk.core.session.PasskeyResult.Cancelled))
        click("passkey")
        rule.onAllNodesWithTag("error").assertCountEquals(0)
        assertTrue(actions.calls.none { it.startsWith("passkeyFinish") })
    }

    @Test fun aFailedPasskeyShowsItsMessageAndSignsNothingIn() {
        val actions = FakeActions(AuthConfig(passkeys = true))
        showWithPasskeys(actions, FakePasskeys(de.swovo.opendesk.core.session.PasskeyResult.Failed(de.swovo.opendesk.core.session.PasskeyResult.Reason.NoPasskey)))
        click("passkey")
        rule.onNodeWithTag("error").assertTextEquals("No passkey for this server is on this phone. Sign in another way, then add one.")
        assertTrue(actions.calls.none { it.startsWith("passkeyFinish") })
    }

    @Test fun providersOnlyServerHidesTheEmailForm() {
        show(FakeActions(AuthConfig(passwordLogin = false, providers = listOf(de.swovo.opendesk.core.model.AuthProvider("github", "GitHub")))))
        rule.onNodeWithTag("provider-github").assertIsDisplayed()
        rule.onAllNodesWithTag("email").assertCountEquals(0)
        rule.onAllNodesWithTag("password-off").assertCountEquals(0)
    }

    @Test fun passwordLoginOffShowsAMessageInsteadOfTheForm() {
        show(FakeActions(AuthConfig(passwordLogin = false)))
        rule.onNodeWithTag("password-off").assertIsDisplayed()
        rule.onAllNodesWithTag("email").assertCountIsZero()
    }

    @Test fun anUnreachableServerOffersARetryAndAServerChange() {
        val actions = FakeActions(null).also { it.state.value = it.state.value.copy(authConfigError = "Couldn't reach the server.") }
        show(actions)
        rule.onNodeWithText("Couldn't reach the server.").assertIsDisplayed()
        click("retry-config")
        assertTrue(actions.calls.count { it == "loadAuthConfig" } >= 2)
        rule.onNodeWithTag("server-change").assertIsDisplayed()
    }

    @Test fun registerOnlyWhenTheServerAllowsSignup() {
        show(FakeActions(AuthConfig(signupEnabled = false)))
        rule.onAllNodesWithTag("register").assertCountIsZero()
    }

    @Test fun registerSubmitsNameEmailAndCheck() {
        val actions = FakeActions(AuthConfig(signupEnabled = true, turnstileSiteKey = "k"))
        show(actions)
        click("register")
        type("name", " Grace ")
        type("email", "g@b.co")
        type("password", "a-long-password")
        click("pass-check")
        click("register-submit")
        assertEquals("register:Grace:g@b.co:tok", actions.calls.last { it.startsWith("register") })
    }

    @Test fun forgotPasswordShowsTheSentState() {
        val actions = FakeActions(AuthConfig())
        show(actions)
        click("forgot")
        type("email", "a@b.co")
        click("forgot-submit")
        rule.onNodeWithText("Check your email").assertIsDisplayed()
        assertTrue(actions.calls.contains("forgot:a@b.co:null"))
    }

    @Test fun twoFactorStepVerifiesACodeAndCanSwitchToARecoveryCode() {
        val actions = FakeActions(AuthConfig()).also { it.outcome = SignInOutcome.Mfa(Secret("mfa-token")) }
        show(actions)
        type("email", "a@b.co")
        type("password", "pw")
        click("sign-in")
        rule.onNodeWithTag("auth-title").assertTextEquals("Two-factor code")
        rule.onNodeWithTag("code").assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.ContentType))
        type("code", "123 456")
        click("verify")
        assertEquals("mfa:mfa-token:123 456", actions.calls.last { it.startsWith("mfa") })
        click("toggle-recovery")
        rule.onNodeWithText("Recovery code").assertIsDisplayed()
        rule.onNodeWithTag("code").assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Password))
        type("code", "abcd-1234")
        click("verify")
        assertEquals("mfa:mfa-token:abcd-1234", actions.calls.last { it.startsWith("mfa") })
    }

    @Test fun linkStepAsksForThePasswordOfTheNamedAccount() {
        val actions = FakeActions(AuthConfig()).also { it.outcome = SignInOutcome.Link(Secret("link-token"), "a@b.co") }
        show(actions)
        type("email", "a@b.co"); type("password", "pw"); click("sign-in")
        rule.onNodeWithTag("auth-title").assertTextEquals("Link your account")
        rule.onNodeWithText("a@b.co already has a password on this server. Enter it once to sign in this way from now on.").assertIsDisplayed()
        actions.outcome = SignInOutcome.SignedIn()
        type("password", "pw"); click("link")
        assertTrue(actions.calls.contains("link:link-token"))
    }

    @Test fun serverPickerShowsAValidationMessageThenReturnsOnSuccess() {
        val actions = FakeActions(AuthConfig()).also { it.serverFailure = InstanceException.Rejected(InstanceUrlError.Insecure) }
        show(actions)
        click("server-change")
        type("server-field", "http://desk.acme.com")
        click("server-continue")
        rule.onNodeWithTag("error").assertTextEquals("Use an https address.")
        actions.serverFailure = null
        click("server-continue")
        rule.onNodeWithTag("auth-title").assertTextEquals("Sign in")
        assertTrue(actions.calls.contains("server:http://desk.acme.com"))
    }

    @Test fun cloudShortcutPicksTheHostedService() {
        val actions = FakeActions(AuthConfig())
        show(actions)
        click("server-change")
        click("server-cloud")
        assertTrue(actions.calls.contains("server:opendesk.sh"))
    }

    @Test fun addingAnAccountHasItsOwnTitleAndAClose() {
        var closed = false
        show(FakeActions(AuthConfig()), adding = true, onClose = { closed = true })
        rule.onNodeWithTag("hero-title").assertTextEquals("Add another account")
        click("close")
        assertTrue(closed)
    }

    @Test fun signedInTellsTheHostSoASheetCanClose() {
        var signedIn = 0
        val actions = FakeActions(AuthConfig())
        show(actions, onSignedIn = { signedIn++ })
        type("email", "a@b.co"); type("password", "pw"); click("sign-in")
        assertEquals(1, signedIn)
    }

    @Test fun passwordFieldIsNotSaved() {
        val tester = StateRestorationTester(rule)
        tester.setContent { OpendeskTheme { AuthHost(FakeActions(AuthConfig()), FakeCheck) } }
        type("email", "a@b.co")
        type("password", "never-saved")
        tester.emulateSavedInstanceStateRestore()
        rule.onNodeWithTag("password").assertTextEquals("Password", "")
        rule.onNodeWithTag("email").assertTextContains("")
    }
}

private fun androidx.compose.ui.test.SemanticsNodeInteractionCollection.assertCountIsZero() = assertCountEquals(0)
