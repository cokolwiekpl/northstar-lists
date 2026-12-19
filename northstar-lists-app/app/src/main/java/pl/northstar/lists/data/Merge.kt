package pl.northstar.lists.data

/**
 * Timestamp for a new change to a field. Always greater than the previous one, so a local change
 * beats the value the user was just looking at, even when the phone's clock runs behind.
 */
fun stamp(previous: Long, now: Long): Long = maxOf(now, previous + 1)

/**
 * Merges a row from the server with the local one. If the local row has no unsent changes, the server wins.
 * Otherwise (a change made while syncing) each field takes the newer value, and on equal
 * timestamps the server's value.
 */
fun mergeList(local: ListEntity?, server: ListEntity): ListEntity {
    val clean = server.copy(dirty = false)
    if (local == null || !local.dirty) return clean
    val merged = clean.copy(
        name = if (local.nameAt > server.nameAt) local.name else server.name,
        nameAt = maxOf(local.nameAt, server.nameAt),
        position = if (local.positionAt > server.positionAt) local.position else server.position,
        positionAt = maxOf(local.positionAt, server.positionAt),
        deleted = if (local.deletedAt > server.deletedAt) local.deleted else server.deleted,
        deletedAt = maxOf(local.deletedAt, server.deletedAt),
    )
    return merged.copy(dirty = merged != clean)
}

/** Like [mergeList], for list items. */
fun mergeItem(local: ItemEntity?, server: ItemEntity): ItemEntity {
    val clean = server.copy(dirty = false)
    if (local == null || !local.dirty) return clean
    val merged = clean.copy(
        text = if (local.textAt > server.textAt) local.text else server.text,
        textAt = maxOf(local.textAt, server.textAt),
        checked = if (local.checkedAt > server.checkedAt) local.checked else server.checked,
        checkedAt = maxOf(local.checkedAt, server.checkedAt),
        position = if (local.positionAt > server.positionAt) local.position else server.position,
        positionAt = maxOf(local.positionAt, server.positionAt),
        deleted = if (local.deletedAt > server.deletedAt) local.deleted else server.deleted,
        deletedAt = maxOf(local.deletedAt, server.deletedAt),
    )
    return merged.copy(dirty = merged != clean)
}

/** Like [mergeList], for suggestion history; the use counters always come from the server. */
fun mergeHistory(local: HistoryEntity?, server: HistoryEntity): HistoryEntity {
    val clean = server.copy(dirty = false)
    if (local == null || !local.dirty) return clean
    val merged = clean.copy(
        text = if (local.textAt > server.textAt) local.text else server.text,
        textAt = maxOf(local.textAt, server.textAt),
        deleted = if (local.deletedAt > server.deletedAt) local.deleted else server.deleted,
        deletedAt = maxOf(local.deletedAt, server.deletedAt),
    )
    return merged.copy(dirty = merged != clean)
}

/**
 * Position for an element dropped between neighbours [previous] and [next] (null = no neighbour).
 * Returns [current] if the element already lies between them, so no empty change is saved.
 */
fun positionBetween(previous: Double?, next: Double?, current: Double): Double = when {
    previous == null && next == null -> current
    previous == null -> if (current < next!!) current else next - 1.0
    next == null -> if (current > previous) current else previous + 1.0
    current > previous && current < next -> current
    else -> (previous + next) / 2.0
}
