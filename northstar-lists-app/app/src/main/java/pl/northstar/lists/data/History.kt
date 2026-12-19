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
