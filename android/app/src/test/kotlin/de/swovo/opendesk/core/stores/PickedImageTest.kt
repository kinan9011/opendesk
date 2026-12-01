package de.swovo.opendesk.core.stores

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The profile photo and the workspace logo: an image goes to the account (and workspace) it was asked for, and to no other. */
class PickedImageTest {
    private class Sink { val sent = mutableListOf<String>(); val refused = mutableListOf<String>(); var taken = 0 }
    private val image = byteArrayOf(1, 2, 3)

    /** The profile photo's rule: the account alone. */
    private fun profile(sink: Sink, scope: kotlinx.coroutines.CoroutineScope, target: PhotoTarget?, openAccount: () -> String?, store: String = "profile-store", prepare: suspend () -> ByteArray? = { image }) =
        PickedImage.deliver(scope, target, { t -> t.stillOpenAccount(openAccount()) }, { sink.taken++; store }, prepare, { sink.refused += it }, { s, _ -> sink.sent += s })

    /** The logo's rule: the account and the workspace. */
    private fun logo(sink: Sink, scope: kotlinx.coroutines.CoroutineScope, target: PhotoTarget?, open: () -> Pair<String?, String?>, store: String = "logo-store", prepare: suspend () -> ByteArray? = { image }) =
        PickedImage.deliver(scope, target, { t -> open().let { t.stillOpen(it.first, it.second) } }, { sink.taken++; store }, prepare, { sink.refused += it }, { s, _ -> sink.sent += s })

    @Test fun aProfilePhotoPickedWhileAnotherAccountIsOpenSendsNothing() = runBlocking {
        val sink = Sink()
        profile(sink, this, PhotoTarget("a1", null, "profile"), { "a2" }).join()
        assertEquals(emptyList<String>(), sink.sent); assertEquals(emptyList<String>(), sink.refused); assertEquals("no store was even taken", 0, sink.taken)
    }

    @Test fun aProfilePhotoPickedWhileTheAccountIsStillOpenIsSentToItsStore() = runBlocking {
        val sink = Sink()
        profile(sink, this, PhotoTarget("a1", null, "profile"), { "a1" }).join()
        assertEquals(listOf("profile-store"), sink.sent)
    }

    @Test fun aProfilePhotoDroppedWhenTheAccountChangesWhileTheImageIsPrepared() = runBlocking {
        val sink = Sink(); var open: String? = "a1"; val gate = CompletableDeferred<Unit>()
        val job = profile(sink, this, PhotoTarget("a1", null, "profile"), { open }, prepare = { gate.await(); image })
        assertEquals("the store was taken where the answer arrived", 1, sink.taken)
        open = "a2"; gate.complete(Unit); job.join()
        assertEquals(emptyList<String>(), sink.sent); assertEquals(emptyList<String>(), sink.refused)
    }

    @Test fun anImageThatCannotBeUsedIsReportedToTheStoreItWasAskedFor() = runBlocking {
        val sink = Sink()
        profile(sink, this, PhotoTarget("a1", null, "profile"), { "a1" }, prepare = { null }).join()
        assertEquals(listOf("profile-store"), sink.refused); assertEquals(emptyList<String>(), sink.sent)
    }

    @Test fun aLogoPickedAfterTheWorkspaceChangedSendsNothing() = runBlocking {
        val sink = Sink()
        logo(sink, this, PhotoTarget("a1", "wA", "logo"), { "a1" to "wB" }).join()
        assertEquals(emptyList<String>(), sink.sent); assertEquals(0, sink.taken)
    }

    @Test fun aLogoPickedAfterTheAccountChangedSendsNothing() = runBlocking {
        val sink = Sink()
        logo(sink, this, PhotoTarget("a1", "wA", "logo"), { "a2" to "wA" }).join()
        assertEquals(emptyList<String>(), sink.sent)
    }

    @Test fun aLogoDroppedWhenTheWorkspaceChangesWhileTheImageIsPrepared() = runBlocking {
        val sink = Sink(); var open: Pair<String?, String?> = "a1" to "wA"; val gate = CompletableDeferred<Unit>()
        val job = logo(sink, this, PhotoTarget("a1", "wA", "logo"), { open }, prepare = { gate.await(); image })
        open = "a1" to "wB"; gate.complete(Unit); job.join()
        assertEquals(emptyList<String>(), sink.sent); assertEquals(emptyList<String>(), sink.refused)
    }

    @Test fun aLogoPickedWhereItWasAskedIsSentToTheStoreTakenWhenTheAnswerArrived() = runBlocking {
        val sink = Sink()
        logo(sink, this, PhotoTarget("a1", "wA", "logo"), { "a1" to "wA" }).join()
        assertEquals(listOf("logo-store"), sink.sent); assertEquals(1, sink.taken)
    }

    @Test fun theTargetAndTheStoreAreTakenBeforeAnythingSuspends() = runBlocking {
        // runBlocking's loop runs a dispatched launch only once this body suspends: a store taken here, before the join, was taken on the caller's thread.
        val sink = Sink(); val gate = CompletableDeferred<Unit>()
        val job = logo(sink, this, PhotoTarget("a1", "wA", "logo"), { "a1" to "wA" }, prepare = { gate.await(); image })
        assertEquals(1, sink.taken)
        gate.complete(Unit); job.join()
    }

    @Test fun noTargetMeansNoImageAndNoTargetWithoutAnAccountOrWorkspaceIsEverOpen() = runBlocking {
        val sink = Sink()
        logo(sink, this, null, { "a1" to "wA" }).join()
        logo(sink, this, PhotoTarget(null, "wA", "logo"), { null to "wA" }).join()
        logo(sink, this, PhotoTarget("a1", null, "logo"), { "a1" to null }).join()
        profile(sink, this, PhotoTarget(null, null, "profile"), { null }).join()
        assertEquals(emptyList<String>(), sink.sent); assertEquals(0, sink.taken)
        assertFalse(PhotoTarget("a1", null, "x").stillOpen("a1", null)); assertTrue(PhotoTarget("a1", null, "x").stillOpenAccount("a1"))
    }
}
