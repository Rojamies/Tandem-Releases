package app.tandem.player.ui

import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import kotlin.math.abs

/**
 * On touch screens, a sideways swipe moves to the tab beside [current]. Rows that scroll sideways
 * take their own swipes first, so scrolling one never changes the tab.
 */
@Composable
fun <T> Modifier.swipeTabs(tabs: List<T>, current: T, onPick: (T) -> Unit): Modifier {
    if (LocalUiMode.current.isTv) return this
    val latest by rememberUpdatedState(Triple(tabs, current, onPick))
    return pointerInput(Unit) {
        var moved = 0f
        detectHorizontalDragGestures(
            onDragStart = { moved = 0f },
            onDragEnd = {
                // A short sideways wobble while scrolling down shouldn't count.
                if (abs(moved) < 72.dp.toPx()) return@detectHorizontalDragGestures
                val (all, now, pick) = latest
                val at = all.indexOf(now)
                if (at >= 0) all.getOrNull(at + if (moved < 0) 1 else -1)?.let(pick)
            },
        ) { _, amount -> moved += amount }
    }
}
