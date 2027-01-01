package app.tandem.player.addons

/**
 * Posters put right by hand, by IMDb id, where the catalog's picture is of something else. Add one here
 * when it's reported. Images from TVmaze (tvmaze.com) are shared under CC BY-SA.
 */
private val CORRECTED = mapOf(
    // Star Wars: Clone Wars (2003) had a Korean show's artwork.
    "tt0361243" to "https://static.tvmaze.com/uploads/images/medium_portrait/393/983792.jpg",
)

/** The poster to show for a title: the corrected one if there is one, otherwise the one given. */
fun posterFor(id: String, given: String?): String? = CORRECTED[id] ?: given
