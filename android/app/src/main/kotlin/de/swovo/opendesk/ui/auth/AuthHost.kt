package de.swovo.opendesk.ui.auth

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Business
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.Fingerprint
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.Mail
import androidx.compose.material.icons.outlined.PlayCircle
import androidx.compose.material.icons.outlined.WifiOff
import androidx.compose.material3.Icon
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import de.swovo.opendesk.ui.components.Busy
import de.swovo.opendesk.ui.components.EmptyState
import de.swovo.opendesk.ui.components.InkButton
import de.swovo.opendesk.ui.components.OutlineButton
import de.swovo.opendesk.ui.components.tap
import de.swovo.opendesk.ui.components.tapPressed
import de.swovo.opendesk.ui.theme.OdType
import de.swovo.opendesk.ui.theme.OdWhite
import de.swovo.opendesk.ui.theme.pressScale
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import de.swovo.opendesk.R
import de.swovo.opendesk.core.instance.Instance
import de.swovo.opendesk.core.net.userMessage
import de.swovo.opendesk.core.session.AuthActions
import de.swovo.opendesk.core.session.OAuthOutcome
import de.swovo.opendesk.core.session.PasskeyResult
import de.swovo.opendesk.core.session.Passkeys
import de.swovo.opendesk.core.session.SignInOutcome
import de.swovo.opendesk.core.support.Secret
import de.swovo.opendesk.ui.theme.OpendeskTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** Where the sign-in is. Held in plain `remember` state: a pending two-factor or link token never reaches saved state. */
sealed interface AuthRoute {
    data object Server : AuthRoute
    data object Register : AuthRoute
    data object Forgot : AuthRoute
    data class Mfa(val token: Secret) : AuthRoute
    data class Link(val token: Secret, val email: String) : AuthRoute
}

/** A busy flag and an error line for one form. */
class SubmitState {
    var busy by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)

    suspend fun run(block: suspend () -> Unit) {
        busy = true
        error = null
        try {
            block()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            error = failure.userMessage
        } finally {
            busy = false
        }
    }
}

@Composable
fun rememberSubmit(): SubmitState = remember { SubmitState() }

/**
 * The sign-in flow: the server's sign-in form first, then the pages it leads to. [adding] is
 * the "Add another account" sheet over a signed-in app, which has a close button.
 */
@Composable
fun AuthHost(
    actions: AuthActions,
    humanCheck: HumanCheck,
    adding: Boolean = false,
    onClose: (() -> Unit)? = null,
    onSignedIn: () -> Unit = {},
    onOpenBrowser: (String) -> Unit = {},
    passkeys: Passkeys? = null,
    /** The first-run sign-in offers the demo when this is set (never on a sign-in over a signed-in app). */
    onTryDemo: (() -> Unit)? = null,
) {
    val flow by actions.state.collectAsState()
    var routes by remember { mutableStateOf(listOf<AuthRoute>()) }
    val route = routes.lastOrNull()
    BackHandler(enabled = routes.isNotEmpty()) { routes = routes.dropLast(1) }
    LaunchedEffect(flow.instance) { if (flow.authConfig == null) actions.loadAuthConfig() }

    fun follow(outcome: SignInOutcome) {
        when (outcome) {
            is SignInOutcome.SignedIn -> onSignedIn()
            is SignInOutcome.Mfa -> routes = routes + AuthRoute.Mfa(outcome.token)
            is SignInOutcome.Link -> routes = routes + AuthRoute.Link(outcome.token, outcome.email)
        }
    }

    when (route) {
        null -> SignInScreen(flow, actions, humanCheck, adding, onClose, onOpenBrowser, passkeys, onSignedIn = ::follow, onTryDemo = onTryDemo,
            onServer = { routes = routes + AuthRoute.Server }, onRegister = { routes = routes + AuthRoute.Register }, onForgot = { routes = routes + AuthRoute.Forgot })
        AuthRoute.Server -> ServerScreen(actions, onDone = { routes = emptyList() }, onBack = { routes = routes.dropLast(1) })
        AuthRoute.Register -> RegisterScreen(flow.instance, flow.authConfig?.turnstileSiteKey, actions, humanCheck, onSignedIn = ::follow, onBack = { routes = routes.dropLast(1) })
        AuthRoute.Forgot -> ForgotScreen(flow.authConfig?.turnstileSiteKey, flow.instance, actions, humanCheck, onBack = { routes = routes.dropLast(1) })
        is AuthRoute.Mfa -> MfaScreen(route.token, actions, onSignedIn = onSignedIn, onBack = { routes = routes.dropLast(1) })
        is AuthRoute.Link -> LinkScreen(route.token, route.email, actions, onSignedIn = ::follow, onBack = { routes = routes.dropLast(1) })
    }
}

