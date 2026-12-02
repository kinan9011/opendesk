package de.swovo.opendesk.a11y

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The audit itself: a bad fixture fails each rule, a good one passes. Without these the audits of the screens would prove nothing. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w400dp-h900dp-xhdpi")
class SemanticsAuditTest {
    @get:Rule val rule = createComposeRule()

    private fun audit(options: SemanticsAudit.Options = SemanticsAudit.Options(), content: @Composable () -> Unit): List<SemanticsAudit.Finding> {
        var density: androidx.compose.ui.unit.Density? = null
        rule.setContent { density = LocalDensity.current; content() }
        return SemanticsAudit.run(rule, density!!, options)
    }
    private fun rules(f: List<SemanticsAudit.Finding>) = f.map { it.rule }.toSet()

    @Test fun aGoodScreenHasNoFinding() {
        val f = audit {
            Column {
                Text("Title", Modifier.semantics { heading() })
                Text("Send", Modifier.size(100.dp, 48.dp).clickable(onClick = {}).semantics { role = Role.Button })
                Text("Wrong password", Modifier.semantics { liveRegion = LiveRegionMode.Polite }.testTag("error"))
            }
        }
        assertEquals(emptyList<SemanticsAudit.Finding>(), f)
    }

    @Test fun aClickableWithNoRoleIsFound() {
        assertTrue(SemanticsAudit.Rule.Role in rules(audit { Column { Text("T", Modifier.semantics { heading() }); Text("Go", Modifier.size(100.dp, 48.dp).clickable(onClick = {})) } }))
    }

    @Test fun aClickableWithNoNameIsFound() {
        assertTrue(SemanticsAudit.Rule.Name in rules(audit { Column { Text("T", Modifier.semantics { heading() }); Modifier.size(1.dp); androidx.compose.foundation.layout.Box(Modifier.size(60.dp).clickable(onClick = {}).semantics { role = Role.Button }) } }))
    }

    @Test fun aNamedByDescriptionClickablePasses() {
        assertTrue(SemanticsAudit.Rule.Name !in rules(audit { Column { Text("T", Modifier.semantics { heading() }); androidx.compose.foundation.layout.Box(Modifier.size(60.dp).clickable(onClick = {}).semantics { role = Role.Button; contentDescription = "Close" }) } }))
    }

    @Test fun aSmallTargetIsFoundWhenTheTouchMinimumIsTakenAway() {
        val f = audit {
            val base = androidx.compose.ui.platform.LocalViewConfiguration.current
            val shrunk = object : androidx.compose.ui.platform.ViewConfiguration by base { override val minimumTouchTargetSize = androidx.compose.ui.unit.DpSize.Zero }
            androidx.compose.runtime.CompositionLocalProvider(androidx.compose.ui.platform.LocalViewConfiguration provides shrunk) {
                Column { Text("T", Modifier.semantics { heading() }); Text("Tiny", Modifier.size(30.dp).clickable(onClick = {}).semantics { role = Role.Button }) }
            }
        }
        assertTrue(SemanticsAudit.Rule.Target in rules(f))
    }

    @Test fun twoSmallNeighboursShareTouchAreaAndAreFoundAtNormalFontToo() {
        val f = audit {
            Column {
                Text("T", Modifier.semantics { heading() })
                Text("One", Modifier.size(100.dp, 20.dp).clickable(onClick = {}).semantics { role = Role.Button })
                Text("Two", Modifier.size(100.dp, 20.dp).clickable(onClick = {}).semantics { role = Role.Button })
            }
        }
        assertTrue(SemanticsAudit.Rule.Overlap in rules(f))
    }

    @Test fun aScreenWithNoHeadingIsFound() {
        assertTrue(SemanticsAudit.Rule.Heading in rules(audit { Text("just text") }))
    }

    @Test fun aPartOfAScreenNeedsNoHeading() {
        assertTrue(SemanticsAudit.Rule.Heading !in rules(audit(SemanticsAudit.Options(needHeading = false)) { Text("just text") }))
    }

