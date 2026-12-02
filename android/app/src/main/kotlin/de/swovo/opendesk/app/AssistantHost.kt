package de.swovo.opendesk.app

import de.swovo.opendesk.ui.components.tap
import de.swovo.opendesk.ui.components.tapPressed
import de.swovo.opendesk.ui.theme.glass
import de.swovo.opendesk.ui.theme.pressScale
import androidx.compose.foundation.layout.size
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import de.swovo.opendesk.R
import de.swovo.opendesk.core.model.AssistantPageContext
import de.swovo.opendesk.core.support.PageContext
import de.swovo.opendesk.core.support.RefTarget
import de.swovo.opendesk.ui.assistant.AssistantCallbacks
import de.swovo.opendesk.ui.assistant.AssistantHistoryContent
import de.swovo.opendesk.ui.assistant.AssistantPanelContent
import de.swovo.opendesk.ui.shell.Section
import de.swovo.opendesk.ui.ticket.LinkLauncher
import kotlinx.coroutines.launch

/** What Ollie is told about the screen: the kind of page and ids, never text from it (see [PageContext]). */
fun ollieContext(container: AppContainer): AssistantPageContext {
    val ticket = container.ticket.value?.ticketId
    return when {
        ticket != null && container.currentSection.value == Section.Inbox -> PageContext.ticket(ticket)
        container.currentSection.value == Section.Inbox -> PageContext.inbox(container.inbox.state.value.scope)
        container.currentSection.value == Section.Contacts -> PageContext.contacts()
        container.currentSection.value == Section.Settings -> PageContext.of("settings")
        container.currentSection.value == Section.Reports -> PageContext.of("reports")
        container.currentSection.value == Section.KnowledgeBase -> PageContext.of("kb")
        else -> PageContext.other()
    }
}

/**
 * Ollie's panel for the open account and workspace, in the pane or the sheet that holds it. The two approval buttons are the only
 * callers of the store's decision; everything the model wrote is shown as text (safe markdown), and its links go through the link policy.
 */
@Composable
fun AssistantHost(container: AppContainer, onNavigate: (RefTarget) -> Unit, onClose: (() -> Unit)?, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    // One set of stores per account and workspace: a switch of either gets fresh ones, so nothing is sent to the old workspace.
    val sessionState by container.session.state.collectAsState()
    val suite = remember(sessionState.activeAccountId, sessionState.workspace?.id) { container.assistantSuite() }
    val state by suite.chat.state.collectAsState()
    val tips by suite.tips.tips.collectAsState()
    val history by suite.history.state.collectAsState()
    var showHistory by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf<de.swovo.opendesk.core.model.AssistantSession?>(null) }
    LaunchedEffect(Unit) { suite.tips.load() }
    LaunchedEffect(showHistory) { if (showHistory) suite.history.load() }
    val open = { target: RefTarget ->
        when (target) {
            is RefTarget.Web -> LinkLauncher.open(context, target.action)
            else -> onNavigate(target)
        }
    }
    renaming?.let { target ->
        var title by remember(target.id) { mutableStateOf(target.title.orEmpty()) }
        androidx.compose.ui.window.Dialog(onDismissRequest = { renaming = null }) {
            androidx.compose.material3.Surface(shape = androidx.compose.foundation.shape.RoundedCornerShape(de.swovo.opendesk.ui.theme.Radius.Panel), color = de.swovo.opendesk.ui.theme.OpendeskTheme.colors.raised) {
                androidx.compose.foundation.layout.Column(Modifier.padding(20.dp), androidx.compose.foundation.layout.Arrangement.spacedBy(12.dp)) {
                    androidx.compose.material3.OutlinedTextField(title, { title = it }, singleLine = true, modifier = Modifier.testTag("ollie-rename-input"))
                    de.swovo.opendesk.ui.auth.PrimaryButton(androidx.compose.ui.res.stringResource(R.string.action_save), {
                        val t = title; renaming = null
                        scope.launch { runCatching { suite.history.rename(target.id, t)?.let(suite.chat::renamed) } }
                    }, tag = "ollie-rename-save")
                }
            }
        }
    }
    if (showHistory) {
        AssistantHistoryContent(history.sessions, history.error, onOpen = { s -> showHistory = false; scope.launch { suite.chat.open(s) } },
            onRename = { s -> renaming = s },
            onDelete = { s -> scope.launch { if (suite.history.delete(s.id)) suite.chat.deleted(s.id) } }, onClose = { showHistory = false })
        return
    }
    AssistantPanelContent(
        state, tips, System.currentTimeMillis(),
        AssistantCallbacks(
            onSend = { suite.chat.send(it, ollieContext(container)) }, onStop = suite.chat::stop, onNewChat = suite.chat::newChat, onRetry = { suite.chat.retry(ollieContext(container)) },
            onApprove = { id -> suite.chat.decide(id, true) }, onDecline = { id -> suite.chat.decide(id, false) },
            onTarget = open, onLink = { LinkLauncher.open(context, it) }, onHistory = { showHistory = true }, onClose = onClose, onTip = { suite.chat.send(it.prompt, ollieContext(container)) }, onDraft = suite.chat::setDraft,
        ),
        modifier,
    )
}

/** The round way into Ollie when its panel is closed: a 56 dp glass circle with Ollie's mark, beside the tab bar. */
@Composable
fun OllieFab(onClick: () -> Unit, modifier: Modifier = Modifier) {
    val label = androidx.compose.ui.res.stringResource(de.swovo.opendesk.R.string.ollie_open)
    val source = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    androidx.compose.foundation.layout.Box(
        modifier.pressScale(source, 0.9f).tapPressed(source, onClick = onClick).semantics { contentDescription = label }.testTag("ollie-fab"),
        contentAlignment = androidx.compose.ui.Alignment.Center,
    ) {
        androidx.compose.foundation.layout.Box(Modifier.size(56.dp).glass(androidx.compose.foundation.shape.CircleShape), contentAlignment = androidx.compose.ui.Alignment.Center) {
            de.swovo.opendesk.ui.components.OllieMark(28.dp)
        }
    }
}
