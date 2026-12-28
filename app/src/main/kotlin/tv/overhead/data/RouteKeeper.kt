package tv.overhead.data

import tv.overhead.model.Flying
import tv.overhead.model.Route

/**
 * Decides when a published route has to be looked up again. Aircraft turn around near airports and in holding
 * patterns, so a route has to look wrong for some minutes before it is given up, and right for as long to come back.
 */
class RouteKeeper {
    sealed interface Step {
        data object Keep : Step
        data object Ask : Step
        /** The route that was left out looks right after all. */
        data class Restore(val route: Route) : Step
    }

    private class Note(val doubted: Route?, val askedAt: Long) {
        var wrong = doubted != null
        var since = askedAt
        var checkedAt = askedAt
    }
    private val notes = HashMap<String, Note>()

    /** [asked] is whether there has been an answer for this callsign, and [route] what is shown for it. */
    fun check(callsign: String, asked: Boolean, route: Route?, f: Flying, now: Long): Step {
        if (!asked) return Step.Ask
        // Not listed anywhere: there is nothing to change one's mind about.
        val n = notes[callsign] ?: return Step.Keep
        val r = route ?: n.doubted ?: return Step.Keep
        // Turns do not explain a take-off from somewhere else.
        if (route != null && route.startsElsewhere(f)) return Step.Ask
        val wrong = r.contradictedBy(f)
        if (wrong != n.wrong || now - n.checkedAt > UNSEEN_MS) { n.wrong = wrong; n.since = now }
        n.checkedAt = now
        val settled = now - n.since >= SETTLED_MS
        return when {
            route != null -> if (wrong && settled) Step.Ask else Step.Keep
            !wrong && settled -> Step.Restore(r)
            now - n.askedAt >= AGAIN_MS -> Step.Ask // it may be on its next leg by now
            else -> Step.Keep
        }
    }

    fun answered(callsign: String, a: Routes.Answer, known: Set<String>, now: Long) {
        if (notes.size > 500) notes.keys.retainAll(known)
        if (a.route == null && a.doubted == null) notes.remove(callsign) else notes[callsign] = Note(if (a.route == null) a.doubted else null, now)
    }

    fun restored(callsign: String, now: Long) { notes[callsign] = Note(null, now) }

    companion object {
        const val SETTLED_MS = 180_000L
        const val AGAIN_MS = 600_000L
        private const val UNSEEN_MS = 60_000L
    }
}
