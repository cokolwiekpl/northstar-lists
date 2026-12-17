package pl.northstar.lists.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MergeTest {
    private fun item(
        text: String = "Milk",
        textAt: Long = 100,
        checked: Boolean = false,
        checkedAt: Long = 100,
        position: Double = 1.0,
        positionAt: Long = 100,
        deleted: Boolean = false,
        deletedAt: Long = 0,
        dirty: Boolean = false,
    ) = ItemEntity("i1", "l1", text, textAt, checked, checkedAt, position, positionAt, deleted, deletedAt, dirty)

    @Test
    fun `a new row from the server is taken as is`() {
        assertEquals(item(), mergeItem(null, item()))
    }

    @Test
    fun `a row without local changes takes the server state`() {
        val server = item(text = "2% milk", textAt = 200, checked = true, checkedAt = 300)
        assertEquals(server, mergeItem(item(), server))
    }

    @Test
    fun `a local change made during sync is kept and waits to be sent`() {
        val local = item(checked = true, checkedAt = 500, dirty = true)
        val server = item(text = "2% milk", textAt = 200)
        val merged = mergeItem(local, server)
        assertEquals("2% milk", merged.text)
        assertTrue(merged.checked)
        assertEquals(500, merged.checkedAt)
        assertTrue(merged.dirty)
    }

    @Test
    fun `an older local change loses and the row stops waiting to be sent`() {
        val local = item(text = "Old", textAt = 150, dirty = true)
        val server = item(text = "New", textAt = 200)
        val merged = mergeItem(local, server)
        assertEquals("New", merged.text)
        assertFalse(merged.dirty)
    }

    @Test
    fun `the server wins on equal timestamps`() {
        val local = item(text = "Local", textAt = 200, dirty = true)
        val server = item(text = "Server", textAt = 200)
        assertEquals("Server", mergeItem(local, server).text)
    }

    @Test
    fun `a list merges field by field`() {
        val local = ListEntity("l1", "Groceries", 100, 5.0, 400, dirty = true)
        val server = ListEntity("l1", "Shop", 300, 1.0, 100)
        val merged = mergeList(local, server)
        assertEquals("Shop", merged.name)
        assertEquals(5.0, merged.position, 0.0)
        assertTrue(merged.dirty)
    }

    @Test
    fun `a timestamp always grows`() {
        assertEquals(1000, stamp(previous = 500, now = 1000))
        assertEquals(1001, stamp(previous = 1000, now = 900))
    }

    @Test
    fun `a dropped position lies between its neighbours`() {
        assertEquals(1.5, positionBetween(1.0, 2.0, current = 5.0), 0.0)
        assertEquals(0.0, positionBetween(null, 1.0, current = 5.0), 0.0)
        assertEquals(4.0, positionBetween(3.0, null, current = 1.0), 0.0)
    }

    @Test
    fun `dropping in the same place keeps the position`() {
        assertEquals(1.5, positionBetween(1.0, 2.0, current = 1.5), 0.0)
        assertEquals(0.5, positionBetween(null, 1.0, current = 0.5), 0.0)
        assertEquals(7.0, positionBetween(3.0, null, current = 7.0), 0.0)
        assertEquals(7.0, positionBetween(null, null, current = 7.0), 0.0)
    }
}
