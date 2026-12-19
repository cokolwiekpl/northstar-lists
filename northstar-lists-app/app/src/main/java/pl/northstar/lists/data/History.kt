package pl.northstar.lists.data

import kotlin.math.pow

/** Words are the same when they differ only in case or surrounding spaces; the server compares them the same way. */
fun historyKey(text: String): String = text.trim().lowercase()

private const val HALF_LIFE_MS = 60.0 * 24 * 60 * 60 * 1000

/** How strongly a word is suggested: its number of uses, halved for every two months since the last one. */
fun historyScore(row: HistoryEntity, now: Long): Double {
    val age = (now - row.lastAt).coerceAtLeast(0)
    return maxOf(row.count, 1) * 0.5.pow(age / HALF_LIFE_MS)
}

private const val DAY_MS = 24L * 60 * 60 * 1000

// The server forgets unused words after these periods; keep them in line with server/history.ts.
private const val ONCE_TTL_DAYS = 30
private const val REPEATED_TTL_DAYS = 365
private const val REPEATED_FROM = 2

/** Words closer to being forgotten than this say so on the history screen. */
const val EXPIRY_NOTICE_DAYS = 14

/** Whole days since the word was last used. */
fun daysSinceUse(row: HistoryEntity, now: Long): Int = ((now - row.lastAt).coerceAtLeast(0) / DAY_MS).toInt()

/**
 * Roughly how many days are left until the server forgets a word that is on no list; zero or less
 * when that is due. An estimate: the server decides, and gives words extra time after it first
 * builds the history.
 */
fun daysUntilForgotten(row: HistoryEntity, now: Long): Int {
    val ttl = if (row.count >= REPEATED_FROM) REPEATED_TTL_DAYS else ONCE_TTL_DAYS
    val left = row.lastAt + ttl * DAY_MS - now
    return (-Math.floorDiv(-left, DAY_MS)).toInt()
}

/** The history with the most strongly suggested words first. */
fun rankHistory(history: List<HistoryEntity>, now: Long): List<HistoryEntity> =
    history.sortedWith(compareByDescending<HistoryEntity> { historyScore(it, now) }.thenBy { historyKey(it.text) })

/**
 * Suggestions for the text being typed: remembered words that contain it, those starting with it
 * first and the more often and more recently used ones before the rest.
 * Skips words in [waiting]: the keys of items that are already on the list, unchecked.
 */
fun suggest(input: String, history: List<HistoryEntity>, waiting: Set<String>, now: Long, limit: Int = 8): List<String> {
    val query = historyKey(input)
    if (query.isEmpty()) return emptyList()
    return rankHistory(history.filter { !it.deleted }, now)
        .asSequence()
        .map { historyKey(it.text) to it.text }
        .filter { (key, _) -> key != query && key.contains(query) && key !in waiting }
        .distinctBy { (key, _) -> key }
        .sortedBy { (key, _) -> !key.startsWith(query) }
        .take(limit)
        .map { (_, text) -> text }
        .toList()
}
