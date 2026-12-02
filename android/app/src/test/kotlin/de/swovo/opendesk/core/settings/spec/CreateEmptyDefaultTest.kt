package de.swovo.opendesk.core.settings.spec

import de.swovo.opendesk.core.stores.settings.agent.AgentSpecs
import de.swovo.opendesk.core.stores.settings.channels.ChannelSpecs
import de.swovo.opendesk.core.stores.settings.spec.InboxSpecs
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Lesson 53: a create field whose server default is not empty must SEND its empty value. A key left out of a create is the server's default, so an empty choice that is left out
 * is silently turned into the default (a procedure with no channel became "every chat and email"). The audit test walks every create form of the spec engine.
 */
class CreateEmptyDefaultTest {
    private fun one(spec: FieldSpec) = SpecPage(create = listOf(spec), edit = listOf(spec))

    @Test fun anEmptySelectionOfAListWhoseServerDefaultIsNotEmptyIsSentAsAnEmptyList() {
        val diff = SpecDiff.create(one(MultiField("channels", "Where", listOf("chat", "email"), byDefault = listOf("chat", "email"))), mapOf("channels" to FieldValue.Multi(emptyList())))
        assertTrue(diff.problems.toString(), diff.ok)
        assertEquals(JsonArray(emptyList()), diff.body["channels"])
    }

    @Test fun anEmptyListWhoseServerDefaultIsEmptyStaysOutOfTheBody() {
        val diff = SpecDiff.create(one(MultiField("bot_ids", "Bots", emptyList(), byDefault = emptyList())), mapOf("bot_ids" to FieldValue.Multi(emptyList())))
        assertTrue(diff.body.isEmpty())
        val none = SpecDiff.create(one(MultiField("x", "X", listOf("a"))), mapOf("x" to FieldValue.Multi(emptyList())))
        assertTrue("no default declared: left to the server", none.body.isEmpty())
    }

    @Test fun rowsWhoseServerDefaultIsNotEmptyAreSentEmptyToo() {
        val row = kotlinx.serialization.json.buildJsonObject { put("role", kotlinx.serialization.json.JsonPrimitive("visitor")) }
        val diff = SpecDiff.create(one(RecordsField("messages", "Messages", 6, default = listOf(row))), mapOf("messages" to FieldValue.Records(emptyList())))
        assertEquals(JsonArray(emptyList()), diff.body["messages"])
    }

    @Test fun aSelectionThatIsNotEmptyIsSentAsItIs() {
        val diff = SpecDiff.create(one(MultiField("channels", "Where", listOf("chat", "email"), byDefault = listOf("chat", "email"))), mapOf("channels" to FieldValue.Multi(listOf("email"))))
        assertEquals(JsonArray(listOf(kotlinx.serialization.json.JsonPrimitive("email"))), diff.body["channels"])
    }

    /** Every create form of the engine: a field that has a server default is, emptied, either sent, refused with a line, or one of the kinds where an empty value and a missing key mean the same to the server. */
    @Test fun everyCreateFormInTheAppIsAudited() {
        val pages = mapOf(
            "labels" to InboxSpecs.tagPage, "label groups" to InboxSpecs.groupPage, "custom fields" to InboxSpecs.fieldPage("ticket"), "SLA policies" to InboxSpecs.slaPage,
            "brands" to ChannelSpecs.brandPage, "widgets" to ChannelSpecs.widgetPage, "bots" to AgentSpecs.botPage, "websites" to AgentSpecs.websitePage, "snippets" to AgentSpecs.snippetPage,
            "procedures" to AgentSpecs.procedurePage, "tools" to AgentSpecs.toolPage, "tests" to AgentSpecs.testPage,
        )
        val seen = mutableListOf<String>()
        for ((name, page) in pages) for (spec in page.create) {
            val default = spec.createDefault ?: continue
            if (spec.isEmpty(default)) continue
            val empty: FieldValue = when (default) {
                is FieldValue.Multi -> FieldValue.Multi(emptyList())
                is FieldValue.Records -> FieldValue.Records(emptyList())
                is FieldValue.Pick -> FieldValue.Pick(null)
                is FieldValue.Whole -> FieldValue.Whole(null)
                is FieldValue.Obj -> FieldValue.Obj(JsonObject(emptyMap()))
                else -> continue // a switch is always sent as drawn
            }
            val diff = SpecDiff.create(one(spec), mapOf(spec.key to empty))
            val sent = spec.key.substringBefore('.') in diff.body.keys
            val kind = if (sent) "sent" else if (!diff.ok) "refused" else "left out"
            seen += "$name.${spec.key}: $kind"
            // Only a null of a pick, a whole number or an object is "the same as missing" to the server: for those the form offers no empty choice.
            val sameAsMissing = empty is FieldValue.Pick || empty is FieldValue.Whole || empty is FieldValue.Obj
            assertTrue("$name.${spec.key} would be turned into its default by the server: ${seen.last()}", sent || !diff.ok || sameAsMissing)
        }
        assertTrue("the audit saw the procedure's channels", seen.any { it == "procedures.channels: sent" })
    }
}
