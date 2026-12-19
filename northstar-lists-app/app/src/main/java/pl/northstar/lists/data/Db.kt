package pl.northstar.lists.data

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Upsert
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

@Dao
interface ListsDao {
    @Query("SELECT * FROM lists WHERE deleted = 0 ORDER BY position, id")
    fun observeLists(): Flow<List<ListEntity>>

    @Query("SELECT * FROM lists WHERE id = :id")
    fun observeList(id: String): Flow<ListEntity?>

    @Query("SELECT * FROM lists WHERE id = :id")
    suspend fun list(id: String): ListEntity?

    @Query("SELECT * FROM lists WHERE dirty = 1")
    suspend fun dirtyLists(): List<ListEntity>

    @Query("SELECT MAX(position) FROM lists WHERE deleted = 0")
    suspend fun maxListPosition(): Double?

    @Upsert
    suspend fun upsertList(list: ListEntity)

    @Query("UPDATE lists SET dirty = 1")
    suspend fun markAllListsDirty()

    @Query("DELETE FROM lists")
    suspend fun clearLists()

    @Query("SELECT * FROM items WHERE listId = :listId AND deleted = 0 ORDER BY position, id")
    fun observeItems(listId: String): Flow<List<ItemEntity>>

    @Query("SELECT * FROM items WHERE listId = :listId AND deleted = 0")
    suspend fun items(listId: String): List<ItemEntity>

    @Query("SELECT * FROM items WHERE id = :id")
    suspend fun item(id: String): ItemEntity?

    @Query("SELECT * FROM items WHERE dirty = 1")
    suspend fun dirtyItems(): List<ItemEntity>

    @Query("SELECT MIN(position) FROM items WHERE listId = :listId AND deleted = 0")
    suspend fun minItemPosition(listId: String): Double?

    @Upsert
    suspend fun upsertItem(item: ItemEntity)

    @Query("UPDATE items SET dirty = 1")
    suspend fun markAllItemsDirty()

    @Query("DELETE FROM items")
    suspend fun clearItems()

    /** The words suggested while typing. */
    @Query("SELECT * FROM history WHERE deleted = 0")
    fun observeHistory(): Flow<List<HistoryEntity>>

    /** The texts of every item that is on a list right now; a word among them is never forgotten. */
    @Query(
        "SELECT DISTINCT items.text FROM items JOIN lists ON lists.id = items.listId " +
            "WHERE items.deleted = 0 AND lists.deleted = 0",
    )
    fun observeListedTexts(): Flow<List<String>>

    @Query("SELECT * FROM history")
    suspend fun history(): List<HistoryEntity>

    @Query("SELECT * FROM history WHERE id = :id")
    suspend fun historyRow(id: String): HistoryEntity?

    /** Capped so that one request stays within the server's row limit; the rest goes in the next round. */
    @Query("SELECT * FROM history WHERE dirty = 1 LIMIT 4000")
    suspend fun dirtyHistory(): List<HistoryEntity>

    @Upsert
    suspend fun upsertHistory(row: HistoryEntity)

    @Query("UPDATE history SET deleted = 1, deletedAt = MAX(:now, deletedAt + 1), dirty = 1 WHERE deleted = 0")
    suspend fun deleteAllHistory(now: Long)

    @Query("UPDATE history SET dirty = 1")
    suspend fun markAllHistoryDirty()

    /** A deleted word the server knows about has no further use here; if it comes back, the server sends it again. */
    @Query("DELETE FROM history WHERE deleted = 1 AND dirty = 0")
    suspend fun dropDeletedHistory()

    @Query("DELETE FROM history")
    suspend fun clearHistory()

    @Query(DIRTY_COUNT)
    fun observeDirtyCount(): Flow<Int>

    @Query(DIRTY_COUNT)
    suspend fun dirtyCount(): Int
}

private const val DIRTY_COUNT =
    "SELECT (SELECT COUNT(*) FROM lists WHERE dirty = 1) + (SELECT COUNT(*) FROM items WHERE dirty = 1) + " +
        "(SELECT COUNT(*) FROM history WHERE dirty = 1)"

@Database(entities = [ListEntity::class, ItemEntity::class, HistoryEntity::class], version = 2, exportSchema = false)
abstract class AppDatabase : RoomDatabase() {
    abstract fun dao(): ListsDao
}

/**
 * Adds the suggestion history. Until now suggestions were read straight from the items, so the
 * table starts with the words found there. They are marked unsent: the server either adopts them
 * or answers with the row it already has for the same word.
 */
val MIGRATION_1_2 = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `history` (`id` TEXT NOT NULL, `text` TEXT NOT NULL, `textAt` INTEGER NOT NULL, " +
                "`count` INTEGER NOT NULL, `firstAt` INTEGER NOT NULL, `lastAt` INTEGER NOT NULL, " +
                "`deleted` INTEGER NOT NULL, `deletedAt` INTEGER NOT NULL, `dirty` INTEGER NOT NULL, PRIMARY KEY(`id`))",
        )
        db.execSQL(
            "INSERT INTO history (id, text, textAt, count, firstAt, lastAt, deleted, deletedAt, dirty) " +
                "SELECT lower(hex(randomblob(16))), trim(text), MAX(textAt), COUNT(*), MIN(textAt), MAX(textAt), 0, 0, 1 " +
                "FROM items WHERE trim(text) <> '' GROUP BY lower(trim(text))",
        )
    }
}
