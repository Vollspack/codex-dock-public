package org.example.codexdock

/** Smooth short bursts without delaying long responses by seconds. */
internal class ReplyReveal(initial: String = "") {
    var shown: String = initial
        private set
    private var target = initial
    val pending: Boolean get() = shown != target

    fun append(delta: String) { target = limit(target + delta) }
    fun complete(text: String) { target = limit(text) }

    fun advance(): String {
        // The completed item is authoritative, even if it corrects streamed text.
        if (!target.startsWith(shown)) {
            shown = target
            return shown
        }
        val remaining = target.length - shown.length
        var end = (shown.length + maxOf(2, (remaining + 5) / 6)).coerceAtMost(target.length)
        if (end < target.length && end > 0 && target[end - 1].isHighSurrogate() && target[end].isLowSurrogate()) end++
        shown = target.substring(0, end)
        return shown
    }

    private fun limit(text: String): String {
        if (text.length <= 64000) return text
        val end = if (text[63999].isHighSurrogate()) 63999 else 64000
        return text.take(end) + "\n[Anzeige gekürzt]"
    }
}
