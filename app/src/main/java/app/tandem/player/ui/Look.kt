package app.tandem.player.ui

import android.text.format.DateFormat
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.tandem.player.BuildConfig
import app.tandem.player.data.ClockPlace
import app.tandem.player.data.TimeStyle
import app.tandem.player.graph
import kotlinx.coroutines.delay
import java.util.Date

/** Times of day, 12 or 24-hour as chosen. */
@Composable
fun rememberTimeFormat(): java.text.DateFormat {
    val context = LocalContext.current
    val style = graph.store.state.collectAsState().value.timeStyle
    return remember(style, context) {
        when (style) {
            TimeStyle.DEVICE -> DateFormat.getTimeFormat(context)
            TimeStyle.H12 -> java.text.SimpleDateFormat("h:mm a", java.util.Locale.getDefault())
            TimeStyle.H24 -> java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault())
        }
    }
}

/** The clock and version number that a TV can lay over everything. Neither takes focus or presses. */
@Composable
fun ScreenExtras(inMenus: Boolean, clock: Boolean = true) {
    if (!LocalUiMode.current.isTv) return
    val state by graph.store.state.collectAsState()
    val shadow = Shadow(Color.Black, blurRadius = 6f)

    @Composable
    fun Clock() {
        val format = rememberTimeFormat()
        val now = produceState(System.currentTimeMillis()) {
            while (true) {
                value = System.currentTimeMillis()
                delay(1000)
            }
        }.value
        Text(
            format.format(Date(now)), Modifier.alpha(state.clockFade.alpha), color = Color.White,
            fontSize = state.clockSize.sp.sp, lineHeight = (state.clockSize.sp * 1.2f).sp, fontWeight = FontWeight.SemiBold,
            style = MaterialTheme.typography.bodyLarge.copy(shadow = shadow),
        )
    }

    val version = state.showVersion && inMenus
    Box(Modifier.fillMaxSize().padding(horizontal = 20.dp, vertical = 10.dp)) {
        if (clock && state.showClock && state.clockPlace != ClockPlace.BOTTOM_RIGHT) Box(
            Modifier.align(
                when (state.clockPlace) {
                    ClockPlace.TOP_LEFT -> Alignment.TopStart
                    ClockPlace.TOP_CENTER -> Alignment.TopCenter
                    ClockPlace.TOP_RIGHT -> Alignment.TopEnd
                    else -> Alignment.BottomStart
                },
            ),
        ) { Clock() }
        // The two share the bottom right corner, with the version underneath.
        Column(Modifier.align(Alignment.BottomEnd), Arrangement.spacedBy(2.dp), Alignment.End) {
            if (clock && state.showClock && state.clockPlace == ClockPlace.BOTTOM_RIGHT) Clock()
            if (version) Text(
                "Tandem ${BuildConfig.VERSION_NAME}" + if (BuildConfig.TEST_BUILD) " · test ${BuildConfig.BUILD}" else "",
                color = Muted, style = MaterialTheme.typography.labelSmall.copy(shadow = shadow),
            )
        }
    }
}
