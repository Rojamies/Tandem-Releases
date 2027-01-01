package app.tandem.player.ui

import android.os.SystemClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import app.tandem.player.data.BufferSize
import app.tandem.player.graph
import app.tandem.player.playback.Engine

/** The lengths a sleep timer can be set to, in minutes. Zero is off. */
internal val SLEEP_MINUTES = listOf(0, 30, 60, 90, 120)

internal fun sleepLabel(minutes: Int) = if (minutes == 0) "Off" else "$minutes minutes"

/** What can be changed about a live channel while it plays. */
@Composable
fun LiveOptions(nav: Nav, engine: Engine, onClose: () -> Unit) {
    val state by graph.store.state.collectAsState()
    var page by remember { mutableStateOf("") }
    fun mark(on: Boolean, text: String) = if (on) "✓  $text" else text
    val left = nav.sleepAt?.let { ((it - SystemClock.elapsedRealtime() + 59_999) / 60_000).coerceAtLeast(1) }
    val choices: List<Pair<String, () -> Unit>> = when (page) {
        "audio" -> engine.audio.map { t -> mark(t.selected, t.label) to { engine.selectAudio(t.id); onClose() } }
        "captions" -> listOf(mark(engine.subtitles.none { it.selected }, "Off") to { engine.selectSubtitle(null); onClose() }) +
            engine.subtitles.map { t -> mark(t.selected, t.label) to { engine.selectSubtitle(t.id); onClose() } }
        "sleep" -> SLEEP_MINUTES.map { m -> mark(m == 0 && left == null, sleepLabel(m)) to { nav.sleep(m); onClose() } }
        "buffer" -> BufferSize.entries.map { b -> mark(b == state.liveBuffer, b.label) to { graph.store.update { it.copy(liveBuffer = b) }; onClose() } }
        else -> listOf(
            // Shown whether or not there is a choice, so it's plain where to look.
            ("Audio: " + (engine.audio.firstOrNull { it.selected }?.label ?: "Default")) to { if (engine.audio.isNotEmpty()) page = "audio" },
            ("Captions: " + (engine.subtitles.firstOrNull { it.selected }?.label ?: if (engine.subtitles.isEmpty()) "None on this channel" else "Off")) to { if (engine.subtitles.isNotEmpty()) page = "captions" },
            ("Sleep timer: " + (left?.let { "$it min left" } ?: "Off")) to { page = "sleep" },
            ("Picture: " + if (state.stretch) "Stretched" else "Its own shape") to { graph.store.update { it.copy(stretch = !it.stretch) } },
            "Buffer: ${state.liveBuffer.label}" to { page = "buffer" },
        )
    }
    val title = when (page) { "audio" -> "Audio"; "captions" -> "Captions"; "sleep" -> "Sleep timer"; "buffer" -> "Buffer size"; else -> "Options" }
    // A new list starts at its top.
    key(page) { GuideMenu(title, choices, onClose) }
}
