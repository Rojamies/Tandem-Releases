package app.tandem.player.playback

import kotlinx.serialization.Serializable

/** The language to start with when a video has more than one. [words] are how players name it. */
@Serializable
enum class AudioLanguage(val label: String, val code: String?, private val words: List<String>) {
    ENGLISH("English", "en", listOf("english", "eng")),
    SPANISH("Spanish", "es", listOf("spanish", "español", "spa")),
    FRENCH("French", "fr", listOf("french", "français", "fre", "fra")),
    GERMAN("German", "de", listOf("german", "deutsch", "ger", "deu")),
    ITALIAN("Italian", "it", listOf("italian", "italiano", "ita")),
    PORTUGUESE("Portuguese", "pt", listOf("portuguese", "português", "por")),
    JAPANESE("Japanese", "ja", listOf("japanese", "jpn")),
    KOREAN("Korean", "ko", listOf("korean", "kor")),
    CHINESE("Chinese", "zh", listOf("chinese", "mandarin", "chi", "zho")),
    HINDI("Hindi", "hi", listOf("hindi", "hin")),
    /** Leaves it to the video. */
    ANY("Video's default", null, emptyList());

    /**
     * Which of these audio tracks to start with, by position, or null to leave the player's choice.
     * A commentary is only picked when nothing else is in the language.
     */
    fun pick(names: List<String>): Int? {
        if (names.size < 2) return null
        val matches = names.indices.filter { i -> names[i].lowercase().split(Regex("[^\\p{L}]+")).any { it in words } }
        return matches.firstOrNull { !names[it].contains("commentary", true) } ?: matches.firstOrNull()
    }
}