    @Test fun anErrorThatIsNotALiveRegionIsFound() {
        assertTrue(SemanticsAudit.Rule.Live in rules(audit { Column { Text("T", Modifier.semantics { heading() }); Text("Nope", Modifier.testTag("error")) } }))
    }

    @Test fun aProgressIndicatorWithNoNameIsFound() {
        assertTrue(SemanticsAudit.Rule.State in rules(audit { Column { Text("T", Modifier.semantics { heading() }); androidx.compose.material3.CircularProgressIndicator() } }))
    }

    @Test fun aNamedProgressIndicatorPasses() {
        assertTrue(SemanticsAudit.Rule.State !in rules(audit { Column { Text("T", Modifier.semantics { heading() }); androidx.compose.material3.CircularProgressIndicator(Modifier.semantics { contentDescription = "Loading" }) } }))
    }

    @Test fun aToggleWithoutAToggleRoleIsFound() {
        assertTrue(SemanticsAudit.Rule.State in rules(audit { Column { Text("T", Modifier.semantics { heading() }); Text("On", Modifier.size(100.dp, 48.dp).androidx_toggle()) } }))
    }

    private val choice = SemanticsAudit.Options(choiceTags = setOf("unread"))

    @Test fun aChoiceControlThatDoesNotSpeakItsStateIsFound() {
        val silent = audit(choice) { Column { Text("T", Modifier.semantics { heading() }); Text("Unread", Modifier.size(100.dp, 48.dp).semantics { role = Role.Button; onClick { true } }.testTag("unread")) } }
        assertTrue(SemanticsAudit.Rule.State in rules(silent))
    }

    @Test fun aChoiceControlThatSpeaksItsStatePasses() {
        val speaking = audit(choice) { Column { Text("T", Modifier.semantics { heading() }); Text("Unread", Modifier.size(100.dp, 48.dp).semantics { role = Role.Button; selected = false; onClick { true } }.testTag("unread")) } }
        assertTrue(SemanticsAudit.Rule.State !in rules(speaking))
    }

    @Test fun aChoiceControlThatIsNotDrawnIsFoundToo() {
        val gone = audit(choice) { Column { Text("T", Modifier.semantics { heading() }) } }
        assertTrue("a listed control that is missing is a stale list, not a pass", SemanticsAudit.Rule.State in rules(gone))
    }

    private fun Modifier.androidx_toggle() = this.toggleable(value = true, onValueChange = {})

    @Test fun textThatOverflowsAtALargeScaleIsFoundWhenAsked() {
        val f = audit(SemanticsAudit.Options(checkOverflow = true)) {
            Column { Text("T", Modifier.semantics { heading() }); Text("a very long unbroken line that cannot fit in the box", Modifier.size(40.dp, 20.dp), softWrap = false) }
        }
        assertTrue(SemanticsAudit.Rule.Overflow in rules(f))
    }

    @Test fun twoControlsThatOverlapAreFound() {
        val f = audit {
            androidx.compose.foundation.layout.Box {
                Text("T", Modifier.semantics { heading() })
                Text("One", Modifier.size(80.dp, 48.dp).clickable(onClick = {}).semantics { role = Role.Button })
                Text("Two", Modifier.size(80.dp, 48.dp).clickable(onClick = {}).semantics { role = Role.Button })
            }
        }
        assertTrue(SemanticsAudit.Rule.Overlap in rules(f))
    }

    @Test fun aNodeScrolledOutOfViewIsNotJudgedByItsClippedBounds() {
        val f = audit {
            Column {
                Text("T", Modifier.semantics { heading() })
                Column(Modifier.size(200.dp, 100.dp).verticalScroll(androidx.compose.foundation.rememberScrollState())) {
                    Text("Top", Modifier.size(200.dp, 90.dp).clickable(onClick = {}).semantics { role = Role.Button })
                    Text("Low", Modifier.size(200.dp, 48.dp).clickable(onClick = {}).semantics { role = Role.Button })
                    Text("Far", Modifier.size(200.dp, 48.dp).clickable(onClick = {}).semantics { role = Role.Button })
                }
            }
        }
        assertTrue(SemanticsAudit.Rule.Order !in rules(f) && SemanticsAudit.Rule.Overlap !in rules(f))
    }

}
