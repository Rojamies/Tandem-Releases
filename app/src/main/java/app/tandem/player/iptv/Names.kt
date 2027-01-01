package app.tandem.player.iptv

import kotlinx.serialization.Serializable

/** Text to leave off the front and back of channel names, such as "US:" and "FHD", each list split by commas. */
@Serializable
data class NameTrims(val prefixes: String = "", val suffixes: String = "") {
    /** [name] without them. One that would leave nothing is left alone. */
    fun clean(name: String): String {
        val front = split(prefixes)
        val back = split(suffixes)
        var out = name.trim()
        while (true) {
            var next = out
            // Only whole words come off, so that "HD" doesn't cut "UHD" in half.
            front.firstOrNull { next.startsWith(it, true) && (!it.last().isLetterOrDigit() || next.getOrNull(it.length)?.isLetterOrDigit() != true) }
                ?.let { next = next.substring(it.length).trimStart(*SEPARATORS) }
            back.firstOrNull { next.endsWith(it, true) && (!it.first().isLetterOrDigit() || next.getOrNull(next.length - it.length - 1)?.isLetterOrDigit() != true) }
                ?.let { next = next.dropLast(it.length).trimEnd(*SEPARATORS) }
            if (next == out || next.isBlank()) return out
            out = next
        }
    }

    private fun split(list: String) = list.split(',').map { it.trim() }.filter { it.isNotEmpty() }.sortedByDescending { it.length }

    private companion object {
        val SEPARATORS = charArrayOf(' ', ':', '|', '-')
    }
}
