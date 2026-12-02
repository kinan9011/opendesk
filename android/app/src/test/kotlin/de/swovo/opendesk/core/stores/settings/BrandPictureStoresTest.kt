package de.swovo.opendesk.core.stores.settings

import de.swovo.opendesk.core.images.ImageUpload
import de.swovo.opendesk.core.model.Role
import de.swovo.opendesk.core.settings.RefusalText
import de.swovo.opendesk.core.stores.settings.channels.BrandPictureText
import de.swovo.opendesk.core.net.bodyText
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** A PNG header claiming [w] x [h] and nothing else: the model server (like the real one) reads the size from the header. */
internal fun fakePng(w: Int, h: Int, extra: Int = 0): ByteArray {
    fun u32(v: Int) = byteArrayOf((v ushr 24).toByte(), (v ushr 16).toByte(), (v ushr 8).toByte(), v.toByte())
    return byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A) + u32(13) + "IHDR".toByteArray() + u32(w) + u32(h) + byteArrayOf(8, 6, 0, 0, 0) + ByteArray(8) + ByteArray(extra)
}

/** The brand pictures on the model server (`BrandsWidgetsServer`, from `brands/api.go` 436-477, `images/http.go` and `images/process.go`). */
class BrandImagesStoreTest : BrandsRig() {
    private val io = CoroutineScope(Dispatchers.IO)
    private val png = fakePng(200, 100)
    private fun slot(id: String, slot: String) = bw.brands.getValue(id)["images"]!!.jsonObject[slot]

    @Test fun uploadSendsOnePutWithTheFileAndAdoptsTheAnswer() = runBlocking {
        val s = store()
        assertNull(s.images.upload("b1", "logo", png, true))
        assertEquals(1, desk.requests("PUT /v1/brands/b1/images/logo").size)
        val up = bw.uploads.single()
        assertEquals("b1", up.brand); assertEquals("logo", up.slot); assertEquals("image.png", up.filename); assertTrue(up.bytes.contentEquals(png))
        assertTrue("the record of the brand is the answer's", (s.brands.state.value.items.first { it["id"]!!.jsonPrimitive.content == "b1" }["images"]!!.jsonObject["logo"] as JsonPrimitive).content.startsWith("https://"))
    }

    @Test fun aPickerAnswerForAnotherBrandIsDropped() = runBlocking {
        bw.seedBrand("b2", "Beta")
        val s = store()
        assertEquals("a brand that is not in the list", de.swovo.opendesk.core.stores.settings.SettingsText.GONE, s.images.upload("zz9", "logo", png, true))
        assertEquals(de.swovo.opendesk.core.stores.settings.SettingsText.GONE, s.images.upload("b1", "not_a_slot", png, true))
        assertEquals(de.swovo.opendesk.core.stores.settings.SettingsText.GONE, s.images.upload("../x", "logo", png, true))
        assertTrue(desk.requests("PUT /v1/brands/zz9/images/logo").isEmpty() && bw.uploads.isEmpty())
    }

    @Test fun aPickerAnswerAfterAWorkspaceSwitchIsDropped() = runBlocking {
        val s = store()
        workspace = null
        assertEquals(de.swovo.opendesk.core.stores.settings.SettingsText.ENDED, s.images.upload("b1", "logo", png, true))
        assertTrue(bw.uploads.isEmpty())
    }

    @Test fun removeAnswersTheBrandNotA204() = runBlocking {
        val s = store()
        assertNull(s.images.upload("b1", "logo", png, true)); assertNull(s.images.upload("b1", "help_center_favicon", png, true))
        assertNull(s.images.remove("b1", "logo"))
        val rec = s.brands.state.value.items.first { it["id"]!!.jsonPrimitive.content == "b1" }["images"]!!.jsonObject
        assertEquals(JsonNull, rec["logo"]); assertTrue("the other slot is still set", rec["help_center_favicon"] is JsonPrimitive && rec["help_center_favicon"] != JsonNull)
    }

    @Test fun aFailedUploadLeavesTheSlotAsItWas() = runBlocking {
        val s = store()
        assertNull(s.images.upload("b1", "logo", png, true))
        val before = slot("b1", "logo")
        assertEquals(BrandPictureText.DIMENSIONS, s.images.upload("b1", "logo", fakePng(10, 10), true))
        assertEquals(before, slot("b1", "logo"))
        assertEquals("the line is under that picture too", BrandPictureText.DIMENSIONS, s.images.state.value.problem["b1:logo"])
    }

