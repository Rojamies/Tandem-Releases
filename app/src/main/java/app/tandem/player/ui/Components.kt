package app.tandem.player.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.tandem.player.data.friendly
import coil.compose.AsyncImage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

// Live TV is always coral and on-demand is always teal, so the two halves stay easy to tell apart.
val Live = Color(0xFFFF7A59)
val OnDemand = Color(0xFF5CC8B5)
val Ink = Color(0xFF101418)
val Panel = Color(0xFF1B2229)
val PanelHigh = Color(0xFF28313A)
val Muted = Color(0xFFA3AFBA)

val TandemColors = darkColorScheme(
    primary = OnDemand, onPrimary = Ink, secondary = Live, onSecondary = Ink,
    background = Ink, surface = Ink, onBackground = Color(0xFFF2F5F7), onSurface = Color(0xFFF2F5F7),
    surfaceVariant = Panel, onSurfaceVariant = Muted, surfaceContainer = Panel, surfaceContainerHigh = Panel,
    secondaryContainer = PanelHigh, onSecondaryContainer = Color(0xFFF2F5F7), outline = Color(0xFF46525E),
)

data class UiMode(val isTv: Boolean, val wide: Boolean)

val LocalUiMode = staticCompositionLocalOf { UiMode(isTv = false, wide = false) }

/** Puts remote focus back where it was when someone returns to a screen. */
class ScreenFocus(private val saved: MutableMap<String, String>, private val screen: String, pending: Boolean) {
    var pending = pending
        private set

    // Read once: whatever takes focus first while the screen opens would otherwise replace it.
    private val last = saved[screen]

    fun wants(key: String?, initial: Boolean): Boolean {
        if (!pending) return false
        return if (last == null) initial else last == key
    }

    fun claim() { pending = false }

    fun remember(key: String?) {
        if (key != null) saved[screen] = key
    }
}

val LocalScreenFocus = staticCompositionLocalOf { ScreenFocus(HashMap(), "", false) }

/** A dialog whose buttons aren't remembered as the screen's last focus, since they're gone when it returns. */
@Composable
fun AppDialog(
    onDismissRequest: () -> Unit, confirmButton: @Composable () -> Unit, dismissButton: @Composable (() -> Unit)? = null,
    title: @Composable (() -> Unit)? = null, text: @Composable (() -> Unit)? = null,
) = CompositionLocalProvider(LocalScreenFocus provides remember { ScreenFocus(HashMap(), "", false) }) {
    AlertDialog(onDismissRequest, confirmButton, dismissButton = dismissButton, title = title, text = text)
}

