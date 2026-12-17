package pl.northstar.lists.data

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Upsert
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

    /** Every item text ever entered (deleted ones too), most recently used first: the source of suggestions. */
    @Query("SELECT text FROM items GROUP BY text ORDER BY MAX(textAt) DESC LIMIT 3000")
    fun observeHistory(): Flow<List<String>>

    @Query("SELECT (SELECT COUNT(*) FROM lists WHERE dirty = 1) + (SELECT COUNT(*) FROM items WHERE dirty = 1)")
    fun observeDirtyCount(): Flow<Int>

    @Query("SELECT (SELECT COUNT(*) FROM lists WHERE dirty = 1) + (SELECT COUNT(*) FROM items WHERE dirty = 1)")
    suspend fun dirtyCount(): Int
}

@Database(entities = [ListEntity::class, ItemEntity::class], version = 1, exportSchema = false)
abstract class AppDatabase : RoomDatabase() {
    abstract fun dao(): ListsDao
}