private fun origin(instance: Instance) = instance.appOrigin.toString().trimEnd('/')

@Composable
private fun SignInScreen(
    flow: de.swovo.opendesk.core.session.AuthFlowState,
    actions: AuthActions,
    humanCheck: HumanCheck,
    adding: Boolean,
    onClose: (() -> Unit)?,
    onOpenBrowser: (String) -> Unit,
    passkeys: Passkeys?,
    onSignedIn: (SignInOutcome) -> Unit,
    onServer: () -> Unit,
    onRegister: () -> Unit,
    onForgot: () -> Unit,
    onTryDemo: (() -> Unit)? = null,
) {
    val config = flow.authConfig
    val scope = rememberCoroutineScope()
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    val submit = rememberSubmit()
    val check = rememberHumanCheck()
    val needsCheck = config?.humanCheckRequired == true
    val ready = email.isNotBlank() && password.isNotEmpty() && (!needsCheck || check.token != null)
    val colors = OpendeskTheme.colors

    // A provider sign-in this screen started comes back through the app's callback.
    var waitingForProvider by remember { mutableStateOf(false) }
    LaunchedEffect(actions) {
        actions.oauthResults.collect { outcome ->
            if (!waitingForProvider) return@collect
            waitingForProvider = false
            when (outcome) {
                is OAuthOutcome.Code -> submit.run { onSignedIn(actions.exchangeOAuth(outcome.code, outcome.verifier)) }
                is OAuthOutcome.Failure -> submit.error = outcome.message
            }
        }
    }

    fun startProvider(id: String) {
        if (submit.busy) return
        submit.error = null
        try {
            val url = actions.oauthStartUrl(id)
            waitingForProvider = true
            onOpenBrowser(url)
        } catch (failure: Exception) {
            submit.error = failure.userMessage
        }
    }

    fun passkeySignIn() {
        val system = passkeys ?: return
        if (submit.busy) return
        scope.launch {
            submit.run {
                val begin = actions.beginPasskey()
                when (val result = system.assert(begin.options, flow.instance.appOrigin.host)) {
                    is PasskeyResult.Ok -> onSignedIn(actions.finishPasskey(begin.passkeyToken, result.credential))
                    PasskeyResult.Cancelled -> Unit
                    is PasskeyResult.Failed -> submit.error = result.reason.message
                }
            }
        }
    }

    fun signIn() {
        if (!ready || submit.busy) return
        val token = check.token
        scope.launch {
            submit.run { onSignedIn(actions.signIn(email.trim(), password, token)) }
            check.consume()
        }
    }

    val passkeyOffered = passkeys != null && config?.passkeys == true && flow.instance.passkeysSupported
    val hasChoices = config != null && (config.providers.isNotEmpty() || passkeyOffered)
    val emailAvailable = config?.passwordLogin == true
    // With other ways in, the email form waits behind "Continue with email"; with none it is the way in.
    var emailOpen by remember { mutableStateOf(false) }
    val showEmail = emailAvailable && (!hasChoices || emailOpen)

    AuthScene(
        Painting.Roadside,
        hero = {
            Column(verticalArrangement = Arrangement.spacedBy(26.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    ServerChip(flow.instance, onServer)
                    Spacer(Modifier.weight(1f))
                    if (onClose != null) HeroCircleButton(Icons.Outlined.Close, stringResource(R.string.auth_close), onClose, tag = "close")
                }
                Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    OdWordmark(OdWhite)
                    HeroTitle(
                        stringResource(if (adding) R.string.auth_title_add else R.string.auth_hero_title),
                        subtitle = if (emailOpen) null else stringResource(if (adding) R.string.auth_subtitle_add else R.string.auth_subtitle),
                        size = 31f, tag = "hero-title",
                    )
                }
            }
        },
        panel = {
            when {
                config == null && flow.authConfigError != null -> {
                    EmptyState(
                        stringResource(R.string.auth_unavailable_title, flow.instance.displayHost), flow.authConfigError.orEmpty(), icon = Icons.Outlined.WifiOff,
                        action = { OutlineButton(stringResource(R.string.action_try_again), { scope.launch { actions.loadAuthConfig() } }, fullWidth = false, height = 38.dp, tag = "retry-config") },
                    )
                    DemoLink(onTryDemo, adding)
                }
                config == null -> Box(Modifier.fillMaxWidth().padding(vertical = 40.dp), Alignment.Center) { Busy() }
                else -> {
                    if (hasChoices && showEmail) {
                        Row(Modifier.heightIn(min = 40.dp).tap { emailOpen = false; submit.error = null }.testTag("all-options"), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = null, tint = colors.fg3, modifier = Modifier.size(14.dp))
                            Text(stringResource(R.string.auth_all_options), style = OdType.text(13.5f, FontWeight.Medium), color = colors.fg3)
                        }
                    }
                    Text(stringResource(R.string.auth_title), style = OdType.text(21f, FontWeight.SemiBold, -0.4f / 21f), color = colors.fg, modifier = Modifier.semantics { heading() }.testTag("auth-title"))
                    when {
                        hasChoices && !showEmail -> Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            for (provider in config.providers) {
                                OutlineButton(
                                    stringResource(R.string.auth_continue_with, provider.name), { startProvider(provider.id) }, enabled = !submit.busy, height = 50.dp,
                                    icon = providerIcon(provider.id), leading = providerLogo(provider.id), tag = "provider-${provider.id}",
                                )
                            }
                            if (passkeyOffered) OutlineButton(stringResource(R.string.passkey_sign_in), ::passkeySignIn, enabled = !submit.busy, height = 50.dp, icon = Icons.Outlined.Fingerprint, tag = "passkey")
                            if (emailAvailable) InkButton(stringResource(R.string.auth_continue_email), { emailOpen = true; submit.error = null }, enabled = !submit.busy, height = 50.dp, icon = Icons.Outlined.Mail, tag = "continue-email")
                        }
                        showEmail -> Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                            OdTextField(stringResource(R.string.auth_email), email, { email = it }, FieldKind.Email, placeholder = stringResource(R.string.auth_email_hint), tag = "email", enabled = !submit.busy)
                            OdTextField(stringResource(R.string.auth_password), password, { password = it }, FieldKind.Password, imeAction = ImeActionGo, onImeAction = ::signIn, tag = "password", enabled = !submit.busy)
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                                Text(
                                    stringResource(R.string.auth_forgot), style = OdType.text(13.5f, FontWeight.Medium), color = colors.fg3,
                                    modifier = Modifier.tap(onClick = onForgot).padding(vertical = 4.dp).testTag("forgot"),
                                )
                            }
                            HumanCheckArea(config.turnstileSiteKey, origin(flow.instance), check, humanCheck)
                            InkButton(stringResource(R.string.auth_sign_in), ::signIn, enabled = ready, busy = submit.busy, tag = "sign-in")
                        }
                        !config.passwordLogin -> Text(stringResource(R.string.auth_password_off), style = OdType.callout, color = colors.fg3, modifier = Modifier.testTag("password-off"))
                    }
                    submit.error?.let { ErrorText(it) }
                    if (config.signupEnabled) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally), verticalAlignment = Alignment.CenterVertically) {
                            Text(stringResource(R.string.auth_new_here), style = OdType.callout, color = colors.fg3)
                            Text(stringResource(R.string.auth_create_account), style = OdType.text(14f, FontWeight.Medium), color = colors.fg, modifier = Modifier.tap(onClick = onRegister).padding(vertical = 4.dp).testTag("register"))
                        }
                    }
                    DemoLink(onTryDemo, adding)
                }
            }
        },
    )
}

