package de.swovo.opendesk.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import de.swovo.opendesk.core.settings.botlook.BotFill
import de.swovo.opendesk.core.settings.botlook.BotLooks
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The face composes on a canvas for every look of the allow-lists, a hostile stored look included (it is read first, so it is Ollie's). Pixels are a device check (NOT-RUN). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w400dp-h6000dp-xhdpi")
class BotFaceTest {
    @get:Rule val rule = createComposeRule()

    @Test fun everyShapeAccessoryAndBackgroundComposes() {
        val looks = BotLooks.SHAPES.flatMap { shape -> BotLooks.ACCESSORIES.map { acc -> BotLooks.OLLIE.copy(shape = shape, accessory = acc, background = BotLooks.BACKGROUNDS[(shape.length + acc.length) % 3], blush = true, mouth = "tongue") } } +
            listOf(BotLooks.OLLIE.copy(kind = "emoji", emoji = "🦊", background = "ring"), BotLooks.OLLIE.copy(kind = "image"), BotLooks.OLLIE.copy(fill = BotFill("solid", "#ffffff", "#ffffff"), eyes = "wink"))
        rule.setContent { Column { looks.forEachIndexed { i, look -> BotFace(look, 24.dp, tag = "face-$i") } } }
        for (i in looks.indices) rule.onNodeWithTag("face-$i").assertExists()
    }

    @Test fun aHostileStoredLookComposesAsOllie() {
        rule.setContent { BotFace(BotLooks.read(kotlinx.serialization.json.JsonPrimitive("<svg onload=alert(1)>")), 32.dp, tag = "hostile") }
        rule.onNodeWithTag("hostile").assertExists()
    }
}
