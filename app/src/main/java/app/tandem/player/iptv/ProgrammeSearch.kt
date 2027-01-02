package app.tandem.player.iptv

/** A channel, and a programme on it that a search matched. */
data class Showing(val channel: Channel, val program: Program)

/** How far ahead search looks for a programme. */
const val SEARCH_HOURS = 12

/**
 * The channels showing [query] now or in the next few hours, going by the programme's title. Each is listed once,
 * what is on now first and then by when it starts.
 */
fun findShowings(channels: List<Channel>, query: String, now: Long, listings: (Channel) -> List<Program>, limit: Int = 40): List<Showing> =
    channels.mapNotNull { c ->
        listings(c).firstOrNull { it.stop > now && it.start < now + SEARCH_HOURS * 3_600_000L && it.title.contains(query, true) }?.let { Showing(c, it) }
    }.sortedBy { maxOf(it.program.start, now) }.take(limit)
