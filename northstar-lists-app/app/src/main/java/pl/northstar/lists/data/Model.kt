package pl.northstar.lists.data

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient

/*
 * The same classes serve as local database rows and as the wire format for the server.
 *
 * Every field has its own last-change timestamp (`*At`), so changes from different devices
 * merge field by field. Deleting sets the `deleted` flag, so it also reaches offline devices.
 * `dirty` marks a change not yet sent to the server; this field never leaves the device.
 */

@Serializable
@Entity(tableName = "lists")
data class ListEntity(
    @PrimaryKey val id: String,
    val name: String,
    val nameAt: Long,
    val position: Double,
    val positionAt: Long,
    val deleted: Boolean = false,
    val deletedAt: Long = 0,
    @Transient val dirty: Boolean = false,
)

@Serializable
@Entity(tableName = "items", indices = [Index("listId")])
data class ItemEntity(
    @PrimaryKey val id: String,
    val listId: String,
    val text: String,
    val textAt: Long,
    val checked: Boolean = false,
    val checkedAt: Long,
    val position: Double,
    val positionAt: Long,
    val deleted: Boolean = false,
    val deletedAt: Long = 0,
    @Transient val dirty: Boolean = false,
)

/**
 * A word suggested while typing. The server counts the uses ([count], [firstAt], [lastAt]);
 * a device only changes the text or deletes the word, and those two merge by timestamp like item fields.
 */
@Serializable
@Entity(tableName = "history")
data class HistoryEntity(
    @PrimaryKey val id: String,
    val text: String,
    val textAt: Long,
    val count: Int = 0,
    val firstAt: Long = 0,
    val lastAt: Long = 0,
    val deleted: Boolean = false,
    val deletedAt: Long = 0,
    @Transient val dirty: Boolean = false,
)

@Serializable
data class SyncRequest(
    val since: Long,
    val lists: List<ListEntity>,
    val items: List<ItemEntity>,
    val history: List<HistoryEntity>,
)

@Serializable
data class SyncResponse(
    val serverId: String,
    val rev: Long,
    val lists: List<ListEntity> = emptyList(),
    val items: List<ItemEntity> = emptyList(),
    val history: List<HistoryEntity> = emptyList(),
)

@Serializable
data class LoginRequest(val password: String, val device: String)

@Serializable
data class LoginResponse(val token: String, val serverId: String)

/** The app build the server offers for updating. */
@Serializable
data class AppRelease(val versionCode: Int = 0, val versionName: String = "", val size: Long = 0, val sha256: String = "")

@Serializable
data class HealthResponse(val app: String = "")

@Serializable
data class ErrorResponse(val error: String = "")
