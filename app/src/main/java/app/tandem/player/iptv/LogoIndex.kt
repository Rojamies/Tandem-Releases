package app.tandem.player.iptv

/**
 * The names in the tv-logos collection (github.com/tv-logo/tv-logos), for matching channels to icons. Files
 * are called like "countries/united-states/espn-2-us.png". Only exact names match, as a wrong icon is worse
 * than none.
 */
class LogoIndex(paths: List<String>) {
    private class Logo(val path: String, val country: String, val words: String, val key: String)

    private val logos: List<Logo> = paths.mapNotNull { path ->
        if (!path.startsWith("countries/") || !path.endsWith(".png")) return@mapNotNull null
        if (SKIPPED.any { "/$it/" in path }) return@mapNotNull null
        val file = path.substringAfterLast('/').removeSuffix(".png")
        val country = file.substringAfterLast('-', "")
        if (country.length != 2) return@mapNotNull null
        val words = file.substringBeforeLast('-')
        Logo(path, country, words.replace('-', ' '), key(words))
    }

    private val byName: Map<String, String> = HashMap<String, String>().also { out ->
        logos.forEach { out.putIfAbsent("${it.country}/${it.key}", it.path) }
        // Some channels only have a wide or HD version.
        logos.forEach { l ->
            for (end in listOf("hz", "hd")) if (l.key.endsWith(end)) out.putIfAbsent("${l.country}/${l.key.removeSuffix(end)}", l.path)
        }
    }

    val size get() = logos.size

    /** The icon for a channel going by [names], tried in turn, or null. [home] is the person's country. */
    fun find(names: List<String>, group: String, home: String): String? {
        val country = names.firstNotNullOfOrNull { countryOf(it) } ?: countryOf(group) ?: home
        for (name in names) {
            val key = key(clean(name))
            if (key.length < 2) continue
            byName["$country/$key"]?.let { return it }
        }
        return null
    }

    /** Icons whose names hold every word of [query], the home country's and shorter names first. */
    fun search(query: String, home: String, limit: Int = 30): List<String> {
        val words = clean(query).lowercase().split(Regex("[^a-z0-9]+")).filter { it.isNotEmpty() }
        if (words.isEmpty()) return emptyList()
        val whole = words.joinToString("")
        return logos.filter { l -> whole in l.key || words.all { it in l.words } }
            .sortedWith(compareBy({ it.country != home }, { it.key != whole }, { it.words.length }, { it.path }))
            .take(limit).map { it.path }
    }

    companion object {
        private val SKIPPED = listOf("obsolete", "screen-bug", "custom")
        private val COUNTRIES = mapOf(
            "us" to "us", "usa" to "us", "uk" to "uk", "gb" to "uk", "ca" to "ca", "can" to "ca", "au" to "au", "mx" to "mx",
            "fr" to "fr", "de" to "de", "es" to "es", "it" to "it", "nl" to "nl", "pt" to "pt", "br" to "br", "in" to "in",
            "ie" to "ie", "nz" to "nz", "pl" to "pl",
        )
        private val PREFIX = Regex("""^\s*[\[(|]?\s*([A-Za-z]{2,3})\s*[\])|:]\s*[:|-]?\s*|^\s*([A-Za-z]{2,3})\s+-\s+""")
        private val BRACKETED = Regex("""\[[^]]*]|\([^)]*\)""")
        private val TAGS = Regex("""\b(hd|fhd|uhd|sd|4k|8k|hevc|h265|h264|raw|vip|backup|(50|60) ?fps|1080p|720p)\b""", RegexOption.IGNORE_CASE)

        private fun prefix(name: String): Pair<String, String>? {
            val m = PREFIX.find(name) ?: return null
            val code = m.groupValues[1].ifEmpty { m.groupValues[2] }.lowercase()
            return COUNTRIES[code]?.let { it to name.substring(m.range.last + 1) }
        }

        fun countryOf(text: String): String? = prefix(text)?.first

        /** [name] without a country in front and without picture-quality tags. */
        fun clean(name: String): String =
            (prefix(name)?.second ?: name).replace(BRACKETED, " ").replace(TAGS, " ").trim()

        private fun key(text: String): String =
            text.lowercase().replace("&", "and").replace("+", "plus").filter { it in 'a'..'z' || it in '0'..'9' }
    }
}
