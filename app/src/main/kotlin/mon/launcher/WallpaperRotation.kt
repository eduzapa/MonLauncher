package mon.launcher

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import mon.launcher.core.ChangeEvery
import mon.launcher.core.OnlinePhoto
import mon.launcher.core.OnlinePhotos
import mon.launcher.core.PixelSize
import mon.launcher.core.Rotation
import mon.launcher.core.WallpaperSource
import org.json.JSONArray
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL
import kotlin.coroutines.coroutineContext

/** Where each source's rotation is, and the last online pictures: up to about 40 MB. */
class WallpaperRotation(context: Context) {
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val folder = onlineRoot(context)

    fun load(source: WallpaperSource) = Rotation(
        current = prefs.getString(source.name + CURRENT, null),
        upcoming = prefs.getString(source.name + UPCOMING, null)
            ?.let { json -> runCatching { JSONArray(json).let { a -> List(a.length(), a::getString) } }.getOrNull() }.orEmpty(),
        changedAt = prefs.getLong(source.name + CHANGED_AT, 0L),
    )

    fun save(source: WallpaperSource, rotation: Rotation) {
        prefs.edit()
            .putString(source.name + CURRENT, rotation.current)
            .putString(source.name + UPCOMING, JSONArray(rotation.upcoming).toString())
            .putLong(source.name + CHANGED_AT, rotation.changedAt)
            .apply()
    }

    /** The downloaded picture showing, or null before the first one. */
    fun onlineFile(): File? = load(WallpaperSource.Online).current?.let(::fileFor)?.takeIf { it.exists() }

    /** The picture a [wallpaperVersion] was made from, or null for one of the user's own. */
    fun photoFor(version: String?): OnlinePhoto? {
        val file = File(version?.substringBefore(':') ?: return null)
        return if (file.parentFile == folder) loadPhotos()[file.name.removeSuffix(SUFFIX)] else null
    }

