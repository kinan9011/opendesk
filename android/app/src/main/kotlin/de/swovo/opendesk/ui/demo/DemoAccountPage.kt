package de.swovo.opendesk.ui.demo

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import de.swovo.opendesk.R
import de.swovo.opendesk.ui.components.Avatar
import de.swovo.opendesk.ui.components.ChromeScreen
import de.swovo.opendesk.ui.components.GlassHeaderBar
import de.swovo.opendesk.ui.components.InkButton
import de.swovo.opendesk.ui.components.LocalTabBarInset
import de.swovo.opendesk.ui.components.Notice
import de.swovo.opendesk.ui.components.Panel
import de.swovo.opendesk.ui.theme.Hue
import de.swovo.opendesk.ui.theme.OdType
import de.swovo.opendesk.ui.theme.OpendeskTheme

/**
 * The Account page inside the demo: the sample person and the one way out. There is no sign out (nothing was signed in), no second account
 * and no switch: the account of the demo is not a real one. "Exit demo" asks through the demo frame, like its strip does.
 */
@Composable
fun DemoAccountPage(name: String, email: String) {
    val exit = LocalDemoExit.current
    val c = OpendeskTheme.colors
    ChromeScreen(
        modifier = Modifier.testTag("demo-account"),
        header = { GlassHeaderBar(title = stringResource(R.string.account_title)) },
    ) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = LocalTabBarInset.current + 16.dp), Arrangement.spacedBy(14.dp)) {
            Panel {
                Row(Modifier.padding(16.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
                    Avatar(name, size = 52.dp)
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(name, style = OdType.text(17f, FontWeight.SemiBold, -0.01f), color = c.fg)
                        Text(email, style = OdType.mono(12.5f), color = c.fg3)
                    }
                }
            }
            Notice(stringResource(R.string.demo_account_body), hue = Hue.Amber)
            InkButton(stringResource(R.string.demo_exit), { exit() }, tag = "demo-account-exit")
        }
    }
}
