package app.tandem.player.iptv

import java.text.Normalizer
import kotlinx.serialization.Serializable

/** Picture quality, as far as a service's names give it away. */
@Serializable
enum class VideoQuality(val label: String, internal val pattern: Regex) {
    UHD("4K", Regex("""\b(4K|UHD|2160p?)\b""", RegexOption.IGNORE_CASE)),
    FULL_HD("1080p", Regex("""\b(FHD|1080p?|FULL ?HD)\b""", RegexOption.IGNORE_CASE)),
    HD("720p / HD", Regex("""\b(HD|720p?)\b""", RegexOption.IGNORE_CASE)),
    SD("SD", Regex("""\b(SD|480p?|576p?)\b""", RegexOption.IGNORE_CASE)),
}

/** Languages that can be kept in the IPTV list. */
val VOD_LANGUAGES = listOf(
    "en" to "English", "es" to "Spanish", "fr" to "French", "de" to "German", "it" to "Italian", "pt" to "Portuguese",
    "nl" to "Dutch", "pl" to "Polish", "tr" to "Turkish", "ar" to "Arabic", "ru" to "Russian", "hi" to "Hindi",
    "ja" to "Japanese", "ko" to "Korean", "zh" to "Chinese",
)

/** What someone keeps out of the IPTV list. */
@Serializable
data class VodFilter(
    val hiddenQualities: Set<VideoQuality> = emptySet(),
    /** The languages kept. Null follows the preferred audio language, and none at all keeps every one. */
    val languages: Set<String>? = null,
    val blocked: List<String> = emptyList(),
) {
    fun allows(name: String, group: String, preferred: String?): Boolean {
        val quality = VideoQuality.entries.firstOrNull { it.pattern.containsMatchIn(name) }
            ?: VideoQuality.entries.firstOrNull { it.pattern.containsMatchIn(group) }
        if (quality != null && quality in hiddenQualities) return false
        val keep = languages ?: setOfNotNull(preferred)
        if (keep.isNotEmpty()) {
            val said = VodNames.languages(name, group)
            // One that doesn't say is kept, as is one with several.
            if (said.isNotEmpty() && said.none { it == VodNames.SEVERAL || it in keep }) return false
        }
        return blocked.none { word ->
            val whole = Regex("""(?<![\p{L}\p{N}])${Regex.escape(word)}(?![\p{L}\p{N}])""", RegexOption.IGNORE_CASE)
            whole.containsMatchIn(name) || whole.containsMatchIn(group)
        }
    }
}

/** Reads the titles services give their films and shows, such as "EN - The Matrix (1999) 4K". */
object VodNames {
    const val SEVERAL = "multi"

    private val codes = mapOf(
        "en" to "EN ENG UK US", "es" to "ES SPA ESP LAT", "fr" to "FR FRE FRA VF VFF VOSTFR", "de" to "DE GER DEU",
        "it" to "IT ITA", "pt" to "PT POR BR", "nl" to "NL", "pl" to "PL POL", "tr" to "TR TUR", "ar" to "AR ARA",
        "ru" to "RU RUS", "hi" to "HI HIN", "ja" to "JA JP JPN", "ko" to "KO KR KOR", "zh" to "ZH CN CHN",
        "other" to "SE SV SWE NO NOR DK DA GR EL HE RO HU CZ AL ALB EXYU",
        SEVERAL to "MULTI",
    ).flatMap { (language, all) -> all.split(' ').map { it to language } }.toMap()

    private val words = mapOf(
        "en" to "english", "es" to "spanish español latino", "fr" to "french français vostfr", "de" to "german deutsch",
        "it" to "italian italiano", "pt" to "portuguese português", "nl" to "dutch", "pl" to "polish", "tr" to "turkish",
        "ar" to "arabic", "ru" to "russian", "hi" to "hindi", "ja" to "japanese", "ko" to "korean", "zh" to "chinese",
        "other" to "swedish norwegian danish greek hebrew romanian hungarian czech albanian",
        SEVERAL to "multi",
    ).flatMap { (language, all) -> all.split(' ').map { it to language } }.toMap()