/** An OK press that may yet turn into a hold. */
private class Hold {
    var waiting: Job? = null
    fun cancel() {
        waiting?.cancel()
        waiting = null
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun FocusCard(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(10.dp),
    color: Color = Panel,
    focusKey: String? = null,
    initial: Boolean = false,
    grow: Boolean = true,
    onFocus: () -> Unit = {},
    /** A long press, holding OK, or the remote's menu button. */
    onLongClick: (() -> Unit)? = null,
    content: @Composable BoxScope.() -> Unit,
) {
    val tv = LocalUiMode.current.isTv
    val screen = LocalScreenFocus.current
    val requester = remember { FocusRequester() }
    var focused by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(if (focused && grow) 1.05f else 1f, label = "focus")
    if (tv) LaunchedEffect(Unit) {
        if (screen.wants(focusKey, initial)) {
            // A closing player can drop focus a moment later, so hold on to it until a key is pressed.
            repeat(90) {
                withFrameNanos { }
                if (!screen.pending) return@LaunchedEffect
                if (!focused) runCatching { requester.requestFocus() }
            }
            screen.claim()
        }
    }
    val look = Modifier
        .scale(scale)
        .clip(shape)
        .background(if (focused) PanelHigh else color)
        .border(if (focused) 2.dp else 0.dp, if (focused) Color.White else Color.Transparent, shape)
    // A held OK is timed here: the built-in long press doesn't answer to a remote.
    val scope = rememberCoroutineScope()
    val hold = remember { Hold() }
    val click by rememberUpdatedState(onClick)
    val longClick by rememberUpdatedState(onLongClick)
    // The border and fill show focus on a TV.
    val indication = if (tv) null else LocalIndication.current
    val input = Modifier
            .focusRequester(requester)
            .onFocusChanged {
                focused = it.isFocused
                if (!it.isFocused) hold.cancel()
                if (it.isFocused) {
                    screen.remember(focusKey)
                    onFocus()
                }
            }
            .then(
                if (onLongClick == null) Modifier.clickable(null, indication, onClick = onClick)
                else Modifier
                    .onPreviewKeyEvent { e ->
                        if (e.key == Key.Menu) {
                            if (e.type == KeyEventType.KeyUp) onLongClick()
                            return@onPreviewKeyEvent true
                        }
                        if (!tv || e.key != Key.DirectionCenter && e.key != Key.Enter && e.key != Key.NumPadEnter) return@onPreviewKeyEvent false
                        if (e.type == KeyEventType.KeyDown) {
                            if (e.nativeKeyEvent.repeatCount == 0) {
                                hold.cancel()
                                hold.waiting = scope.launch {
                                    delay(500)
                                    hold.waiting = null
                                    longClick?.invoke()
                                }
                            }
                        } else if (hold.waiting != null) {
                            hold.cancel()
                            click()
                        }
                        true
                    }
                    .combinedClickable(null, indication, onClick = onClick, onLongClick = onLongClick),
            )
    // On a TV the card grows inside the part that takes focus. Otherwise lists scroll to follow the growing
    // edge, and the whole screen nudges up and down while moving left and right.
    Box(modifier.then(if (tv) input.then(look) else look.then(input)), content = content)
}

@Composable
fun ActionButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    accent: Color? = null,
    initial: Boolean = false,
    /** Needed when the text can change while the button is off screen. */
    focusKey: String = "button:$text",
) = FocusCard(onClick, modifier, RoundedCornerShape(24.dp), accent ?: PanelHigh, focusKey, initial) {
    Row(
        Modifier.padding(horizontal = 20.dp, vertical = 12.dp).align(Alignment.Center),
        Arrangement.spacedBy(8.dp), Alignment.CenterVertically,
    ) {
        // Focus changes the fill to dark, so the label colour has to hold up on both.
        val tint = Color.White
        icon?.let { Icon(it, null, Modifier.size(20.dp), tint) }
        Text(text, color = tint, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}

@Composable
fun Chip(
    text: String, selected: Boolean, accent: Color, onLongClick: (() -> Unit)? = null,
    /** Needed where two chips on a screen read the same. */
    focusKey: String = "chip:$text", onClick: () -> Unit,
) =
    FocusCard(onClick, shape = RoundedCornerShape(20.dp), color = if (selected) accent.copy(alpha = 0.28f) else Panel, focusKey = focusKey, onLongClick = onLongClick) {
        Text(
            text, Modifier.padding(horizontal = 16.dp, vertical = 10.dp), maxLines = 1,
            color = if (selected) Color.White else Muted,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
        )
    }

@Composable
fun Heading(text: String, modifier: Modifier = Modifier) =
    Text(text, modifier, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)

@Composable
fun PosterCard(
    title: String, subtitle: String?, poster: String?, key: String, onClick: () -> Unit,
    modifier: Modifier = Modifier, progress: Float? = null, initial: Boolean = false,
    watched: Boolean = false, onLongClick: (() -> Unit)? = null,
) = Column(modifier) {
    FocusCard(onClick, Modifier.fillMaxWidth().aspectRatio(2f / 3f), focusKey = key, initial = initial, onLongClick = onLongClick) {
        Text(title, Modifier.align(Alignment.Center).padding(10.dp), color = Muted, textAlign = TextAlign.Center, maxLines = 4)
        if (poster != null) AsyncImage(poster, title, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        progress?.let { Bar(it, OnDemand, Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(8.dp)) }
        if (watched) WatchedBadge(Modifier.align(Alignment.TopEnd))
    }
    Text(title, Modifier.padding(top = 8.dp), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
    Text(subtitle.orEmpty(), color = Muted, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
}

@Composable
fun Bar(fraction: Float, color: Color, modifier: Modifier = Modifier) =
    Box(modifier.height(4.dp).clip(RoundedCornerShape(2.dp)).background(Color.White.copy(alpha = 0.22f))) {
        Box(Modifier.fillMaxWidth(fraction.coerceIn(0f, 1f)).height(4.dp).background(color))
    }

@Composable
fun Notice(title: String, body: String, modifier: Modifier = Modifier, action: @Composable () -> Unit = {}) =
    Column(modifier.padding(24.dp), Arrangement.spacedBy(12.dp), Alignment.CenterHorizontally) {
        Text(title, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
        Text(body, Modifier.width(420.dp), color = Muted, textAlign = TextAlign.Center)
        action()
    }

@Composable
fun Busy(text: String? = null, modifier: Modifier = Modifier) =
    Column(modifier.padding(24.dp), Arrangement.spacedBy(12.dp), Alignment.CenterHorizontally) {
        CircularProgressIndicator(color = OnDemand)
        text?.let { Text(it, color = Muted, textAlign = TextAlign.Center) }
    }

/**
 * A text box. On a TV it is a button until it's chosen, because a focused text box opens the
 * keyboard, which then takes over the remote while someone is only passing by.
 */
@Composable
fun Field(
    value: String, onChange: (String) -> Unit, label: String, modifier: Modifier = Modifier,
    secret: Boolean = false, uri: Boolean = false, onDone: (() -> Unit)? = null, search: Boolean = false,
    /** Shows a secret as it is, still without the keyboard learning it. */
    reveal: Boolean = false,
) {
    if (!LocalUiMode.current.isTv) {
        // Letting go of focus also closes the keyboard, so results and errors aren't hidden behind it.
        val focus = LocalFocusManager.current
        return TextBox(value, onChange, label, modifier, secret, uri, onDone?.let { done -> { focus.clearFocus(); done() } }, search, reveal)
    }
    val focus = LocalFocusManager.current
    var editing by remember { mutableStateOf(false) }
    var edited by remember { mutableStateOf(false) }
    val box = remember { FocusRequester() }
    val button = remember { FocusRequester() }
    if (editing) {
        var entered by remember { mutableStateOf(false) }
        TextBox(
            value, onChange, label,
            modifier.focusRequester(box).onFocusChanged {
                if (it.isFocused) entered = true else if (entered) editing = false
            }.onPreviewKeyEvent { e ->
                // With the keyboard closed, Up and Down leave the box. Otherwise it would hold on to them.
                val way = when (e.key) { Key.DirectionUp -> FocusDirection.Up; Key.DirectionDown -> FocusDirection.Down; else -> null }
                if (way != null && e.type == KeyEventType.KeyDown) {
                    edited = false
                    focus.moveFocus(way)
                }
                way != null
            },
            secret, uri, { editing = false; onDone?.invoke() }, search, reveal,
        )
        LaunchedEffect(Unit) { box.requestFocus(); edited = true }
        BackHandler { editing = false }
    } else {
        FocusCard({ editing = true }, modifier.fillMaxWidth().focusRequester(button), color = Color(0xFF0A0D10), focusKey = "field:$label", grow = false) {
            Column(Modifier.padding(16.dp, 9.dp)) {
                Text(label, color = Muted, style = MaterialTheme.typography.labelMedium)
                Text(if (secret && !reveal && value.isNotEmpty()) "•".repeat(value.length) else value.ifEmpty { "Press OK to type" }, maxLines = 1, color = if (value.isEmpty()) Muted else Color.White)
            }
        }
        LaunchedEffect(Unit) { if (edited) runCatching { button.requestFocus() } }
    }
}

@Composable
private fun TextBox(
    value: String, onChange: (String) -> Unit, label: String, modifier: Modifier,
    secret: Boolean, uri: Boolean, onDone: (() -> Unit)?, search: Boolean, reveal: Boolean,
) = OutlinedTextField(
    value, onChange, modifier.fillMaxWidth(), label = { Text(label) }, singleLine = true,
    shape = RoundedCornerShape(10.dp),
    visualTransformation = if (secret && !reveal) PasswordVisualTransformation() else VisualTransformation.None,
    keyboardOptions = KeyboardOptions(
        autoCorrectEnabled = false,
        keyboardType = when { secret -> KeyboardType.Password; uri -> KeyboardType.Uri; else -> KeyboardType.Text },
        imeAction = when { search -> ImeAction.Search; onDone != null -> ImeAction.Done; else -> ImeAction.Next },
    ),
    keyboardActions = KeyboardActions(onDone = { onDone?.invoke() }, onSearch = { onDone?.invoke() }),
)

/** Runs one slow task at a time, showing its progress and any error in a dialog. */
class ActionRunner(private val scope: CoroutineScope) {
    var busy by mutableStateOf<String?>(null)
        private set
    var error by mutableStateOf<String?>(null)
    private var job: Job? = null

    fun run(message: String, task: suspend () -> Unit) {
        job?.cancel()
        busy = message
        job = scope.launch {
            try {
                task()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = e.friendly()
            } finally {
                if (job === coroutineContext[Job]) busy = null
            }
        }
    }

    fun cancel() {
        job?.cancel()
        busy = null
    }
}

@Composable
fun rememberActions(): ActionRunner {
    val scope = rememberCoroutineScope()
    val runner = remember { ActionRunner(scope) }
    runner.busy?.let { message ->
        AppDialog(
            onDismissRequest = runner::cancel,
            confirmButton = { ActionButton("Cancel", runner::cancel) },
            text = {
                Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(28.dp), OnDemand)
                    Text(message)
                }
            },
        )
    }
    runner.error?.let { message ->
        AppDialog(
            onDismissRequest = { runner.error = null },
            confirmButton = { ActionButton("OK", { runner.error = null }) },
            text = { Text(message) },
        )
    }
    return runner
}
