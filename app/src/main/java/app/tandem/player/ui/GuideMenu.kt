package app.tandem.player.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog

/** What holding OK in the guide brings up, drawn like the guide itself. */
@Composable
fun GuideMenu(title: String, choices: List<Pair<String, () -> Unit>>, onClose: () -> Unit) = Dialog(onClose) {
    val first = remember { FocusRequester() }
    /** OK is still held as this opens, and letting go of it must not choose anything. */
    var pressed by remember { mutableStateOf(false) }
    Column(
        Modifier.width(320.dp).background(Ink, RoundedCornerShape(8.dp)).border(1.dp, PanelHigh, RoundedCornerShape(8.dp)).padding(12.dp)
            .onPreviewKeyEvent { e ->
                if (e.key != Key.DirectionCenter && e.key != Key.Enter && e.key != Key.NumPadEnter) return@onPreviewKeyEvent false
                if (e.type == KeyEventType.KeyDown && e.nativeKeyEvent.repeatCount == 0) pressed = true
                !pressed
            },
        Arrangement.spacedBy(3.dp),
    ) {
        Text(title, Modifier.padding(start = 12.dp, bottom = 6.dp), fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
        choices.forEachIndexed { i, (label, action) ->
            var focused by remember { mutableStateOf(false) }
            Text(
                label,
                Modifier.fillMaxWidth()
                    .then(if (i == 0) Modifier.focusRequester(first) else Modifier)
                    .onFocusChanged { focused = it.isFocused }
                    .background(if (focused) Color(0xFFF2F5F7) else Panel, RoundedCornerShape(5.dp))
                    .clickable(remember { MutableInteractionSource() }, null, onClick = action)
                    .padding(12.dp, 11.dp),
                color = if (focused) Ink else Color.White,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
    LaunchedEffect(Unit) {
        withFrameNanos { }
        runCatching { first.requestFocus() }
    }
}
