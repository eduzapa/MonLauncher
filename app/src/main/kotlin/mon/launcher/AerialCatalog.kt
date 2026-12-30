package mon.launcher

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.net.Uri
import android.os.IBinder
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import tv.projectivy.plugin.wallpaperprovider.api.Event
import tv.projectivy.plugin.wallpaperprovider.api.IWallpaperProviderService
import tv.projectivy.plugin.wallpaperprovider.api.WallpaperType
import java.io.IOException

/** Pulls a round of videos from the installed Aerial Views wallpaper service. */
internal class AerialCatalog(private val context: Context) {
    private val pending = ArrayDeque<Uri>()

    suspend fun next(current: Uri?): Uri {
        if (pending.isEmpty()) {
            val videos = loadVideos().shuffled()
            pending.addAll(videos.filterNot { it == current })
            if (pending.isEmpty()) pending.addAll(videos)
        }
        return pending.removeFirstOrNull() ?: throw IOException("Aerial Views returned no playable videos")
    }

    private suspend fun loadVideos(): List<Uri> {
        val service = CompletableDeferred<IWallpaperProviderService>()
        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName, binder: IBinder) {
                service.complete(IWallpaperProviderService.Stub.asInterface(binder))
            }

            override fun onServiceDisconnected(name: ComponentName) {
                service.completeExceptionally(IOException("Aerial Views disconnected"))
            }

            override fun onNullBinding(name: ComponentName) {
                service.completeExceptionally(IOException("Aerial Views did not provide a wallpaper service"))
            }
        }
        val intent = Intent("tv.projectivy.plugin.WALLPAPER_PROVIDER").setComponent(
            ComponentName(
                "com.neilturner.aerialviews",
                "com.neilturner.aerialviews.services.projectivy.WallpaperProviderService",
            ),
        )
        if (!context.bindService(intent, connection, Context.BIND_AUTO_CREATE)) {
            throw IOException("Aerial Views is missing or does not support wallpaper providers")
        }
        try {
            val provider = withTimeout(5_000) { service.await() }
            return withContext(Dispatchers.IO) {
                provider.getWallpapers(Event.TimeElapsed).orEmpty().asSequence()
                    .filter { it.type == WallpaperType.VIDEO }
                    .map { Uri.parse(it.uri) }
                    .filter { it.scheme == "https" || it.scheme == "content" }
                    .distinct()
                    .toList()
            }
        } finally {
            context.unbindService(connection)
        }
    }
}
