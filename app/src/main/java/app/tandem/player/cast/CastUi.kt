package app.tandem.player.cast

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cast
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.tandem.player.ui.ActionButton
import app.tandem.player.ui.AppDialog
import app.tandem.player.ui.clock

/** The button that lists the TVs to cast to. Not there in a build without casting. */
@Composable
fun CastButton() {
    if (!Cast.supported) return
    var open by remember { mutableStateOf(false) }
    Box(Modifier.size(48.dp).clickable { open = true }, Alignment.Center) { Icon(Icons.Filled.Cast, "Cast to a TV", tint = Color.White) }
    if (open) Devices { open = false }
}

@Composable
private fun Devices(onClose: () -> Unit) {
    val context = LocalContext.current
    DisposableEffect(Unit) {
        val stop = Cast.scan(context)
        onDispose { stop() }
    }
    AppDialog(
        onDismissRequest = onClose,
        title = { Text("Cast to a TV") },
        confirmButton = { TextButton(onClose) { Text("Cancel") } },
        text = {
            Column(Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState())) {
                Text(
                    "Casting works with IPTV live TV, movies and shows. Add-on streams usually won't play on the TV.",
                    Modifier.padding(bottom = 12.dp), style = MaterialTheme.typography.bodySmall,
                )
                if (Cast.devices.isEmpty()) Text("Looking for TVs on your Wi-Fi…")
                Cast.devices.forEach { tv ->
                    Text(tv.name, Modifier.fillMaxWidth().clickable { Cast.connect(context, tv.id); onClose() }.padding(vertical = 14.dp))
                }
            }
        },
    )
}

/** Covers a player while its video is on a TV, and works that TV. */
@Composable
fun CastPanel(
    title: String, subtitle: String, live: Boolean, onBack: () -> Unit,
    onPrevious: (() -> Unit)? = null, onNext: (() -> Unit)? = null,
) {
    // Taps stop here, rather than reaching the player underneath.
    Box(Modifier.fillMaxSize().background(Color.Black).clickable(enabled = true, onClickLabel = null) {}) {
        Column(
            Modifier.align(Alignment.Center).safeDrawingPadding().padding(24.dp).verticalScroll(rememberScrollState()),
            Arrangement.spacedBy(12.dp), Alignment.CenterHorizontally,
        ) {
            Text("Casting to ${Cast.device.orEmpty()}", color = Color.White, textAlign = TextAlign.Center)
            Text(title, color = Color.White, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
            if (subtitle.isNotEmpty()) Text(subtitle, color = Color.White, textAlign = TextAlign.Center)
            Cast.failed?.let { Text(it, color = Color(0xFFFF8A80), textAlign = TextAlign.Center) }
            if (!live && Cast.duration > 0) {
                var dragged by remember { mutableStateOf<Float?>(null) }
                Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                    Text(clock(Cast.position), color = Color.White)
                    Slider(
                        dragged ?: (Cast.position.toFloat() / Cast.duration).coerceIn(0f, 1f), { dragged = it }, Modifier.weight(1f),
                        onValueChangeFinished = { dragged?.let { Cast.seek((it * Cast.duration).toLong()) }; dragged = null },
                    )
                    Text(clock(Cast.duration), color = Color.White)
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                onPrevious?.let { ActionButton("Previous", it) }
                if (!live) ActionButton("-10 s", { Cast.seek(Cast.position - 10_000) })
                ActionButton(if (Cast.paused) "Play" else "Pause", { Cast.toggle() })
                if (!live) ActionButton("+30 s", { Cast.seek(Cast.position + 30_000) })
                onNext?.let { ActionButton("Next", it) }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                ActionButton("Stop casting", { Cast.stop() })
                ActionButton("Back", onBack)
            }
        }
    }
}