/** What the person is signing in to: the glass chip over the painting (`serverChip`), the way to the server picker. */
@Composable
private fun ServerChip(instance: Instance, onServer: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val label = stringResource(R.string.auth_server_chip_description, instance.displayHost)
    Box(
        Modifier.defaultMinSize(minHeight = 48.dp).pressScale(source, 0.97f).tapPressed(source, onClick = onServer).semantics { contentDescription = label }.testTag("server-change"),
        contentAlignment = Alignment.CenterStart,
    ) {
        Row(Modifier.height(38.dp).clearGlass(CircleShape).padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OdLogoMark(OdWhite, 15.dp)
            Text(instance.displayHost, style = OdType.text(14f, FontWeight.Medium), color = OdWhite, maxLines = 1, modifier = Modifier.testTag("server-host"))
            Text(stringResource(if (instance.isCloud) R.string.auth_server_cloud else R.string.auth_server_self_hosted), style = OdType.text(11.5f, FontWeight.Medium), color = OdWhite.copy(alpha = 0.78f), maxLines = 1)
            Icon(Icons.Outlined.KeyboardArrowDown, contentDescription = null, tint = OdWhite.copy(alpha = 0.78f), modifier = Modifier.size(14.dp))
        }
    }
}

/** "No account? Try the demo": offered on the first-run sign-in only, as a full-sized target. */
@Composable
private fun DemoLink(onTryDemo: (() -> Unit)?, adding: Boolean) {
    if (onTryDemo == null || adding) return
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
        Row(Modifier.tap(onClick = onTryDemo).heightIn(min = 48.dp).padding(horizontal = 12.dp).testTag("try-demo"), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Icon(Icons.Outlined.PlayCircle, contentDescription = null, tint = OpendeskTheme.colors.fg3, modifier = Modifier.size(15.dp))
            Text(stringResource(R.string.demo_try), style = OdType.text(13.5f, FontWeight.Medium), color = OpendeskTheme.colors.fg3)
        }
    }
}

