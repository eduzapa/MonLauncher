package mon.launcher.core

import kotlin.random.Random

/** How often the wallpaper changes by itself. Saved by name, so the order can change. */
enum class ChangeEvery(val label: String, minutes: Long) {
    Minute("Every minute", 1),
    Minutes5("Every 5 minutes", 5),
    Minutes10("Every 10 minutes", 10),
    Minutes30("Every 30 minutes", 30),
    Hour("Every hour", 60),
    Day("Every day", 24 * 60);

    val ms = minutes * 60_000L
}

/** Where the wallpaper comes from. Saved by name. */
enum class WallpaperSource(val label: String) {
    Mine("Your wallpapers"),
    Online("Featured wallpapers"),
    Aerial("Aerial Views"),
}

/** Goes through every photo once in a random order, then starts over in a new one. */
data class Rotation(
    val current: String? = null,
    /** Still to come in this round, in order. */
    val upcoming: List<String> = emptyList(),
    val changedAt: Long = 0L,
) {
    /**
     * Time left until the next change, 0 when it's due. Never more than one interval: a TV's clock can
     * start years off after a power cut, until it's online.
     */
    fun waitMs(now: Long, every: ChangeEvery): Long = (changedAt + every.ms - now).coerceIn(0, every.ms)

    /** Moves on to the next of [available]. Null when there's nothing else to show. */
    fun advance(available: List<String>, now: Long, random: Random = Random): Rotation? {
        val others = available.filter { it != current }
        val round = upcoming.filter { it in others }.ifEmpty { others.shuffled(random) }
        return Rotation(round.firstOrNull() ?: return null, round.drop(1), now)
    }

    /** The next photo failed: it goes to the back, so it can't hold up the others. */
    fun postponeNext(): Rotation = copy(upcoming = upcoming.drop(1) + upcoming.take(1))

    /** Offline: the next of the [downloaded] photos. The rest of the round stays for later. Null when there's no other. */
    fun advanceOffline(downloaded: List<String>, now: Long, random: Random = Random): Rotation? {
        val next = advance(downloaded, now, random)?.current ?: return null
        return Rotation(next, upcoming - next, now)
    }
}
