package app.tandem.player.ui

import app.tandem.player.addons.Episode
import app.tandem.player.addons.Meta
import app.tandem.player.data.AppState
import app.tandem.player.data.Mark
import app.tandem.player.data.Progress
import app.tandem.player.data.continueId
import app.tandem.player.data.watch
import app.tandem.player.data.watchState

/**
 * What Continue watching is built from: the latest video of each film or show that is either partly
 * watched, or an episode that was finished and may have one after it.
 */
fun continueCandidates(state: AppState): List<Progress> = state.progress.filter { p ->
    val mark = state.marks[p.key]
    watchState(p, mark).resume != null || p.finished && (mark == null || mark.watched || p.updatedAt > mark.at)
}.distinctBy { it.continueId }
    .filterNot { it.type == "movie" && it.finished }
    // After one entry per show is picked, so that an older episode doesn't take a removed one's place.
    .filterNot { (state.dismissed[it.continueId] ?: 0) >= it.updatedAt }

/** The first episode after [finished] that is out by [today] and not watched yet. */
fun nextToWatch(meta: Meta, finished: String, state: AppState, today: String): Episode? {
    var e = meta.episodes.firstOrNull { it.id == finished } ?: return null
    while (true) {
        e = meta.after(e, today) ?: return null
        if (!state.watch(e.id).watched) return e
    }
}

/** Ticks a show once every episode that is out has been watched, and unticks it when that stops being so. */
fun AppState.withShowTick(meta: Meta, today: String, now: Long): AppState {
    val out = meta.episodes.filter { it.season > 0 && (it.released == null || it.released <= today) }
    if (out.isEmpty()) return this
    val done = out.all { watch(it.id).watched }
    return if (done == (marks[meta.id]?.watched == true)) this else copy(marks = marks + (meta.id to Mark(done, now)))
}