/** A provider's symbol where there is one; Google and Microsoft have their own logo ([providerLogo]) instead. */
private fun providerIcon(id: String) = when (id) {
    "github" -> Icons.Outlined.Code
    "oidc" -> Icons.Outlined.Business
    else -> null
}

private val ImeActionGo = androidx.compose.ui.text.input.ImeAction.Go

@Composable
private fun ServerScreen(actions: AuthActions, onDone: () -> Unit, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    var address by remember { mutableStateOf("") }
    val submit = rememberSubmit()

    fun go(raw: String) {
        if (raw.isBlank() || submit.busy) return
        scope.launch { submit.run { actions.chooseServer(raw); onDone() } }
    }

    AuthPage(stringResource(R.string.auth_server_title), stringResource(R.string.auth_server_body), onBack = onBack) {
        OdTextField(stringResource(R.string.auth_server_field), address, { address = it }, FieldKind.Address, placeholder = stringResource(R.string.auth_server_hint),
            imeAction = ImeActionGo, onImeAction = { go(address) }, tag = "server-field", enabled = !submit.busy)
        submit.error?.let { ErrorText(it) }
        PrimaryButton(stringResource(R.string.auth_server_continue), { go(address) }, enabled = address.isNotBlank(), busy = submit.busy, tag = "server-continue")
        TextLink(stringResource(R.string.auth_server_use_cloud), { go("opendesk.sh") }, tag = "server-cloud")
    }
}

@Composable
private fun MfaScreen(token: Secret, actions: AuthActions, onSignedIn: () -> Unit, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    var code by remember { mutableStateOf("") }
    var recovery by remember { mutableStateOf(false) }
    val submit = rememberSubmit()

    fun verify() {
        if (code.isBlank() || submit.busy) return
        scope.launch { submit.run { actions.verifyMfa(token, code); onSignedIn() } }
    }

    AuthPage(stringResource(R.string.mfa_title), stringResource(if (recovery) R.string.mfa_body_recovery else R.string.mfa_body_code), onBack = onBack) {
        androidx.compose.runtime.key(recovery) {
            OdTextField(stringResource(if (recovery) R.string.mfa_recovery_code else R.string.mfa_code), code, { code = it },
                if (recovery) FieldKind.RecoveryCode else FieldKind.OneTimeCode, imeAction = ImeActionGo, onImeAction = ::verify, tag = "code", enabled = !submit.busy)
        }
        submit.error?.let { ErrorText(it) }
        PrimaryButton(stringResource(R.string.mfa_verify), ::verify, enabled = code.isNotBlank(), busy = submit.busy, tag = "verify")
        TextLink(stringResource(if (recovery) R.string.mfa_use_code else R.string.mfa_use_recovery), { recovery = !recovery; code = "" }, tag = "toggle-recovery")
    }
}