    @Test fun everyCodeHasALocalLine() = runBlocking {
        val s = store()
        assertEquals(BrandPictureText.DIMENSIONS, s.images.upload("b1", "logo", fakePng(5000, 100), true))
        assertEquals(BrandPictureText.DIMENSIONS, s.images.upload("b1", "logo", fakePng(4097, 100), true))
        assertEquals(BrandPictureText.UNSUPPORTED, s.images.upload("b1", "logo", "GIF89a not a png header at all".toByteArray(), false))
        assertEquals(BrandPictureText.TOO_LARGE, s.images.upload("b1", "logo", fakePng(100, 100, extra = 5 * 1024 * 1024 + 1), true))
        assertTrue(bw.uploads.isEmpty())
    }

    @Test fun the429HasItsOwnLine() = runBlocking {
        bw.imageLimit = 1
        val s = store()
        assertNull(s.images.upload("b1", "logo", png, true))
        assertEquals(BrandPictureText.IMAGE_RATE, s.images.upload("b1", "logo", png, true))
    }

    @Test fun aSecondUploadOfTheSameSlotWhileItRunsSendsNothing() = runBlocking {
        val s = store()
        val arrived = CountDownLatch(1); val go = CountDownLatch(1)
        desk.on("PUT /v1/brands/b1/images/logo") { arrived.countDown(); go.await(5, TimeUnit.SECONDS); de.swovo.opendesk.core.net.json(200, kotlinx.serialization.json.Json.encodeToString(JsonObject.serializer(), bw.brands.getValue("b1"))) }
        val first = io.async { s.images.upload("b1", "logo", png, true) }
        assertTrue(arrived.await(5, TimeUnit.SECONDS))
        assertEquals(SettingsText.BUSY, s.images.upload("b1", "logo", png, true))
        assertEquals(SettingsText.BUSY, s.images.remove("b1", "logo"))
        assertTrue("it is shown as running", "b1:logo" in s.images.state.value.busy)
        go.countDown(); first.await()
        assertEquals(1, desk.requests("PUT /v1/brands/b1/images/logo").size); assertTrue(desk.requests("DELETE /v1/brands/b1/images/logo").isEmpty())
        assertFalse("b1:logo" in s.images.state.value.busy)
    }

    @Test fun anImageUrlIsNeverRequested() = runBlocking {
        val s = store()
        assertNull(s.images.upload("b1", "logo", png, true)); s.load()
        assertTrue("every request went to the listed API routes", desk.requests.all { it.url.encodedPath.startsWith("/v1/brands") || it.url.encodedPath.startsWith("/v1/widgets") })
        assertTrue(desk.requests.none { it.url.encodedPath.startsWith("/v1/images") })
    }

    @Test fun aGoneBrandLeavesTheList() = runBlocking {
        val s = store()
        desk.on("PUT /v1/brands/b1/images/logo") { de.swovo.opendesk.core.net.json(404, """{"code":"not_found","detail":"Brand not found"}""") }
        assertEquals(SettingsText.GONE, s.images.upload("b1", "logo", png, true))
        assertTrue(s.brands.state.value.items.none { it["id"]!!.jsonPrimitive.content == "b1" })
    }

    @Test fun aRefusedWriteTakesTheControlsAway() = runBlocking {
        val s = store()
        bw.failNext = 403 to "forbidden"
        assertNotNull(s.images.upload("b1", "logo", png, true))
        assertFalse(s.brands.canWrite())
        assertEquals(RefusalText.Write, s.images.upload("b1", "logo", png, true))
    }

    @Test fun aViewerOrAgentUploadsNothing() = runBlocking {
        role = Role.Agent; server.role = "agent"
        val s = store()
        assertEquals(RefusalText.Write, s.images.upload("b1", "logo", png, true)); assertEquals(RefusalText.Write, s.images.remove("b1", "logo"))
        assertTrue(bw.uploads.isEmpty())
    }

