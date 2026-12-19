package pl.northstar.lists.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HistoryTest {
    private val day = 24L * 60 * 60 * 1000
    private val now = 1_000 * day

    private fun word(
        text: String,
        count: Int = 1,
        daysAgo: Long = 0,
        textAt: Long = 100,
        deleted: Boolean = false,
        deletedAt: Long = 0,
        dirty: Boolean = false,
    ) = HistoryEntity(text.lowercase(), text, textAt, count, now - daysAgo * day, now - daysAgo * day, deleted, deletedAt, dirty)

    private fun suggestions(input: String, vararg history: HistoryEntity, waiting: Set<String> = emptySet()) =
        suggest(input, history.toList(), waiting, now)

    @Test
    fun `nothing is suggested for an empty field`() {
        assertEquals(emptyList<String>(), suggestions("  ", word("Milk")))
    }

    @Test
    fun `words containing the typed text are suggested, those starting with it first`() {
        assertEquals(
            listOf("Milk", "Oat milk"),
            suggestions("mi", word("Oat milk", count = 9), word("Milk"), word("Bread")),
        )
    }

    @Test
    fun `a word used often comes before one used once`() {
        assertEquals(listOf("Milk", "Mint"), suggestions("mi", word("Mint"), word("Milk", count = 5)))
    }

    @Test
    fun `a recent word comes before an equally frequent old one`() {
        assertEquals(
            listOf("Milk", "Mint"),
            suggestions("mi", word("Mint", count = 3, daysAgo = 200), word("Milk", count = 3, daysAgo = 2)),
        )
    }

    @Test
    fun `a frequent word keeps its lead over a new one for a few months`() {
        val frequent = word("Milk", count = 8, daysAgo = 120)
        val fresh = word("Mint", count = 1)
        assertEquals(listOf("Milk", "Mint"), suggestions("mi", fresh, frequent))
        assertEquals(listOf("Mint", "Milk"), suggestions("mi", fresh, frequent.copy(lastAt = now - 300 * day)))
    }

    @Test
    fun `the typed word itself, waiting items and deleted words are left out`() {
        assertEquals(
            listOf("Milk 2%"),
            suggestions(
                "milk",
                word("Milk"),
                word("Milk 2%"),
                word("Oat milk"),
                word("Soy milk", deleted = true),
                waiting = setOf("oat milk"),
            ),
        )
    }

    @Test
    fun `at most eight words are suggested`() {
        val many = (1..20).map { word("Milk $it") }.toTypedArray()
        assertEquals(8, suggestions("milk", *many).size)
    }

    @Test
    fun `words differing only in case or spaces are the same word`() {
        assertEquals(historyKey("Żurek"), historyKey("  żUREK "))
    }

    @Test
    fun `a history row without local changes takes the server state`() {
        val server = word("Milk", count = 7)
        assertEquals(server, mergeHistory(word("Mlik"), server))
        assertEquals(server, mergeHistory(null, server))
    }

    @Test
    fun `a local correction made during sync is kept and the counters come from the server`() {
        val local = word("Milk", textAt = 500, dirty = true)
        val server = word("Mlik", count = 7, textAt = 100)
        val merged = mergeHistory(local, server)
        assertEquals("Milk", merged.text)
        assertEquals(7, merged.count)
        assertTrue(merged.dirty)
    }

    @Test
    fun `a row the server refuses is dropped`() {
        val local = word("Milk", dirty = true)
        val merged = mergeHistory(local, local.copy(deleted = true, deletedAt = 900, dirty = false))
        assertTrue(merged.deleted)
        assertFalse(merged.dirty)
    }

    @Test
    fun `a word used once is due after a month and a repeated one after a year`() {
        assertEquals(30, daysUntilForgotten(word("Milk"), now))
        assertEquals(5, daysUntilForgotten(word("Milk", daysAgo = 25), now))
        assertEquals(0, daysUntilForgotten(word("Milk", daysAgo = 30), now))
        assertEquals(-3, daysUntilForgotten(word("Milk", daysAgo = 33), now))
        assertEquals(335, daysUntilForgotten(word("Milk", count = 2, daysAgo = 30), now))
    }

    @Test
    fun `part of a day left counts as a whole day and part of a day past as none`() {
        val row = word("Milk", daysAgo = 29)
        assertEquals(1, daysUntilForgotten(row, now + day / 2))
        assertEquals(29, daysSinceUse(row, now + day / 2))
    }
}
