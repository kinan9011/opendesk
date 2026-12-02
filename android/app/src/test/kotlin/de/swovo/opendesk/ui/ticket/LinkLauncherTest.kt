package de.swovo.opendesk.ui.ticket

import android.content.Intent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LinkLauncherTest {
    @Test fun theMailIntentHoldsTheAddressAndNothingElse() {
        val intent = LinkLauncher.mailIntent("ada+tag@acme.com")
        assertEquals(Intent.ACTION_SENDTO, intent.action)
        assertEquals("mailto", intent.data?.scheme); assertEquals("ada+tag@acme.com", intent.data?.schemeSpecificPart)
        assertNull(intent.data?.query); assertNull(intent.extras)
    }
}
