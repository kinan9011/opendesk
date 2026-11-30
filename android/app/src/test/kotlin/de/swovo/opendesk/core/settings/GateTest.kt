package de.swovo.opendesk.core.settings

import de.swovo.opendesk.core.model.Role
import de.swovo.opendesk.core.net.ApiError
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GateTest {
    private fun problem(status: Int, code: String?) = ApiError.Problem(status, code, null, null)
    private val write = Capability.write(SettingsPage.Teams)

    @Test fun theRoleDecidesWhatIsDrawn() {
        var role = Role.Viewer
        val gate = Gate { role }
        assertFalse(gate.offers(write))
        role = Role.Agent; assertFalse(gate.offers(write))
        role = Role.Admin; assertTrue(gate.offers(write))
        assertFalse("owner only operations are not offered to an admin", gate.offers(Capability.TransferOwnership))
        role = Role.Owner; assertTrue(gate.offers(Capability.TransferOwnership))
    }

    @Test fun aForbiddenWriteRemovesTheControl() {
        val gate = Gate { Role.Admin }
        assertTrue(gate.refuseFrom(write, problem(403, "forbidden")))
        assertFalse(gate.offers(write))
        assertTrue("other controls stay", gate.offers(Capability.write(SettingsPage.Members)))
        gate.clear()
        assertTrue(gate.offers(write))
    }

    @Test fun aReauthOrMfa403IsNeverARefusal() {
        val gate = Gate { Role.Owner }
        for (code in listOf("reauth_required", "mfa_required", "feature_disabled", "workspace_suspended", "account_suspended")) {
            assertFalse(code, gate.refuseFrom(Capability.DeleteWorkspace, problem(403, code)))
        }
        assertTrue(gate.offers(Capability.DeleteWorkspace))
        assertEquals(emptySet<String>(), gate.refused.value)
    }

    @Test fun onlyA403Refuses() {
        val gate = Gate { Role.Admin }
        assertFalse(gate.refuseFrom(write, problem(404, "not_found")))
        assertFalse(gate.refuseFrom(write, problem(422, "validation_failed")))
        assertFalse(gate.refuseFrom(write, ApiError.Transport(ApiError.Kind.Timeout)))
        assertFalse(gate.refuseFrom(write, IllegalStateException()))
        assertTrue(gate.refuseFrom(write, problem(403, null)))
    }

    @Test fun nobodyBelowTheNeedMeetsIt() {
        assertTrue(Need.Member.met(Role.Viewer)); assertFalse(Need.Agent.met(Role.Viewer)); assertTrue(Need.Agent.met(Role.Agent))
        assertFalse(Need.Admin.met(Role.Agent)); assertTrue(Need.Admin.met(Role.Admin)); assertTrue(Need.Admin.met(Role.Owner))
        assertFalse(Need.Owner.met(Role.Admin)); assertTrue(Need.Owner.met(Role.Owner))
    }
}
