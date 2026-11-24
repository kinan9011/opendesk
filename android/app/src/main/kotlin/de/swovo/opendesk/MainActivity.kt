package de.swovo.opendesk

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import de.swovo.opendesk.ui.shell.AppShell
import de.swovo.opendesk.ui.theme.OpendeskTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            OpendeskTheme {
                AppShell()
            }
        }
    }
}
