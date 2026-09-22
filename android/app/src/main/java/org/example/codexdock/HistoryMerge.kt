package org.example.codexdock

// Refresh updates existing rows in place, keeping older history and live streaming.
internal fun <T> mergeRefreshedHistory(current: List<T>, recent: List<T>, liveIds: Set<String>, id: (T) -> String): List<T> {
    val unique = recent.distinctBy(id)
    val updates = unique.associateBy(id)
    val result = current.map { old -> if (id(old) in liveIds) old else updates[id(old)] ?: old }.toMutableList()
    unique.forEachIndexed { index, row ->
        if (result.none { id(it) == id(row) }) {
            val next = unique.drop(index + 1).firstOrNull { next -> result.any { id(it) == id(next) } }
            val previous = unique.take(index).lastOrNull { prev -> result.any { id(it) == id(prev) } }
            val position = when {
                next != null -> result.indexOfFirst { id(it) == id(next) }
                previous != null -> result.indexOfFirst { id(it) == id(previous) } + 1
                else -> result.size
            }
            result.add(position, row)
        }
    }
    return result
}
