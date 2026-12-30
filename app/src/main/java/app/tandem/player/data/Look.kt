package app.tandem.player.data

import kotlinx.serialization.Serializable

// How this device shows things, and what its remote does. None of it is synced.

@Serializable
enum class ClockSize(val label: String, val sp: Int) { SMALL("Small", 14), MEDIUM("Medium", 18), LARGE("Large", 26), HUGE("Extra large", 36) }

@Serializable
enum class ClockPlace(val label: String) {
    TOP_LEFT("Top left"), TOP_CENTER("Top center"), TOP_RIGHT("Top right"),
    BOTTOM_LEFT("Bottom left"), BOTTOM_RIGHT("Bottom right"),
}

/** How see-through the clock is. */
@Serializable
enum class ClockFade(val label: String, val alpha: Float) { NONE("Solid", 1f), LIGHT("25%", 0.75f), HALF("50%", 0.5f), STRONG("75%", 0.25f) }

@Serializable
enum class TimeStyle(val label: String) { DEVICE("Same as the device"), H12("12-hour"), H24("24-hour") }

@Serializable
enum class PosterSize(val label: String, val scale: Float) { SMALL("Small", 0.8f), MEDIUM("Medium", 1f), LARGE("Large", 1.25f) }

/** A button on the remote that can be given something to do while watching live TV. */
@Serializable
enum class RemoteButton(val label: String) { LEFT("Left"), RIGHT("Right"), HOLD_OK("Hold OK"), MENU("Menu"), OFF("Off") }