    private val bracketed = Regex("""\[([^\]]*)]|\(([^)]*)\)|\{([^}]*)\}|\|([^|]*)\|""")
    private val prefix = Regex("""^\s*((?:[A-Z0-9+]{2,6}-)?[A-Z0-9+]{2,6})\s*(?:-\s+|:\s+|\||▎|┃|★|•)\s*""")
    private val separator = Regex("""\s+[-–]\s+|\s*[|▎┃•]\s*""")
    private val year = Regex("""(19|20)\d\d""")
    private val technical = Regex("""(?i)^(4K|UHD|2160p|FHD|1080p|HD|720p|SD|480p|576p|HEVC|H\.?26[45]|X26[45]|HDR10?|DV|MULTI|VOSTFR|SUBS?|DUBBED)$""")

    private fun isTag(word: String) = technical.matches(word) || word.uppercase() == word && word in codes || word.lowercase() in words

    private fun read(tag: String, out: MutableSet<String>) {
        for (word in tag.split(Regex("""[^\p{L}\p{N}]+"""))) {
            // A code counts only in capitals, so that "it" in a title isn't Italian.
            val language = if (word.uppercase() == word) codes[word] else null
            (language ?: words[word.lowercase()])?.let(out::add)
        }
    }

    /** The languages a title or its group names. Only marks set apart from the title count. */
    fun languages(name: String, group: String): Set<String> {
        val out = HashSet<String>()
        for (text in listOf(name, group)) {
            bracketed.findAll(text).forEach { m -> read(m.groupValues.drop(1).joinToString(" "), out) }
            var rest = bracketed.replace(text, " ").trim()
            while (true) {
                val m = prefix.find(rest) ?: break
                read(m.groupValues[1], out)
                rest = rest.substring(m.range.last + 1)
            }
            val parts = rest.split(separator).filter { it.isNotBlank() }
            parts.drop(1).filter { part -> part.trim().split(' ').all(::isTag) }.forEach { read(it, out) }
        }
        // A group's name has no film title in it to confuse things.
        val inGroup = group.split(Regex("""[^\p{L}]+""")).filter { it.isNotEmpty() }
        inGroup.forEach { w -> words[w.lowercase()]?.let(out::add) }
        listOfNotNull(inGroup.firstOrNull(), inGroup.lastOrNull()).forEach { w -> if (w.uppercase() == w) codes[w]?.let(out::add) }
        return out
    }

    /** A title ready to compare: no capitals, accents or punctuation. */
    fun plain(title: String): String = Normalizer.normalize(title, Normalizer.Form.NFD)
        .replace(Regex("""\p{M}+"""), "").lowercase()
        .replace("&", " and ").replace(Regex("""['’]"""), "")
        .replace(Regex("""[^\p{L}\p{N}]+"""), " ").trim()

    /**
     * What a name could mean, as plain titles each with the year given for it. There is more than one because
     * what looks like a mark can be part of the title, as in "Blade Runner 2049".
     */
    fun titles(name: String): List<Pair<String, Int?>> {
        var given: Int? = null
        bracketed.findAll(name).forEach { m ->
            val inside = m.groupValues.drop(1).joinToString("").trim()
            if (year.matches(inside)) given = inside.toInt()
        }
        val unbracketed = bracketed.replace(name, " ").trim()
        var cleaned = unbracketed
        while (true) {
            val m = prefix.find(cleaned) ?: break
            cleaned = cleaned.substring(m.range.last + 1)
        }
        fun trimmed(text: String): String {
            val parts = text.split(separator).filter { it.isNotBlank() }.toMutableList()
            while (parts.size > 1 && parts.last().trim().split(' ').all { isTag(it) || year.matches(it) }) {
                val dropped = parts.removeAt(parts.lastIndex).trim()
                if (year.matches(dropped)) given = dropped.toInt()
            }
            val left = parts.joinToString(" ").trim().split(Regex("""\s+""")).toMutableList()
            while (left.size > 1 && technical.matches(left.last())) left.removeAt(left.lastIndex)
            return left.joinToString(" ")
        }
        val forms = listOf(trimmed(cleaned), trimmed(unbracketed), name.replace(Regex("""\s*[(\[](19|20)\d\d[)\]]"""), ""))
        val out = ArrayList<Pair<String, Int?>>()
        for (form in forms) {
            out += plain(form) to given
            // A year on the end without brackets may be the release year, or part of the name.
            val last = form.trim().substringAfterLast(' ', "")
            if (year.matches(last)) out += plain(form.trim().substringBeforeLast(' ')) to (given ?: last.toInt())
        }
        return out.filter { it.first.isNotEmpty() }.distinct()
    }
}
