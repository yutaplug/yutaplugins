package com.github.yutaplug.fixes.messagemenu

import org.junit.Assert.assertEquals
import org.junit.Test

class MenuOrderTest {
    @Test
    fun anUntouchedMenuKeepsItsOrder() {
        val shown = listOf("reply", "copy", "pin")
        assertEquals(shown, MenuOrder.merge(emptyList(), shown))
        assertEquals(listOf(0, 1, 2), MenuOrder.sort(shown, shown))
    }

    @Test
    fun aNewRowGoesUnderTheRowAboveIt() {
        assertEquals(
            listOf("pin", "reply", "forward", "copy"),
            MenuOrder.merge(listOf("pin", "reply", "copy"), listOf("reply", "forward", "copy", "pin")),
        )
        assertEquals(listOf("new", "pin", "reply"), MenuOrder.merge(listOf("pin", "reply"), listOf("new", "reply", "pin")))
        assertEquals(listOf("pin", "a", "b", "reply"), MenuOrder.merge(listOf("pin", "reply"), listOf("pin", "a", "b")))
    }

    @Test
    fun aNewRowDoesNotFollowAHiddenRow() {
        val saved = listOf("edit", "copy", "pin", "reply")
        val shown = listOf("edit", "reply", "forward", "copy", "pin")
        assertEquals(listOf("edit", "forward", "copy", "pin", "reply"), MenuOrder.merge(saved, shown) { it != "reply" })
    }

    @Test
    fun rowsThatAreNotShownKeepTheirPlace() {
        assertEquals(listOf("pin", "edit", "reply"), MenuOrder.merge(listOf("pin", "edit", "reply"), listOf("reply", "pin")))
    }

    @Test
    fun rowsAreSortedByTheOrder() {
        assertEquals(listOf(2, 0, 1), MenuOrder.sort(listOf("reply", "copy", "pin"), listOf("pin", "edit", "reply", "copy")))
    }

    @Test
    fun rowsWithoutAKeyFollowTheRowAboveAndEqualKeysKeepTheirOrder() {
        assertEquals(listOf(3, 0, 1, 2), MenuOrder.sort(listOf("reply", null, "copy", "pin"), listOf("pin", "reply", "copy")))
        assertEquals(listOf(0, 2, 3, 1), MenuOrder.sort(listOf(null, "pin", "link", "link"), listOf("link", "pin")))
    }

    @Test
    fun rowsInTheirUsualOrderStayOnTheirCards() {
        assertEquals(emptyList<Int>(), MenuOrder.cardsOf(emptyList()))
        assertEquals(listOf(0, 0, 1, 2, 3), MenuOrder.cardsOf(listOf(0, 0, 1, 2, 3)))
    }

    @Test
    fun aMovedRowGoesOnTheCardItWasPutIn() {
        assertEquals(listOf(0, 0, 0, 1, 1), MenuOrder.cardsOf(listOf(0, 2, 0, 1, 1)))
        assertEquals(listOf(0, 0, 0, 1), MenuOrder.cardsOf(listOf(1, 0, 0, 1)))
        assertEquals(listOf(0, 0, 1, 1, 1, 2), MenuOrder.cardsOf(listOf(0, 0, 1, 1, 0, 2)))
    }

    @Test
    fun placesPutUnknownRowsLastOnTheirCardAndShowMoreUnderAll() {
        val places = CardPlaces(listOf(listOf("reply"), listOf("copy", "pin"), listOf("delete")), others = 1)
        val rows = listOf(MenuRows.SHOW_MORE, "delete", "text:New", "pin", "copy", "reply")
        assertEquals(listOf("reply", "copy", "pin", "text:New", "delete", MenuRows.SHOW_MORE), rows.sortedBy { places.placeOf(it) })
        assertEquals(listOf(0, 1, 1, 1, 2, 3), rows.map { places.cardOf(it) }.sorted())
    }

    @Test
    fun cardsDoNotDependOnWhichRowsAreShown() {
        val order = listOf("read", "link", "divider:0", "mute", "divider:1", "threads", "pin", "lock")
        val places = { key: String -> if (key == "lock") 1 else 0 }
        val cards = MenuOrder.numberCards(order, places)
        assertEquals(cards["read"], cards["link"])
        assertEquals(cards["threads"], cards["pin"])
        assertEquals(4, HashSet(cards.values).size)
        assertEquals(setOf("read", "link", "mute", "threads", "pin", "lock"), cards.keys)
    }

    @Test
    fun aNewRowIsOnTheCardOfTheRowAboveIt() {
        val order = MenuOrder.merge(listOf("read", "divider:0", "mute"), listOf("read", "new", "mute"))
        assertEquals(listOf("read", "new", "divider:0", "mute"), order)
    }

    @Test
    fun dividersNeedRowsOnBothSides() {
        val rows = listOf("divider:0", "a", "divider:1", "divider:2", "b", "divider:3", "c", "divider:4")
        val places = { key: String -> if (key == "c") 1 else 0 }
        assertEquals(listOf("a", "divider:2", "b", "c"), MenuOrder.withoutSpareDividers(rows, places))
    }
}
