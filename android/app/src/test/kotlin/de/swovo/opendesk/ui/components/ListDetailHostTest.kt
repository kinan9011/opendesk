package de.swovo.opendesk.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.material3.Text
import androidx.compose.material3.adaptive.Posture
import androidx.compose.material3.adaptive.WindowAdaptiveInfo
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.window.core.layout.WindowSizeClass
import androidx.window.core.layout.computeWindowSizeClass
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w400dp-h900dp-xhdpi")
class ListDetailHostTest {
    @get:Rule val rule = createComposeRule()
    private val info = WindowAdaptiveInfo(WindowSizeClass.BREAKPOINTS_V1.computeWindowSizeClass(400f, 900f), Posture())

    @Test fun theOwnerHearsTheOpenIdAgainAfterARestoreAndWhenItClosesTheDetail() {
        val tester = StateRestorationTester(rule)
        val owner = mutableStateOf<String?>(null)
        var external: ((String?) -> Unit)? = null
        tester.setContent {
            // The owner keeps the id in plain state, as the mail and contacts sections do: a process restore empties it.
            var selected by remember { mutableStateOf<String?>(null) }
            owner.value = selected; external = { selected = it }
            ListDetailHost(
                selected = selected, onSelected = { selected = it }, listWidthDp = 300f, adaptiveInfo = info,
                empty = { Text("empty", modifier = Modifier.testTag("empty")) },
                list = { open -> Text("row", modifier = Modifier.testTag("row").clickable { open("a1") }) },
                detail = { id, _, _ -> Text("detail-$id", modifier = Modifier.testTag("detail-$id")) },
            )
        }
        rule.onNodeWithTag("row").performClick()
        rule.onNodeWithTag("detail-a1").assertIsDisplayed()
        assertEquals("a1", owner.value)
        tester.emulateSavedInstanceStateRestore()
        rule.waitForIdle()
        // The host restored its open id; the owner's own copy is told, so its highlight and keys agree with the screen.
        rule.onNodeWithTag("detail-a1").assertIsDisplayed()
        assertEquals("a1", owner.value)
        // The owner closing it (Escape, a gone conversation) closes the detail: the host mirrors null.
        external!!(null)
        rule.waitForIdle()
        rule.onNodeWithTag("row").assertIsDisplayed()
        rule.onNodeWithTag("detail-a1").assertDoesNotExist()
    }
}
