package io.github.arkmind.seedy.core.session

import io.github.arkmind.seedy.core.i18n.I18n
import io.github.arkmind.seedy.core.i18n.Lang
import io.github.arkmind.seedy.core.seedy.HomeRow
import io.github.arkmind.seedy.core.seedy.SeedyApi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import org.jellyfin.sdk.api.client.ApiClient
import org.jellyfin.sdk.api.client.extensions.userViewApi
import org.jellyfin.sdk.model.api.BaseItemDto
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference

/**
 * What Home starts from (its list of rows and the libraries), asked for together with the session itself: one trip to
 * the server less before its titles and pictures. Each is given out once, while it's fresh and in the app's language;
 * after that, or when it couldn't be had, Home asks by itself. [words] waits for the app's language: rows have names.
 */
internal class EarlyHome(
    scope: CoroutineScope, words: suspend () -> Unit, askRows: suspend () -> List<HomeRow>, askLibraries: suspend () -> List<BaseItemDto>,
) {
    constructor(scope: CoroutineScope, api: ApiClient, userId: UUID, words: suspend () -> Unit) :
        this(scope, words, { SeedyApi(api).homeRows() }, { api.userViewApi.getUserViews(userId = userId).content.items })

    private class Asked<T>(val lang: Lang, val at: Long, val value: T)

    private val rows = AtomicReference(scope.async { words(); asked(askRows) })
    private val libraries = AtomicReference(scope.async { asked(askLibraries) })

    suspend fun rows(): List<HomeRow>? = take(rows)?.takeIf { it.isNotEmpty() }
    suspend fun libraries(): List<BaseItemDto>? = take(libraries)

    /** The session didn't open. */
    fun cancel() {
        rows.getAndSet(null)?.cancel()
        libraries.getAndSet(null)?.cancel()
    }

    private suspend fun <T> asked(ask: suspend () -> T): Asked<T>? {
        val lang = I18n.lang
        val at = System.nanoTime()
        return runCatching { Asked(lang, at, ask()) }.getOrNull()
    }

    private suspend fun <T> take(from: AtomicReference<Deferred<Asked<T>?>?>): T? =
        from.getAndSet(null)?.await()?.takeIf { it.lang == I18n.lang && System.nanoTime() - it.at < Fresh }?.value

    private companion object {
        const val Fresh = 30_000_000_000L
    }
}