@Composable
private fun LinkScreen(token: Secret, email: String, actions: AuthActions, onSignedIn: (SignInOutcome) -> Unit, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    var password by remember { mutableStateOf("") }
    val submit = rememberSubmit()

    fun link() {
        if (password.isEmpty() || submit.busy) return
        scope.launch { submit.run { onSignedIn(actions.linkAccount(token, password)) } }
    }

    AuthPage(stringResource(R.string.link_title), stringResource(R.string.link_body, email), Painting.SkyFields, onBack) {
        OdTextField(stringResource(R.string.auth_password), password, { password = it }, FieldKind.Password, imeAction = ImeActionGo, onImeAction = ::link, tag = "password", enabled = !submit.busy)
        submit.error?.let { ErrorText(it) }
        PrimaryButton(stringResource(R.string.link_action), ::link, enabled = password.isNotEmpty(), busy = submit.busy, tag = "link")
    }
}

@Composable
private fun RegisterScreen(instance: Instance, siteKey: String?, actions: AuthActions, humanCheck: HumanCheck, onSignedIn: (SignInOutcome) -> Unit, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf("") }
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    val submit = rememberSubmit()
    val check = rememberHumanCheck()
    val ready = name.isNotBlank() && email.isNotBlank() && password.isNotEmpty() && (siteKey.isNullOrEmpty() || check.token != null)

    fun register() {
        if (!ready || submit.busy) return
        val token = check.token
        scope.launch {
            submit.run { onSignedIn(actions.register(name.trim(), email.trim(), password, token)) }
            check.consume()
        }
    }

    AuthPage(stringResource(R.string.register_title), stringResource(R.string.register_body, instance.displayHost), Painting.Meadow, onBack) {
        OdTextField(stringResource(R.string.register_name), name, { name = it }, FieldKind.Name, placeholder = stringResource(R.string.register_name_hint), tag = "name", enabled = !submit.busy)
        OdTextField(stringResource(R.string.register_email), email, { email = it }, FieldKind.Email, placeholder = stringResource(R.string.auth_email_hint), tag = "email", enabled = !submit.busy)
        OdTextField(stringResource(R.string.auth_password), password, { password = it }, FieldKind.NewPassword, imeAction = ImeActionGo, onImeAction = ::register, tag = "password", enabled = !submit.busy)
        HumanCheckArea(siteKey, origin(instance), check, humanCheck)
        submit.error?.let { ErrorText(it) }
        PrimaryButton(stringResource(R.string.register_action), ::register, enabled = ready, busy = submit.busy, tag = "register-submit")
    }
}

@Composable
private fun ForgotScreen(siteKey: String?, instance: Instance, actions: AuthActions, humanCheck: HumanCheck, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    var email by remember { mutableStateOf("") }
    var sent by remember { mutableStateOf(false) }
    val submit = rememberSubmit()
    val check = rememberHumanCheck()
    val ready = email.isNotBlank() && (siteKey.isNullOrEmpty() || check.token != null)

    fun send() {
        if (!ready || submit.busy) return
        val token = check.token
        scope.launch {
            submit.run { actions.forgotPassword(email.trim(), token); sent = true }
            check.consume()
        }
    }

    if (sent) {
        AuthPage(stringResource(R.string.forgot_sent_title), stringResource(R.string.forgot_sent_body), Painting.BigCloud, onBack) {}
    } else {
        AuthPage(stringResource(R.string.forgot_title), stringResource(R.string.forgot_body), Painting.BigCloud, onBack) {
            OdTextField(stringResource(R.string.auth_email), email, { email = it }, FieldKind.Email, placeholder = stringResource(R.string.auth_email_hint),
                imeAction = androidx.compose.ui.text.input.ImeAction.Send, onImeAction = ::send, tag = "email", enabled = !submit.busy)
            HumanCheckArea(siteKey, origin(instance), check, humanCheck)
            submit.error?.let { ErrorText(it) }
            PrimaryButton(stringResource(R.string.forgot_action), ::send, enabled = ready, busy = submit.busy, tag = "forgot-submit")
        }
    }
}
