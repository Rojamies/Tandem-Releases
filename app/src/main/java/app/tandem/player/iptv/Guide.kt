package app.tandem.player.iptv

/** Where things sit in the TV guide's grid, and where the remote moves on it. Times are in milliseconds. */
object Guide {
    const val SLOT = 30 * 60_000L
    /** How far ahead the guide can be browsed. */
    const val AHEAD = 48 * SLOT

    /** A stretch of one channel's row. [program] is null where the provider lists nothing. */
    data class Block(val start: Long, val stop: Long, val program: Program?)

    fun slotStart(time: Long) = time - time % SLOT

    /** One channel's row from [from] to [to] with no holes in it. [programs] are soonest first. */
    fun blocks(programs: List<Program>, from: Long, to: Long, now: Long): List<Block> {
        val out = ArrayList<Block>()
        var at = from
        for (p in programs) {
            if (p.stop <= at || p.start >= to) continue
            var start = maxOf(p.start, at)
            // What is on now reaches back to the edge: whatever came before it has already been dropped.
            if (out.isEmpty() && p.isOn(now)) start = from
            if (start > at) out += Block(at, start, null)
            val stop = minOf(p.stop, to)
            out += Block(start, stop, p)
            at = stop
        }
        if (at < to) out += Block(at, to, null)
        return out
    }

    /** The block at [time], or the nearest end of the row. */
    fun at(blocks: List<Block>, time: Long): Int = blocks.indexOfFirst { time < it.stop }.let { if (it < 0) blocks.lastIndex else it }

    /** The grid's left edge, showing [span] of time, once the block starting at [start] has been moved to. */
    fun scrolled(edge: Long, start: Long, earliest: Long, span: Long): Long =
        if (start < edge || start >= edge + span - SLOT) maxOf(slotStart(start), earliest) else edge
}
