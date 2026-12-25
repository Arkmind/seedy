package io.github.arkmind.seedy

import android.app.ActivityManager
import android.app.Application
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.disk.DiskCache
import coil3.disk.directory
import coil3.memory.MemoryCache
import coil3.bitmapFactoryMaxParallelism
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.crossfade
import io.github.arkmind.seedy.core.SeedyCore
import io.github.arkmind.seedy.core.isTelevision
import io.github.arkmind.seedy.core.notify.CoreOwner
import okhttp3.Dispatcher

class SeedyApp : Application(), CoreOwner, SingletonImageLoader.Factory {
    override lateinit var core: SeedyCore
        private set

    override fun onCreate() {
        super.onCreate()
        core = SeedyCore(this, BuildConfig.VERSION_NAME)
    }

    /**
     * Every picture's loader. It uses the API's open connections but its own queue, so a wall of posters doesn't hold the
     * next page's requests back; a slow picture doesn't count as the server being away either (no ServerReach here). On
     * four cores or fewer (most TV boxes) two pictures decode at a time, which leaves the others to the screen.
     * What's downloaded is kept on 2% of the free space, and no less than 64 MB: small TV boxes would fetch the same
     * pictures again at each change of profile. On a TV, a picture that wasn't at hand fades in, and more of them stay at
     * hand ([tvPictures]).
     */
    override fun newImageLoader(context: PlatformContext): ImageLoader {
        val http = core.http.newBuilder().dispatcher(Dispatcher().apply { maxRequestsPerHost = 8 }).build()
        return ImageLoader.Builder(context)
            .components { add(OkHttpNetworkFetcherFactory(http)) }
            .bitmapFactoryMaxParallelism(if (Runtime.getRuntime().availableProcessors() <= 4) 2 else 4)
            .diskCache {
                DiskCache.Builder().directory(cacheDir.resolve("coil3_disk_cache")).maxSizePercent(0.02).minimumMaxSizeBytes(64L * 1024 * 1024).build()
            }
            .apply {
                if (isTelevision()) {
                    crossfade(160)
                    memoryCache { MemoryCache.Builder().maxSizeBytes(tvPictures()).build() }
                }
            }
            .build()
    }

    /**
     * How many bytes of decoded pictures a TV keeps. Coil's own measure is a part of the app's Java heap, 19 MB on a
     * small box: about four of Home's backdrops, so moving along one row threw out the cards of the rows above, decoded
     * again on the way back up. The pictures aren't in that heap: a twentieth of the TV's memory is 48 MB of 1 GB.
     */
    private fun tvPictures(): Long {
        val memory = ActivityManager.MemoryInfo().also { getSystemService(ActivityManager::class.java).getMemoryInfo(it) }
        return (memory.totalMem / 20).coerceIn(40L * 1024 * 1024, 96L * 1024 * 1024)
    }
}