    @Test fun aRefusedPictureIsSaidUnderItsSlotAndNothingIsSent() = runBlocking {
        val s = store()
        s.images.refused("b1", "logo", ImageUpload.Reason.NotAnImage)
        assertEquals(ImageUpload.line(ImageUpload.Reason.NotAnImage), s.images.state.value.problem["b1:logo"])
        s.images.refused("zz9", "logo", ImageUpload.Reason.NotAnImage)
        assertNull("a brand that is not in the list gets no line", s.images.state.value.problem["zz9:logo"])
        assertTrue(bw.uploads.isEmpty())
    }

    @Test fun aPictureForAnotherSlotWhileOneUploadsIsSaidNotDropped() = runBlocking {
        val s = store()
        val held = desk.hold("PUT /v1/brands/b1/images/logo") { de.swovo.opendesk.core.net.json(200, kotlinx.serialization.json.Json.encodeToString(JsonObject.serializer(), bw.brands.getValue("b1"))) }
        val first = io.async { s.images.upload("b1", "logo", png, true) }
        held.awaitArrived()
        assertEquals(SettingsText.BUSY, s.images.upload("b1", "help_center_favicon", png, true))
        assertEquals("the admin is told, under the slot he picked for", SettingsText.BUSY, s.images.state.value.problem["b1:help_center_favicon"])
        held.release(); first.await(); Unit
    }
}

/** The custom help center address on the model server (`brands/api.go`, `helpdomains/api.go`, `hostname.go`, `domain.go`). */
class HelpDomainStoreTest : BrandsRig() {
    private val io = CoroutineScope(Dispatchers.IO)
    private fun view(s: de.swovo.opendesk.core.stores.settings.channels.BrandsAndWidgetsStore, id: String = "b1") = de.swovo.opendesk.core.settings.channels.HelpDomainRules.view(s.brands.state.value.items.first { it["id"]!!.jsonPrimitive.content == id })

    @Test fun aStatusIsOnlyWhatTheServerSaid() = runBlocking {
        val s = store()
        assertNull(s.domain.set("b1", "help.acme.test"))
        val v = view(s)!!
        assertEquals("pending", v.status); assertFalse(de.swovo.opendesk.core.settings.channels.HelpDomainRules.active(v))
        bw.dns["help.acme.test"] = true to true
        assertNull(s.domain.check("b1"))
        assertTrue(de.swovo.opendesk.core.settings.channels.HelpDomainRules.active(view(s)!!))
        // The records' own marks are never read as "active": the server says pending with a found TXT and a missing CNAME.
        bw.dns["help.acme.test"] = true to false
        assertNull(s.domain.check("b1"))
        val partial = view(s)!!
        assertEquals("pending", partial.status); assertEquals(listOf(true, false), partial.records.map { it.found }); assertFalse(de.swovo.opendesk.core.settings.channels.HelpDomainRules.active(partial))
    }

    @Test fun theShapeCheckRefusesIpsPortsAndSpaces() = runBlocking {
        val s = store()
        for (bad in listOf("", "192.168.1.1", "help.example.com:8080", "help example.com", "exa mple.com", "http://", "-bad.example.com", "help..example.com", "help.example.c_m")) assertNotNull(bad, s.domain.set("b1", bad))
        assertTrue("nothing was sent", desk.requests("PUT /v1/brands/b1/help-domain").isEmpty())
    }

    @Test fun aUrlTypedIsReducedToItsHostLikeGo() = runBlocking {
        val s = store()
        assertNull(s.domain.set("b1", "  HTTPS://Help.Acme.Test/path?x=1#y "))
        assertEquals("""{"hostname":"help.acme.test"}""", desk.requests("PUT /v1/brands/b1/help-domain").single().bodyText.trim())
    }

    @Test fun hostnameInvalidAndDomainTakenAreMapped() = runBlocking {
        bw.seedBrand("b2", "Beta")
        val s = store()
        // The server's refusal of a bare registrable domain (the public suffix rule is the server's, not mirrored here):
        assertEquals(BrandPictureText.HOSTNAME, s.domain.set("b1", "acme.test"))
        bw.dns["help.beta.test"] = true to true
        assertNull(s.domain.set("b2", "help.beta.test")); assertNull(s.domain.check("b2"))
        assertEquals(BrandPictureText.TAKEN, s.domain.set("b1", "help.beta.test"))
    }

