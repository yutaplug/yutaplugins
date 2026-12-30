package com.github.yutaplug.fixes.notificationtext

import org.json.JSONException
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PushSummaryTest {
    private fun summary(message: String?, vararg more: Pair<String, String>): String? {
        val push = HashMap<String, String>()
        if (message != null) push["message"] = message
        for ((key, value) in more) push[key] = value
        return PushSummary(push, { kind, _ -> if (kind == "#") "general" else null }).build()
    }

    @Test
    fun embed() {
        val text = summary(
            """{"embeds":[{"type":"rich","author":{"name":"Now playing"},"title":null,
            "description":"**[Song](https://last.fm/a_(b)) **\nBy *Some_Artist_Name*\n\n-# 5 plays",
            "fields":[{"name":"Album","value":"`Best of`"},{"name":"\u200b","value":"__more__"}],"footer":{"text":"no"}}]}""",
        )
        assertTrue(text, text!!.startsWith("Now playing\nSong"))
        assertTrue(text, text.endsWith("\nBy Some_Artist_Name\n5 plays\nAlbum: Best of\nmore"))
    }

    @Test
    fun tags() {
        val text = summary(
            """{"mentions":[{"id":"852892297661906993","username":"a","global_name":"Ann"}],"embeds":[{"description":
            "<@852892297661906993> <@!852892297661906994> <#852892297661906993> <@&852892297661906993> <:hi:852892297661906993> </play song:852892297661906993> ||secret||"}]}""",
        )
        assertEquals("@Ann @someone #general @role :hi: /play song (spoiler)", text)
    }

    @Test
    fun components() {
        assertEquals(
            "Title\nInside\nMore",
            summary(
                """{"components":[{"type":17,"components":[{"type":10,"content":"## Title"},{"type":9,"components":
                [{"type":10,"content":"Inside"}],"accessory":{"type":11}}]},{"type":24,"items":[{"label":"More"}]}]}""",
            ),
        )
        assertEquals("Sent media", summary("""{"components":[{"type":17,"components":[{"type":12,"items":[{}]}]}]}"""))
    }

    @Test
    fun autoMod() {
        val fields = """"fields":[{"name":"rule_name","value":"No aliens"},{"name":"decision_id","value":"22a2"},
            {"name":"decision_outcome","value":"blocked"}]"""
        assertEquals(
            "AutoMod blocked a message (No aliens): can i say alien",
            summary("""{"embeds":[{"type":"auto_moderation_message","description":"can i say **alien**",$fields}]}"""),
        )
        assertEquals("AutoMod alert (No aliens)", summary("""{"embeds":[{$fields}]}""", "message_type_" to "24"))
        assertEquals(
            "AutoMod: possible raid",
            summary(
                """{"embeds":[{"type":"auto_moderation_notification","fields":[{"name":"notification_type","value":"raid"},
                {"name":"raid_type","value":"JOIN_RAID"}]}]}""",
            ),
        )
        assertEquals("AutoMod alert", summary(null, "message_type_" to "24"))
    }

    @Test
    fun others() {
        assertEquals("Poll: Which?", summary(null, "poll_question" to "Which?"))
        assertEquals("Sent a sticker: Wave", summary("""{"sticker_items":[{"id":"1","name":"Wave"}]}"""))
        assertEquals("Sent 3 images", summary(null, "image_count" to "3"))
        assertEquals("Sent an image", summary("""{"embeds":[{"type":"image","image":{"url":"x"}}]}"""))
    }

    @Test
    fun polls() {
        val poll = """{"poll":{"question":{"text":"Which?"}}}"""
        assertEquals("Poll: Which?", summary(poll))
        assertEquals("Poll: Which?", summary(poll, "poll_question" to ""))
        assertEquals("Sent a poll", summary("""{"poll":{"question":{}}}"""))
        assertEquals("Sent a poll", summary(poll, "is_spoiler_channel" to "true"))
    }

    @Test
    fun pollResults() {
        fun result(vararg fields: Pair<String, String>) = summary(
            """{"embeds":[{"type":"poll_result","fields":[${
                fields.joinToString(",") { """{"name":"${it.first}","value":"${it.second}","inline":false}""" }
            }]}]}""",
        )
        val question = "poll_question_text" to "aliens?"
        assertEquals(
            "Poll ended: aliens?\nWinner: ofc (100 of 101 votes)",
            result(question, "victor_answer_votes" to "100", "total_votes" to "101", "victor_answer_text" to "ofc"),
        )
        assertEquals("Poll ended: aliens?\nNo single winner (2 votes)", result(question, "victor_answer_votes" to "1", "total_votes" to "2"))
        assertEquals("Poll ended: aliens?\nNo votes", result(question, "victor_answer_votes" to "0", "total_votes" to "0"))
        assertEquals("Poll ended", summary(null, "message_type_" to "46"))
    }

    @Test
    fun pollResultsNotInThePush() {
        fun fields(vararg fields: Pair<String, String>) =
            """{"fields":[${fields.joinToString(",") { """{"name":"${it.first}","value":"${it.second}"}""" }}]}"""
        val question = "poll_question_text" to "Is it?"
        fun build(embed: String, result: () -> JSONObject?) =
            PushSummary(mapOf("message_type_" to "46", "message" to """{"embeds":[$embed]}"""), { _, _ -> null }, result).build()

        val whole = fields(question, "victor_answer_votes" to "3", "total_votes" to "6", "victor_answer_text" to "No.")
        assertEquals("Poll ended: Is it?\nWinner: No. (3 of 6 votes)", build(fields(question)) { JSONObject(whole) })
        assertEquals("Poll ended: Is it?", build(fields(question)) { null })
        assertEquals("Poll ended: Is it?", build(fields(question)) { throw JSONException("not a list") })
        // Never asked for when the push has it.
        assertEquals("Poll ended: Is it?\nWinner: No. (3 of 6 votes)", build(whole) { throw AssertionError() })
    }

    @Test
    fun nothing() {
        assertEquals("New message", summary(null))
        assertEquals("New message", summary("not json"))
        assertEquals("New message", summary("""{"embeds":[{}],"components":[]}"""))
        assertEquals("Forwarded a message", summary(null, "message_reference_type" to "1"))
        assertEquals("Sent a voice message", summary(null, "message_flags" to "8192"))
    }

    @Test
    fun spoilerChannel() {
        val spoiler = "is_spoiler_channel" to "true"
        assertEquals("New message", summary("""{"embeds":[{"title":"Hidden"}]}""", spoiler))
        assertEquals("New message", summary(null, spoiler, "attachment_text_variant" to "2", "image_count" to "3"))
        assertEquals("Sent an image", summary(null, spoiler, "attachment_text_variant" to "1"))
    }

    @Test
    fun long() {
        val text = summary("""{"embeds":[{"title":"T","description":"${"a".repeat(4000)}"},{"title":"Next"}]}""")!!
        assertEquals(601, text.length)
    }
}
