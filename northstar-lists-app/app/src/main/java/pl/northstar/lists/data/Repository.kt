package pl.northstar.lists.data

import androidx.room.withTransaction
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.util.UUID

/**
 * Reads and changes lists. Changes go to the local database right away (in call order)
 * and then to the server in the background, so the UI never waits for the network.
 */
class Repository(
    private val db: AppDatabase,
    private val sync: SyncManager,
    scope: CoroutineScope,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val dao = db.dao()
    private val writes = Channel<suspend ListsDao.(now: Long) -> Unit>(Channel.UNLIMITED)

    init {
        scope.launch {
            for (change in writes) {
                runCatching { db.withTransaction { dao.change(clock()) } }
                sync.requestSync()
            }
        }
    }

    val lists: Flow<List<ListEntity>> = dao.observeLists()
    val history: Flow<List<HistoryEntity>> = dao.observeHistory()

    /** The keys of the words that are on some list right now. */
    val listedKeys: Flow<Set<String>> = dao.observeListedTexts().map { texts -> texts.mapTo(HashSet(), ::historyKey) }
    val dirtyCount: Flow<Int> = dao.observeDirtyCount()

    fun observeList(id: String): Flow<ListEntity?> = dao.observeList(id)
    fun observeItems(listId: String): Flow<List<ItemEntity>> = dao.observeItems(listId)

    private fun write(block: suspend ListsDao.(now: Long) -> Unit) {
        writes.trySend(block)
    }

    // ---------- lists ----------

    /** A new list goes to the end. */
    fun createList(name: String) = write { now ->
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return@write
        upsertList(
            ListEntity(
                id = UUID.randomUUID().toString(),
                name = trimmed,
                nameAt = now,
                position = (maxListPosition() ?: 0.0) + 1.0,
                positionAt = now,
                dirty = true,
            ),
        )
    }

    fun renameList(id: String, name: String) = write { now ->
        val trimmed = name.trim()
        val list = list(id) ?: return@write
        if (trimmed.isEmpty() || trimmed == list.name) return@write
        upsertList(list.copy(name = trimmed, nameAt = stamp(list.nameAt, now), dirty = true))
    }

    fun moveList(id: String, position: Double) = write { now ->
        val list = list(id) ?: return@write
        upsertList(list.copy(position = position, positionAt = stamp(list.positionAt, now), dirty = true))
    }

    fun deleteList(id: String) = write { now ->
        val list = list(id) ?: return@write
        upsertList(list.copy(deleted = true, deletedAt = stamp(list.deletedAt, now), dirty = true))
    }

    // ---------- items ----------

    /**
     * Adds an item to the top of the list. If the list already has such an item (ignoring case),
     * that item moves back to the top, unchecked, instead of being duplicated.
     */
    fun addItem(listId: String, text: String) = write { now ->
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return@write
        val top = (minItemPosition(listId) ?: 1.0) - 1.0
        val existing = items(listId).firstOrNull { it.text.equals(trimmed, ignoreCase = true) }
        if (existing != null) {
            upsertItem(
                existing.copy(
                    checked = false,
                    checkedAt = if (existing.checked) stamp(existing.checkedAt, now) else existing.checkedAt,
                    position = top,
                    positionAt = stamp(existing.positionAt, now),
                    dirty = true,
                ),
            )
            remember(existing.text, now)
        } else {
            upsertItem(
                ItemEntity(
                    id = UUID.randomUUID().toString(),
                    listId = listId,
                    text = trimmed,
                    textAt = now,
                    checkedAt = now,
                    position = top,
                    positionAt = now,
                    dirty = true,
                ),
            )
            remember(trimmed, now)
        }
    }

    fun editItem(id: String, text: String) = write { now ->
        val trimmed = text.trim()
        val item = item(id) ?: return@write
        if (trimmed.isEmpty() || trimmed == item.text) return@write
        upsertItem(item.copy(text = trimmed, textAt = stamp(item.textAt, now), dirty = true))
        remember(trimmed, now)
    }

    fun setChecked(id: String, checked: Boolean) = write { now ->
        val item = item(id) ?: return@write
        if (item.checked == checked) return@write
        upsertItem(item.copy(checked = checked, checkedAt = stamp(item.checkedAt, now), dirty = true))
    }

    fun moveItem(id: String, position: Double) = write { now ->
        val item = item(id) ?: return@write
        upsertItem(item.copy(position = position, positionAt = stamp(item.positionAt, now), dirty = true))
    }

    fun deleteItem(id: String) = write { now ->
        val item = item(id) ?: return@write
        upsertItem(item.copy(deleted = true, deletedAt = stamp(item.deletedAt, now), dirty = true))
    }

    fun deleteChecked(listId: String) = write { now ->
        for (item in items(listId)) {
            if (item.checked) upsertItem(item.copy(deleted = true, deletedAt = stamp(item.deletedAt, now), dirty = true))
        }
    }

    /** Checks or unchecks every item; the ones already in that state are left alone, so they are not sent again. */
    fun setAllChecked(listId: String, checked: Boolean) = write { now ->
        for (item in items(listId)) {
            if (item.checked != checked) {
                upsertItem(item.copy(checked = checked, checkedAt = stamp(item.checkedAt, now), dirty = true))
            }
        }
    }

    // ---------- suggestion history ----------

    /**
     * Makes sure a word just entered is in the suggestion history, so it is suggested right away,
     * also offline. Counting the use is left to the server, which sees the item itself.
     */
    private suspend fun ListsDao.remember(text: String, now: Long) {
        val key = historyKey(text)
        val rows = history().filter { historyKey(it.text) == key }
        if (rows.any { !it.deleted }) return
        val old = rows.maxByOrNull { it.deletedAt }
        upsertHistory(
            if (old == null) {
                HistoryEntity(
                    id = UUID.randomUUID().toString(),
                    text = text,
                    textAt = now,
                    count = 1,
                    firstAt = now,
                    lastAt = now,
                    dirty = true,
                )
            } else {
                old.copy(
                    text = text,
                    textAt = stamp(old.textAt, now),
                    count = 1,
                    firstAt = now,
                    lastAt = now,
                    deleted = false,
                    deletedAt = stamp(old.deletedAt, now),
                    dirty = true,
                )
            },
        )
    }

    /**
     * Corrects a word in the history. If the corrected word is already there, the two become one:
     * the server adds their uses up the same way. Items on lists are not touched.
     */
    fun editHistory(id: String, text: String) = write { now ->
        val trimmed = text.trim()
        val row = historyRow(id) ?: return@write
        if (trimmed.isEmpty() || trimmed == row.text) return@write
        val key = historyKey(trimmed)
        var merged = row
        for (other in history()) {
            if (other.id == id || other.deleted || historyKey(other.text) != key) continue
            merged = merged.copy(
                count = merged.count + other.count,
                firstAt = minOf(merged.firstAt, other.firstAt),
                lastAt = maxOf(merged.lastAt, other.lastAt),
            )
            upsertHistory(other.copy(deleted = true, deletedAt = stamp(other.deletedAt, now), dirty = true))
        }
        upsertHistory(merged.copy(text = trimmed, textAt = stamp(row.textAt, now), dirty = true))
    }

    fun deleteHistory(id: String) = write { now ->
        val row = historyRow(id) ?: return@write
        if (row.deleted) return@write
        upsertHistory(row.copy(deleted = true, deletedAt = stamp(row.deletedAt, now), dirty = true))
    }

    /** Stops suggesting a word; it comes back only when it is entered again. */
    fun forgetWord(text: String) = write { now ->
        val key = historyKey(text)
        for (row in history()) {
            if (row.deleted || historyKey(row.text) != key) continue
            upsertHistory(row.copy(deleted = true, deletedAt = stamp(row.deletedAt, now), dirty = true))
        }
    }

    fun clearHistory() = write { now -> deleteAllHistory(now) }
}