    @Test fun setAndCheckRateLimitsHaveTheirLines() = runBlocking {
        bw.domainSetLimit = 1; bw.checkLimit = 1
        val s = store()
        assertNull(s.domain.set("b1", "help.acme.test"))
        assertEquals(BrandPictureText.SET_RATE, s.domain.set("b1", "docs.acme.test"))
        assertNull(s.domain.check("b1"))
        assertEquals(BrandPictureText.CHECK_RATE, s.domain.check("b1"))
    }

    @Test fun checkIs404WhenNoDomainAndTheRowIsRefreshed() = runBlocking {
        val s = store()
        assertEquals(BrandPictureText.NO_DOMAIN, s.domain.check("b1"))
        assertEquals("the brand is still listed", listOf("b1"), ids(s.brands))
    }

    @Test fun removeIs204AndA404AlsoClears() = runBlocking {
        val s = store()
        assertNull(s.domain.set("b1", "help.acme.test")); assertNotNull(view(s))
        assertNull(s.domain.remove("b1")); assertNull(view(s))
        assertNull("nothing to remove is the same", s.domain.remove("b1"))
    }

    @Test fun aSlowCheckIsWaitedFor() = runBlocking {
        val s = store()
        assertNull(s.domain.set("b1", "help.acme.test"))
        val hold = CountDownLatch(1); bw.checkHold = hold
        val running = io.async { s.domain.check("b1") }
        desk.await { "domain:b1" in s.domain.state.value.busy }
        hold.countDown()
        assertNull(running.await())
        assertFalse("domain:b1" in s.domain.state.value.busy)
    }

    @Test fun aSecondActionWhileItRunsSendsNothing() = runBlocking {
        val s = store()
        assertNull(s.domain.set("b1", "help.acme.test"))
        val hold = CountDownLatch(1); bw.checkHold = hold
        val first = io.async { s.domain.check("b1") }
        desk.await { desk.requests("POST /v1/brands/b1/help-domain/check").isNotEmpty() }
        assertEquals(SettingsText.BUSY, s.domain.check("b1")); assertEquals(SettingsText.BUSY, s.domain.remove("b1"))
        hold.countDown(); first.await()
        assertEquals(1, desk.requests("POST /v1/brands/b1/help-domain/check").size)
    }

    @Test fun aLateAnswerForAnotherBrandIsDropped() = runBlocking {
        bw.seedBrand("b2", "Beta")
        val s = store()
        assertNull(s.domain.set("b2", "help.beta.test"))
        assertNull("b1 has none", view(s, "b1")); assertEquals("help.beta.test", view(s, "b2")!!.hostname)
        assertEquals("a brand that is not in the list gets nothing", SettingsText.GONE, s.domain.set("zz9", "help.acme.test"))
        assertEquals(SettingsText.GONE, s.domain.check("../x")); assertTrue(desk.requests("PUT /v1/brands/zz9/help-domain").isEmpty())
    }

    @Test fun aSwitchOfWorkspaceSendsNothing() = runBlocking {
        val s = store()
        workspace = null
        assertEquals(SettingsText.ENDED, s.domain.set("b1", "help.acme.test"))
        assertTrue(desk.requests("PUT /v1/brands/b1/help-domain").isEmpty())
    }

    @Test fun aRefusedWriteTakesTheControlsAway() = runBlocking {
        val s = store()
        bw.failNext = 403 to "forbidden"
        assertNotNull(s.domain.set("b1", "help.acme.test"))
        assertFalse(s.brands.canWrite())
    }

    @Test fun recordsAreNeverLoggedOrSavedAndOnlyOnTheBrandRecord() = runBlocking {
        val s = store()
        assertNull(s.domain.set("b1", "help.acme.test"))
        assertFalse("the domain store holds no record of its own", s.domain.state.value.toString().contains("opendesk-verify"))
        assertTrue("the brand's own record carries them", view(s)!!.records.any { it.value.startsWith("opendesk-verify=") })
    }


    @Test fun aNonAsciiHostIsSentAsTypedNeverAsAnotherName() = runBlocking {
        val s = store()
        assertNull(s.domain.set("b1", "Hilfe.Straße.de"))
        assertEquals("""{"hostname":"hilfe.straße.de"}""", desk.requests("PUT /v1/brands/b1/help-domain").single().bodyText.trim())
        assertEquals("the host is not turned into hilfe.strasse.de (IDNA2003)", "hilfe.straße.de", view(s)!!.hostname)
    }
}