    /**
     * Makes the next online picture the current one, after asking the sites for new ones if they ran out or are a day old.
     * Offline, it's one of the pictures still on the TV; throws if there's no other. One that can't be used is skipped.
     */
    suspend fun nextOnline() = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        var state = load(WallpaperSource.Online)
        try {
            val age = now - prefs.getLong(LISTED_AT, 0L)
            if (state.upcoming.isEmpty() || age !in 0..LIST_AGAIN_AFTER_MS) state = listAgain(state, now)
            repeat(MAX_SKIPS) {
                // Links change, so only a listed picture can be next: with none left, the pictures on the TV are.
                val next = state.advance(state.upcoming, now) ?: throw IOException("No more pictures listed")
                val photo = loadPhotos()[next.current] ?: throw IOException("Unknown picture ${next.current}")
                try {
                    download(photo)
                    save(WallpaperSource.Online, next)
                    forgetOld(next)
                    return@withContext
                } catch (e: UnusableException) {
                    logProblem("Skipped the picture ${photo.url}", e)
                    state = next.copy(current = state.current)
                }
            }
            throw IOException("None of the pictures could be used")
        } catch (e: IOException) {
            state = state.postponeNext()
            save(WallpaperSource.Online, state)
            val next = state.advanceOffline(downloaded().map(::idOf), now) ?: throw e
            logProblem("Showing a picture from before", e)
            save(WallpaperSource.Online, next)
        }
    }

    /** Asks every site at once and mixes about as many of each. One that doesn't answer is left out this time. */
    private suspend fun listAgain(state: Rotation, now: Long): Rotation = coroutineScope {
        fun site(name: String, list: suspend () -> List<OnlinePhoto>) = async {
            try {
                list()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                logProblem("No pictures from $name", e)
                emptyList()
            }
        }
        val have = downloaded().map(::idOf).toSet()
        val found = listOf(
            site("Spotlight") { List(PER_SITE / OnlinePhotos.SPOTLIGHT_BATCH) { OnlinePhotos.parseSpotlight(fetchText(OnlinePhotos.SPOTLIGHT_URL)) }.flatten() },
            site("Chromecast") { OnlinePhotos.parseChromecast(fetchText(OnlinePhotos.CHROMECAST_URL)) },
        ).awaitAll().flatMap { photos -> photos.distinctBy { it.id }.filter { it.id !in have }.shuffled().take(PER_SITE) }.shuffled()
        // Nothing new: go on with what's left from last time, if anything.
        if (found.isEmpty()) return@coroutineScope state
        savePhotos(loadPhotos().filterKeys { it in have } + found.associateBy { it.id })
        prefs.edit().putLong(LISTED_AT, now).apply()
        state.copy(upcoming = found.map { it.id }).also { save(WallpaperSource.Online, it) }
    }

    /** Keeps the newest pictures, for when the TV is offline. */
    private fun forgetOld(state: Rotation) {
        downloaded().sortedByDescending { it.lastModified() }.drop(KEEP).filter { idOf(it) != state.current }.forEach { it.delete() }
        val needed = downloaded().map(::idOf).toSet() + state.upcoming
        savePhotos(loadPhotos().filterKeys { it in needed })
    }

    /** What's known about the listed and the downloaded pictures, by id. */
    private fun loadPhotos(): Map<String, OnlinePhoto> = runCatching {
        val saved = JSONArray(prefs.getString(PHOTOS, "[]"))
        List(saved.length()) { OnlinePhoto.fromJson(saved.getJSONObject(it)) }.associateBy { it.id }
    }.getOrDefault(emptyMap())

    private fun savePhotos(photos: Map<String, OnlinePhoto>) =
        prefs.edit().putString(PHOTOS, JSONArray(photos.values.map { it.toJson() }).toString()).apply()

    private fun downloaded(): List<File> = folder.listFiles { file -> file.name.endsWith(SUFFIX) }.orEmpty().toList()

    private fun idOf(file: File) = file.name.removeSuffix(SUFFIX)

    /** "~" never appears in the name of one of the user's wallpapers, so the two can't be mistaken. */
    private fun fileFor(id: String) = File(folder, id + SUFFIX)

    private suspend fun fetchText(url: String): String =
        ByteArrayOutputStream().also { fetch(url, it, MAX_LIST_BYTES) }.toString("UTF-8")

    private suspend fun download(photo: OnlinePhoto) {
        folder.mkdirs()
        val partial = File(folder, "download.part")
        try {
            partial.outputStream().use { fetch(photo.url, it, MAX_BYTES) }
            // Not by the type the site gives: Microsoft's says "text/plain". A Wi-Fi sign-in page also gets here.
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(partial.path, bounds)
            if (bounds.outWidth <= 0) throw IOException("Not a picture: ${photo.url}")
            // Spotlight's are 4K.
            if (partial.length() > SHRINK_OVER_BYTES) shrink(partial)
            if (!partial.renameTo(fileFor(photo.id))) throw IOException("Couldn't save the picture")
        } finally {
            partial.delete()
        }
    }

    private fun shrink(file: File) {
        val picture = decodeScreenSized(file, PixelSize(1920, 1080), MAX_DECODE_PIXELS) ?: throw UnusableException("Not readable")
        file.outputStream().use { picture.compress(Bitmap.CompressFormat.JPEG, 92, it) }
        picture.recycle()
    }

    private suspend fun fetch(url: String, output: OutputStream, maxBytes: Long) {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.connectTimeout = 10_000
        connection.readTimeout = 15_000
        connection.setRequestProperty("User-Agent", USER_AGENT)
        try {
            val code = connection.responseCode
            // Links stop working after a while.
            if (code in 400..499 && code != HTTP_TOO_MANY) throw UnusableException("HTTP $code")
            if (code != HttpURLConnection.HTTP_OK) throw IOException("HTTP $code")
            var total = 0L
            connection.inputStream.use { input ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    coroutineContext.ensureActive()
                    val read = input.read(buffer)
                    if (read < 0) break
                    total += read
                    if (total > maxBytes) throw UnusableException("Larger than ${maxBytes / 1_000_000} MB")
                    output.write(buffer, 0, read)
                }
            }
            val expected = connection.contentLengthLong
            if (expected >= 0 && total != expected) throw IOException("The download was cut off")
        } finally {
            connection.disconnect()
        }
    }

    /** Something about this one picture, so the next may work. */
    private class UnusableException(message: String) : IOException(message)

    companion object {
        /** Cleared by the launcher reset. */
        const val PREFS = "rotation"
        /** After a failed download, try again this much later. */
        const val RETRY_AFTER_MS = 10 * 60_000L
        private const val CURRENT = "_current"
        private const val UPCOMING = "_upcoming"
        private const val CHANGED_AT = "_changed_at"
        private const val PHOTOS = "photos"
        private const val LISTED_AT = "listed_at"
        private const val SUFFIX = "~online.jpg"
        /** Also brings pictures the sites added, and links that still work. */
        private const val LIST_AGAIN_AFTER_MS = 24 * 60 * 60_000L
        private const val PER_SITE = 24
        private const val KEEP = 40
        private const val MAX_SKIPS = 5
        private const val MAX_BYTES = 15_000_000L
        private const val MAX_LIST_BYTES = 3_000_000L
        private const val SHRINK_OVER_BYTES = 1_200_000L
        private const val HTTP_TOO_MANY = 429
        private const val USER_AGENT = "FeaturedWallpapers/1.0 (Android TV)"

        fun onlineRoot(context: Context) = File(context.filesDir, "online")
    }
}

