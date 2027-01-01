package app.tandem.player.ui

import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.tandem.player.addons.posterFor
import app.tandem.player.data.WatchState
import app.tandem.player.data.watch
import app.tandem.player.graph
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class Choice(val label: String, val run: () -> Unit)

/** Marking as watched or unwatched, whichever would change something. */
fun watchChoices(state: WatchState, key: String, noun: String = ""): List<Choice> = buildList {
    val what = if (noun.isEmpty()) "" else "$noun "
    if (!state.watched) add(Choice("Mark ${what}as watched") { graph.store.setWatched(listOf(key), true) })
    if (state.watched || state.resume != null) add(Choice("Mark ${what}as unwatched") { graph.store.setWatched(listOf(key), false) })
}

/** The options that holding OK, or a long press, brings up. */
@Composable
fun ChoiceMenu(title: String, choices: List<Choice>, onClose: () -> Unit) {
    // Still holding the button that opened the menu must not pick the first choice.
    var pressed by remember { mutableStateOf(false) }
    AppDialog(
        onDismissRequest = onClose,
        title = { Text(title, maxLines = 2) },
        confirmButton = { ActionButton("Cancel", onClose) },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()).onPreviewKeyEvent { e ->
                    if (e.key != Key.DirectionCenter && e.key != Key.Enter && e.key != Key.NumPadEnter) return@onPreviewKeyEvent false
                    if (e.type == KeyEventType.KeyDown && e.nativeKeyEvent.repeatCount == 0) pressed = true
                    !pressed
                },
                Arrangement.spacedBy(6.dp),
            ) {
                choices.forEachIndexed { i, c ->
                    FocusCard(
                        { onClose(); c.run() }, (if (i == 0) Modifier.focusRequester(rememberFocus()) else Modifier).fillMaxWidth(),
                        color = PanelHigh, grow = false,
                    ) { Text(c.label, Modifier.padding(14.dp), color = Color.White) }
                }
            }
        },
    )
}

@Composable
fun WatchedBadge(modifier: Modifier = Modifier) =
    Box(modifier.padding(6.dp).size(22.dp).background(OnDemand, CircleShape), Alignment.Center) {
        Icon(Icons.Filled.Check, "Watched", Modifier.size(16.dp), Ink)
    }

/** A poster that, for a movie, shows how far it was watched and can be held to mark it. */
@Composable
fun TitlePoster(
    id: String, type: String, name: String, year: String?, poster: String?, key: String, onClick: () -> Unit,
    modifier: Modifier = Modifier, initial: Boolean = false,
) {
    val state by graph.store.state.collectAsState()
    val watch = if (type == "movie") state.watch(id) else null
    // A show is ticked once all its episodes are watched. It has no resume point or menu of its own.
    val ticked = watch?.watched ?: (state.marks[id]?.watched == true)
    var menu by remember { mutableStateOf(false) }
    PosterCard(
        name, year, posterFor(id, poster), key, onClick, modifier, watch?.resume?.fraction, initial,
        watched = ticked, onLongClick = if (watch != null || type == "series") ({ menu = true }) else null,
    )
    val context = LocalContext.current.applicationContext
    if (menu) ChoiceMenu(name, watch?.let { watchChoices(it, id) } ?: listOf(
        Choice(if (ticked) "Mark show as unwatched" else "Mark show as watched") { markShow(context, type, id, !ticked) },
    )) { menu = false }
}

/** Marks every episode that is out, which takes the list of episodes from an add-on first. */
private fun markShow(context: Context, type: String, id: String, watched: Boolean) {
    graph.scope.launch(Dispatchers.Main) {
        try {
            val meta = graph.addons.meta(type, id)
            val today = today()
            val episodes = meta.episodes.filter { (!watched || it.season > 0) && (it.released == null || it.released <= today) }
            graph.store.setWatched(episodes.map { it.id } + id, watched)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Toast.makeText(context, "Couldn't get the episode list.", Toast.LENGTH_SHORT).show()
        }
    }
}
