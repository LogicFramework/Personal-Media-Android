package ro.personalmedia.pms

import android.app.Application
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.crossfade
import okhttp3.OkHttpClient

/** Pictures use the same client as the API so a locally trusted certificate authority applies to them too. */
object Http {
    @Volatile var client: OkHttpClient = OkHttpClient()
    /** Instance id of the open server: part of every picture's cache key, so one server's artwork is never served for another. */
    @Volatile var scope: String = ""
}

class PmsApplication : Application(), SingletonImageLoader.Factory {
    override fun newImageLoader(context: PlatformContext): ImageLoader =
        ImageLoader.Builder(context)
            .components { add(OkHttpNetworkFetcherFactory(callFactory = { Http.client })) }
            .crossfade(true)
            .build()
}
