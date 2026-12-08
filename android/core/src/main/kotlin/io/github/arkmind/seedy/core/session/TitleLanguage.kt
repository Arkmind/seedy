package io.github.arkmind.seedy.core.session

import io.github.arkmind.seedy.core.i18n.I18n
import okhttp3.Interceptor
import okhttp3.Response

/**
 * Titles in the profile's language: Seedy's server swaps the names and descriptions of movies, shows and episodes
 * (Jellyfin keeps one language per library) for the requests that say which language the app shows.
 */
object TitleLanguage : Interceptor {
    const val HEADER = "X-Seedy-Language"

    /** A query parameter for the library's own text: the metadata editor saves back what it loads. */
    const val ORIGINAL = "seedyOriginal"

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        if (request.url.queryParameter(ORIGINAL) != null) {
            return chain.proceed(request.newBuilder().url(request.url.newBuilder().removeAllQueryParameters(ORIGINAL).build()).build())
        }
        return chain.proceed(request.newBuilder().header(HEADER, I18n.lang.code).build())
    }
}
