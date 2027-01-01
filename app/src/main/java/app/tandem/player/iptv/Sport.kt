package app.tandem.player.iptv

/**
 * Names the sport of a programme from what the listing says about it. Providers send no field for this, so it is
 * read from the words, and nothing is said where they don't make it clear.
 */
object Sport {
    // In order: the more exact come first, so that college football isn't just football.
    private val sports = listOf(
        "College football" to "college football|cfp|ncaaf",
        "NFL football" to "nfl",
        "College basketball" to "college basketball|ncaam|ncaaw",
        "Basketball" to "nba|wnba|basketball",
        "Baseball" to "mlb|baseball",
        "Hockey" to "nhl|hockey",
        "Soccer" to "soccer|premier league|la ?liga|serie a|bundesliga|champions league|mls|fifa",
        "Golf" to "golf|pga|lpga",
        "Tennis" to "tennis|atp|wta",
        "Motor racing" to "nascar|formula (1|one)|indycar|motogp",
        "Wrestling" to "wrestling|wwe",
        "Fighting" to "ufc|boxing|mma",
        "Football" to "football",
    ).map { (name, words) -> name to Regex("\\b($words)\\b", RegexOption.IGNORE_CASE) }

    private val sportsChannel = Regex("sport|espn|\\b(acc|sec|big ten|nfl|nba|mlb|nhl|golf|tennis) (network|channel)|\\bfs[12]\\b", RegexOption.IGNORE_CASE)
    private val match = Regex("\\s(vs\\.?|at|@)\\s", RegexOption.IGNORE_CASE)

    fun of(title: String, description: String, channel: String, group: String): String? {
        val sporting = sportsChannel.containsMatchIn(channel) || sportsChannel.containsMatchIn(group)
        fun find(text: String) = sports.firstOrNull { it.second.containsMatchIn(text) }?.first
        // Elsewhere only a title that reads like a match counts, which keeps films about a sport out.
        if (!sporting) return if (match.containsMatchIn(title)) find(title) else null
        return find(title) ?: find(description)
    }
}
