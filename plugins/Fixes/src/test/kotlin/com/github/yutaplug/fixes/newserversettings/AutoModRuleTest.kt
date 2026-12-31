package com.github.yutaplug.fixes.newserversettings

import com.github.yutaplug.fixes.newserversettings.automod.AutoModAction
import com.github.yutaplug.fixes.newserversettings.automod.AutoModKind
import com.github.yutaplug.fixes.newserversettings.automod.AutoModRule
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoModRuleTest {
    private val saved =
        """{"id":"5","guild_id":"1","creator_id":"2","name":"Words","event_type":1,"trigger_type":1,"enabled":true,
        "trigger_metadata":{"keyword_filter":["cat*","dog"],"regex_patterns":["a{1,2}"],"allow_list":["catch"],"future":7},
        "actions":[{"type":1,"metadata":{"custom_message":"no"}},{"type":2,"metadata":{"channel_id":"99"}},{"type":9,"metadata":{"x":1}}],
        "exempt_roles":["10"],"exempt_channels":["11","99"]}"""

    private fun rule() = AutoModRule.read(JSONObject(saved))

    @Test
    fun readsAndKeepsWhatItDoesntKnow() {
        val rule = rule()
        assertEquals(AutoModKind.OWN_WORDS, rule.kind)
        assertEquals("no", rule.customMessage)
        assertEquals(99L, rule.alertChannel)
        val json = rule.toJson()
        assertEquals(7, json.getJSONObject("trigger_metadata").getInt("future"))
        assertEquals(9, json.getJSONArray("actions").getJSONObject(2).getInt("type"))
        assertEquals("10", json.getJSONArray("exempt_roles").getString(0))
        assertFalse(json.has("id"))
    }

    @Test
    fun suggestedRulesDontExistYet() {
        assertTrue(rule().copy().exists)
        val suggested = AutoModRule.read(JSONObject(saved).put("id", "1030554520465440818")).copy()
        assertFalse(suggested.exists)
        assertEquals(1030554520465440818L, suggested.id)
        assertFalse(AutoModRule.new(AutoModKind.SPAM, 0, false).exists)
    }

    @Test
    fun copiesDontShareAnything() {
        val rule = rule()
        val copy = rule.copy()
        assertEquals(rule.id, copy.id)
        assertEquals(rule.toJson().toString(), copy.toJson().toString())
        copy.customMessage = ""
        copy.exemptRoles.clear()
        assertEquals("no", rule.customMessage)
        assertEquals(1, rule.exemptRoles.size)
        assertFalse(copy.toJson().getJSONArray("actions").getJSONObject(0).getJSONObject("metadata").has("custom_message"))
    }

    @Test
    fun wordsAreSplitSortedAndKeptOnce() {
        assertEquals(listOf("*cat", "dog", "happy puppy"), AutoModRule.wordsIn("dog, happy   puppy,\n*cat,,dog\r\n "))
        assertEquals(emptyList<String>(), AutoModRule.wordsIn(" , \n"))
        assertEquals(listOf("b{1,3}", "a"), AutoModRule.patternsIn("b{1,3}\n\na\nb{1,3}"))
    }

    @Test
    fun newRulesStartLikeTheWebClients() {
        val mentions = AutoModRule.new(AutoModKind.MENTIONS, 0, community = true)
        val settings = mentions.toJson().getJSONObject("trigger_metadata")
        assertEquals(20, settings.getInt("mention_total_limit"))
        assertTrue(settings.getBoolean("mention_raid_protection_enabled"))
        assertNull(mentions.problem())
        val profiles = AutoModRule.new(AutoModKind.PROFILES, 0, community = true)
        assertEquals(2, profiles.toJson().getInt("event_type"))
        assertEquals(listOf(AutoModAction.QUARANTINE), profiles.actions.keys.toList())
        assertEquals("Block Custom Words 3", AutoModRule.new(AutoModKind.OWN_WORDS, 2, community = false).name)
        assertFalse(AutoModRule.new(AutoModKind.SPAM, 0, community = false).toJson().has("trigger_metadata"))
    }

    @Test
    fun problems() {
        val rule = AutoModRule.new(AutoModKind.OWN_WORDS, 0, community = false)
        assertNotNull(rule.problem())
        rule.words = listOf("a".repeat(61))
        assertNotNull(rule.problem())
        rule.words = listOf("a".repeat(60))
        assertNull(rule.problem())
        rule.actions.clear()
        assertNotNull(rule.problem())
        rule.timeoutSeconds = 60
        assertNull(rule.problem())
        rule.name = " "
        assertNotNull(rule.problem())
        val lists = AutoModRule.new(AutoModKind.WORD_LISTS, 0, community = false)
        assertNotNull(lists.problem())
        lists.presets.add(1)
        assertNull(lists.problem())
    }

    @Test
    fun alertsLeaveTheirChannelOut() {
        val rule = AutoModRule.new(AutoModKind.SPAM, 0, community = false)
        rule.alertIn(42L)
        assertTrue(42L in rule.exemptChannels)
        val profiles = AutoModRule.new(AutoModKind.PROFILES, 0, community = true)
        profiles.alertIn(42L)
        assertTrue(profiles.exemptChannels.isEmpty())
    }
}
