package app.tandem.player.iptv

import java.io.BufferedReader
import kotlinx.serialization.Serializable

data class Channel(
    val id: String,
    val name: String,
    val group: String,
    val url: String,
    /** Tried when [url] will not play. */
    val altUrl: String? = null,
    val logo: String? = null,
    val epgId: String? = null,
    val headers: Map<String, String> = emptyMap(),
    /** The service's own name, which [name] replaces if the person renamed the channel. */
    val listed: String = name,
    /** Whose stream this is, for one found on an added YouTube channel. */
    val maker: String? = null,
) {
    /** The playlist this came from, once [IptvRepository] has loaded it. */
    val playlist: String get() = id.substringBefore('/')
}

@Serializable
data class Program(val title: String, val description: String, val start: Long, val stop: Long) {
    fun isOn(now: Long) = now in start until stop
}

data class Playlist(val channels: List<Channel>, val epgUrl: String?, val vod: List<VodItem> = emptyList())

object M3uParser {
    private val attribute = Regex("""([\w-]+)="([^"]*)"""")
    private val vodUrl = Regex("""(/movie/|/series/)|\.(mp4|mkv|avi|mov)$""", RegexOption.IGNORE_CASE)

    private val episodeName = Regex("""^(.*?)[\s._-]*\bS(\d{1,2})[\s._-]*E(\d{1,4})\b""", RegexOption.IGNORE_CASE)

    /** An entry that is a file and not a channel: an episode if its name numbers it, and otherwise a film. */
    private fun vodItem(name: String, group: String, url: String, headers: Map<String, String>): VodItem? {
        val m = episodeName.find(name)
        if (m != null) {
            val show = m.groupValues[1].trim().ifEmpty { return null }
            return VodItem("$show|$group", show, group, url = url, headers = headers, season = m.groupValues[2].toInt(), episode = m.groupValues[3].toInt())
        }
        // A series link without an episode number can't be placed.
        return if ("/series/" in url.lowercase()) null else VodItem(url.hashCode().toString(), name, group, url = url, headers = headers)
    }

    fun parse(reader: BufferedReader): Playlist {
        val vod = ArrayList<VodItem>()
        val channels = ArrayList<Channel>()
        val seen = HashSet<String>()
        var epgUrl: String? = null
        var info: String? = null
        var group: String? = null
        val headers = HashMap<String, String>()

        reader.forEachLine { raw ->
            val line = raw.trim().removePrefix("\uFEFF")
            when {
                line.isEmpty() -> Unit
                line.startsWith("#EXTM3U", true) -> {
                    val a = attributes(line)
                    epgUrl = (a["url-tvg"] ?: a["x-tvg-url"])?.substringBefore(',')?.trim()?.ifBlank { null }
                }
                line.startsWith("#EXTINF", true) -> info = line
                line.startsWith("#EXTGRP:", true) -> group = line.substringAfter(':').trim()
                line.startsWith("#EXTVLCOPT:", true) -> {
                    val opt = line.substringAfter(':')
                    val value = opt.substringAfter('=', "").trim()
                    when (opt.substringBefore('=').trim().lowercase()) {
                        "http-user-agent" -> headers["User-Agent"] = value
                        "http-referrer" -> headers["Referer"] = value
                    }
                }
                line.startsWith("#") -> Unit
                else -> {
                    val ext = info
                    val url = line.substringBefore('|')
                    // Some lists put request headers after a pipe: url|User-Agent=x&Referer=y
                    line.substringAfter('|', "").split('&').forEach {
                        val k = it.substringBefore('=').trim()
                        if ('=' in it && k.isNotEmpty()) headers[k] = it.substringAfter('=').trim()
                    }
                    if (ext != null && !vodUrl.containsMatchIn(url.substringBefore('?'))) {
                        val a = attributes(ext)
                        val name = displayName(ext).ifBlank { a["tvg-name"].orEmpty() }.ifBlank { "Channel" }
                        val base = "m3u:" + (a["tvg-id"]?.ifBlank { null }?.let { "$it/" } ?: "") + name
                        var id = base
                        var n = 2
                        while (!seen.add(id)) id = "$base#${n++}"
                        channels += Channel(
                            id = id,
                            name = name,
                            group = a["group-title"]?.ifBlank { null } ?: group ?: "Other",
                            url = url,
                            logo = a["tvg-logo"]?.ifBlank { null },
                            epgId = a["tvg-id"]?.ifBlank { null },
                            headers = HashMap(headers),
                        )
                    }
                    if (ext != null && vodUrl.containsMatchIn(url.substringBefore('?'))) {
                        val a = attributes(ext)
                        val title = displayName(ext).ifBlank { a["tvg-name"].orEmpty() }
                        if (title.isNotBlank()) vodItem(title, a["group-title"]?.ifBlank { null } ?: group ?: "Other", url, HashMap(headers))?.let(vod::add)
                    }
                    info = null
                    group = null
                    headers.clear()
                }
            }
        }
        return Playlist(channels, epgUrl, vod)
    }

    private fun attributes(line: String) =
        attribute.findAll(line).associate { it.groupValues[1].lowercase() to it.groupValues[2].trim() }

    /** The name follows the first comma that is outside quotes. */
    private fun displayName(line: String): String {
        var quoted = false
        line.forEachIndexed { i, c ->
            if (c == '"') quoted = !quoted
            else if (c == ',' && !quoted) return line.substring(i + 1).trim()
        }
        return ""
    }
}
