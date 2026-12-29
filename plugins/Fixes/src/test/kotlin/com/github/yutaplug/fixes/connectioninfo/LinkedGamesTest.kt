package com.github.yutaplug.fixes.connectioninfo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LinkedGamesTest {
    private fun identity(app: String, profile: String) =
        """{"application_id":"$app","provider_issued_user_id":"u1","profile":$profile}"""

    private fun read(vararg identities: String) = LinkedGames.read("""{"identities":[${identities.joinToString(",")}]}""")

    @Test
    fun `a visible Riot account is read`() {
        val games = read(identity("1443033465766281327", """{"username":"Name#1234","connection_visible":true}"""))
        assertEquals(1, games.size)
        assertEquals("riotgames", games[0].type)
        assertEquals("Name#1234", games[0].name)
        assertEquals("u1", games[0].id)
    }

    @Test
    fun `hidden, nameless and other apps' accounts are left out`() {
        val games = read(
            identity("1443033465766281327", """{"username":"Name","connection_visible":false}"""),
            identity("1356665549089800303", """{"username":null,"connection_visible":true}"""),
            identity("1356665549089800303", "null"),
            identity("1443350165678198935", """{"username":"Name","connection_visible":true}"""),
        )
        assertTrue(games.isEmpty())
        assertTrue(LinkedGames.read("{}").isEmpty())
    }

    @Test
    fun `old connections of the same company give way`() {
        val riot = listOf(LinkedGame("riotgames", "u1", "Name"))
        assertTrue(LinkedGames.replaces(riot, "riotgames"))
        assertTrue(LinkedGames.replaces(riot, "leagueoflegends"))
        assertFalse(LinkedGames.replaces(riot, "battlenet"))
        assertFalse(LinkedGames.replaces(emptyList(), "riotgames"))
    }
}
