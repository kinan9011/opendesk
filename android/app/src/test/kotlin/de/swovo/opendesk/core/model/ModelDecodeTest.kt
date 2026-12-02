package de.swovo.opendesk.core.model

import de.swovo.opendesk.core.net.ApiJson
import kotlinx.serialization.builtins.serializer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelDecodeTest {
    @Test fun meWithMembershipsAndLenientEnums() {
        val me = ApiJson.decodeFromString(
            Me.serializer(),
            """{"user":{"id":"u1","email":"a@b.co","name":"","time_format":"24h","extra":1},"memberships":[
              {"workspace":{"id":"w1","name":"Margin","settings":{"tickets_enabled":false,"unknown":true}},"role":"owner"},
              {"workspace":{"id":"w2","name":"Other"},"role":"galaxy-brain"}]}""",
        )
        assertEquals("a@b.co", me.user.displayName)
        assertEquals("24h", me.user.timeFormat)
        assertEquals(Role.Owner, me.memberships[0].role)
        assertEquals("an unknown role is the least privileged one", Role.Viewer, me.memberships[1].role)
        assertFalse(me.memberships[0].workspace.ticketsOn)
        assertTrue(me.memberships[1].workspace.ticketsOn)
        assertEquals("w1", me.memberships[0].id)
    }

    @Test fun roles() {
        assertTrue(Role.Owner.isAdmin && Role.Admin.isAdmin)
        assertFalse(Role.Agent.isAdmin)
        assertTrue(Role.Agent.canWrite)
        assertFalse(Role.Viewer.canWrite)
    }

    @Test fun pageAcceptsBothShapes() {
        val serializer = Page.serializer(String.serializer())
        val wrapped = ApiJson.decodeFromString(serializer, """{"data":["a","b"],"next_cursor":"c1"}""")
        assertEquals(listOf("a", "b"), wrapped.data)
        assertEquals("c1", wrapped.nextCursor)
        val bare = ApiJson.decodeFromString(serializer, """["x"]""")
        assertEquals(listOf("x"), bare.data)
        assertNull(bare.nextCursor)
    }

    @Test fun authConfigDefaultsAndPushModes() {
        val empty = ApiJson.decodeFromString(AuthConfig.serializer(), "{}")
        assertTrue(empty.passwordLogin)
        assertFalse(empty.signupEnabled)
        assertEquals(PushMode.Off, empty.native.androidPush)
        val full = ApiJson.decodeFromString(AuthConfig.serializer(), """{"native":{"app_attest":true,"push":"direct","android_push":"direct","relay_url":null}}""")
        assertEquals(PushMode.Direct, full.native.push)
        assertEquals(PushMode.Direct, full.native.androidPush)
        val odd = ApiJson.decodeFromString(AuthConfig.serializer(), """{"native":{"android_push":"carrier-pigeon"}}""")
        assertEquals(PushMode.Off, odd.native.androidPush)
    }

    @Test fun authResultOutcomes() {
        val mfa = ApiJson.decodeFromString(AuthResult.serializer(), """{"mfa_required":true,"mfa_token":"m"}""")
        assertTrue(mfa.mfaRequired)
        assertNull(mfa.accessToken)
        val link = ApiJson.decodeFromString(AuthResult.serializer(), """{"link_required":true,"link_token":"l","email":"a@b.co"}""")
        assertTrue(link.linkRequired)
        assertEquals("a@b.co", link.email)
        val change = ApiJson.decodeFromString(AuthResult.serializer(), """{"access_token":"a","change_password":true,"user":{"id":"u"}}""")
        assertTrue(change.changePassword)
    }
}