/** What the rotation is doing, for the panel. */
enum class RotationStatus { Idle, Changing, Failed }

/** Everything the screens need about the rotation. */
class RotationControls(
    /** The online picture showing, or null for one of the user's own. */
    val photo: OnlinePhoto?,
    val status: RotationStatus,
    val onNext: () -> Unit,
)

/** Where the wallpaper comes from and how often it changes, opened from the Wallpaper row in Settings. */
@Composable
fun WallpaperPanel(
    settings: LauncherSettings,
    onChange: (LauncherSettings) -> Unit,
    rotation: RotationControls,
    /** The page with the user's own wallpapers. */
    onOpenOwn: () -> Unit,
    onDismiss: () -> Unit,
) {
    val source = settings.wallpaperSource
    val ownSource = source == WallpaperSource.Mine
    val aerial = source == WallpaperSource.Aerial
    val changeLabel = if (aerial) "Change video" else "Change photo"
    var showEvery by remember { mutableStateOf(false) }
    GlassPanel("Wallpaper", width = 480.dp, onDismiss = onDismiss) {
        val own = remember { FocusRequester() }
        val photos = remember { FocusRequester() }
        val aerialViews = remember { FocusRequester() }
        LaunchedEffect(Unit) { awaitFocus { when (source) {
            WallpaperSource.Mine -> own
            WallpaperSource.Online -> photos
            WallpaperSource.Aerial -> aerialViews
        } } }
        PanelRow(own, onSelect = {
            onChange(settings.copy(wallpaperSource = WallpaperSource.Mine))
            onOpenOwn()
        }) {
            BasicText(WallpaperSource.Mine.label, style = PanelText.row)
            BasicText(if (ownSource) "✓  ›" else "›", style = PanelText.value)
        }
        Choice(WallpaperSource.Online.label, source == WallpaperSource.Online, photos) { onChange(settings.copy(wallpaperSource = WallpaperSource.Online)) }
        Choice(WallpaperSource.Aerial.label, aerial, aerialViews) { onChange(settings.copy(wallpaperSource = WallpaperSource.Aerial)) }
        Box(Modifier.padding(horizontal = 14.dp, vertical = 8.dp).fillMaxWidth().height(1.dp).background(Color.White.copy(alpha = 0.14f)))
        PanelRow(remember { FocusRequester() }, onSelect = { showEvery = true }) {
            BasicText(changeLabel, style = PanelText.row)
            BasicText("${settings.changeEvery?.label ?: NEVER}  ›", style = PanelText.value)
        }
        if (settings.changeEvery != null) {
            PanelRow(remember { FocusRequester() }, onSelect = rotation.onNext) { BasicText(if (aerial) "Next video" else "Next photo", style = PanelText.row) }
        }
        when {
            aerial -> if (rotation.status == RotationStatus.Failed) PanelNote("No videos from Aerial Views. Check that it is installed and has video sources enabled.", Modifier.padding(top = 6.dp))
            ownSource -> if (settings.changeEvery != null) PanelNote("Needs at least two photos. Videos aren't included.", Modifier.padding(top = 6.dp))
            rotation.status == RotationStatus.Failed -> PanelNote("Couldn't get a photo. Check the internet connection.", Modifier.padding(top = 6.dp))
            rotation.photo == null -> PanelNote("Getting a photo…", Modifier.padding(top = 6.dp))
        }
    }
    if (showEvery) {
        // Online photos always change. To keep one wallpaper, there are the user's own.
        val choices = (if (ownSource) listOf(null) else emptyList()) + ChangeEvery.entries
        GlassPanel(changeLabel, width = 320.dp, onDismiss = { showEvery = false }) {
            val requesters = remember { choices.map { FocusRequester() } }
            LaunchedEffect(Unit) { awaitFocus { requesters[choices.indexOf(settings.changeEvery)] } }
            choices.forEachIndexed { i, every ->
                Choice(every?.label ?: NEVER, every == settings.changeEvery, requesters[i]) {
                    onChange(when (source) {
                        WallpaperSource.Mine -> settings.copy(ownEvery = every)
                        WallpaperSource.Online -> settings.copy(onlineEvery = requireNotNull(every))
                        WallpaperSource.Aerial -> settings.copy(aerialEvery = requireNotNull(every))
                    })
                    showEvery = false
                }
            }
        }
    }
}

private const val NEVER = "Never"
