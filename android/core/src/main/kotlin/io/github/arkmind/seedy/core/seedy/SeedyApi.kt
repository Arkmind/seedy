package io.github.arkmind.seedy.core.seedy

import org.jellyfin.sdk.api.client.ApiClient
import org.jellyfin.sdk.api.client.exception.ApiClientException
import org.jellyfin.sdk.api.client.exception.InvalidStatusException
import org.jellyfin.sdk.api.client.extensions.delete
import org.jellyfin.sdk.api.client.extensions.get
import org.jellyfin.sdk.api.client.extensions.post
import org.jellyfin.sdk.model.api.BaseItemDto
import org.jellyfin.sdk.model.api.BaseItemDtoQueryResult
import org.jellyfin.sdk.model.api.ItemFields
import java.util.UUID

/** The Seedy plugin’s endpoints (under /Seedy), called through the signed-in Jellyfin client. */
class SeedyApi(private val api: ApiClient) {
    suspend fun me(): SeedyMe = api.get<SeedyMe>("/Seedy/Me").content

    /** Saves part of the person's settings (playback and subtitles go whole, custom keys merge); returns them all. */
    suspend fun savePrefs(patch: kotlinx.serialization.json.JsonObject): UserPrefs = api.post<UserPrefs>("/Seedy/Me/Prefs", requestBody = patch).content

    /** When the person's password last changed (only the activity log knows; the plugin reads it for everyone). */
    suspend fun passwordState(): PasswordState = api.get<PasswordState>("/Seedy/Me/Password").content

    /** Everywhere the person is signed in (Settings › Profile › Signed in on). */
    suspend fun myDevices(): List<MyDevice> = api.get<MyDevices>("/Seedy/Me/Devices").content.devices

    /** Signs one of the person's other devices out: playback there stops and its token stops working. */
    suspend fun signOutDevice(id: String) {
        api.delete<Unit>("/Seedy/Me/Devices", queryParameters = mapOf("id" to id))
    }

    /** Signs out every device but this one; returns how many. */
    suspend fun signOutOtherDevices(): Int = api.post<SignedOut>("/Seedy/Me/Devices/SignOutOthers").content.signedOut

    /** How many of the person's requests are still open (Settings › My requests). */
    suspend fun openRequests(): Int = api.get<MyRequests>("/Seedy/Requests/Mine").content.open

    suspend fun homeRows(): List<HomeRow> = api.get<HomeRows>("/Seedy/Home").content.rows

    suspend fun featured(): List<FeaturedEntry> = api.get<List<FeaturedEntry>>("/Seedy/Home/Featured").content

    suspend fun top10(): Top10 = api.get<Top10>("/Seedy/Home/Top10").content

    /** Continue watching without the episodes the person moved past (see core/browse/Continue.kt). */
    suspend fun continueWatching(limit: Int, parentId: UUID? = null, fields: List<ItemFields> = emptyList()): List<BaseItemDto> =
        api.get<BaseItemDtoQueryResult>(
            "/Seedy/Home/Continue",
            queryParameters = mapOf("limit" to limit, "parentId" to parentId?.toString(), "fields" to fields.joinToString(",") { it.serialName }),
        ).content.items

    /** Continue watching with Next up mixed in, the title watched last first (Settings · Home screen); older plugins answer 404. */
    suspend fun watching(limit: Int, fields: List<ItemFields> = emptyList()): List<BaseItemDto> =
        api.get<BaseItemDtoQueryResult>(
            "/Seedy/Home/Watching",
            queryParameters = mapOf("limit" to limit, "fields" to fields.joinToString(",") { it.serialName }),
        ).content.items

    /**
     * Next up as the person set it (Settings · Home screen), shows being watched again included; with [seriesId], that
     * show's next episode for its Play button. Older plugins answer 404.
     */
    suspend fun nextUp(limit: Int, seriesId: UUID? = null, fields: List<ItemFields> = emptyList()): List<BaseItemDto> =
        api.get<BaseItemDtoQueryResult>(
            "/Seedy/Home/NextUp",
            queryParameters = mapOf("limit" to limit, "seriesId" to seriesId?.toString(), "fields" to fields.joinToString(",") { it.serialName }),
        ).content.items

    /** What to watch after a movie: the next film of its collection first (John Wick → Chapter 2), then similar titles; older plugins answer 404. */
    suspend fun moviePicks(id: UUID, limit: Int, fields: List<ItemFields> = emptyList()): List<BaseItemDto> =
        api.get<BaseItemDtoQueryResult>(
            "/Seedy/Items/{id}/Picks",
            pathParameters = mapOf("id" to id),
            queryParameters = mapOf("limit" to limit, "fields" to fields.joinToString(",") { it.serialName }),
        ).content.items

    /** Takes a title out of Continue watching (see core/browse/Continue.kt). */
    suspend fun removeFromContinue(id: UUID) {
        api.delete<Unit>("/Seedy/Home/Continue/{id}", mapOf("id" to id))
    }

    /** Which Wrapped years the person has, and this year's while it's December ([tz]: the device's IANA zone). */
    suspend fun wrappedStatus(tz: String): io.github.arkmind.seedy.core.wrapped.WrappedStatus =
        api.get<io.github.arkmind.seedy.core.wrapped.WrappedStatus>("/Seedy/Me/Wrapped", queryParameters = mapOf("tz" to tz)).content

    /** One year's Wrapped. */
    suspend fun wrapped(year: Int, tz: String): io.github.arkmind.seedy.core.wrapped.Wrapped =
        api.get<io.github.arkmind.seedy.core.wrapped.Wrapped>("/Seedy/Me/Wrapped/$year", queryParameters = mapOf("tz" to tz)).content

    /** The furthest story the person reached in their Wrapped, for the admin's "who watched" (the server keeps the max). */
    suspend fun wrappedSeen(year: Int, story: String) {
        api.post<Unit>("/Seedy/Me/Wrapped/$year/Seen", requestBody = io.github.arkmind.seedy.core.wrapped.WrappedSeen(story))
    }

    /** A player moment Wrapped counts (see core/wrapped/Wrapped.kt). */
    suspend fun moment(kind: String, itemId: String?, ms: Long?) {
        api.post<Unit>("/Seedy/Me/Moments", requestBody = io.github.arkmind.seedy.core.wrapped.Moment(kind, itemId, ms))
    }

    companion object {
        /**
         * Asks a server whether it runs Seedy: its public client info, or null for plain Jellyfin (404) and for a
         * plugin whose API this app can't read. When no answer comes, [unanswered] (what was known before).
         */
        suspend fun probe(api: ApiClient, unanswered: SeedyClient? = null): SeedyClient? = try {
            api.get<SeedyClient>("/Seedy/Client").content.takeIf { it.api in SupportedSeedyApi }
        } catch (_: InvalidStatusException) {
            null
        } catch (_: ApiClientException) {
            unanswered
        }
    }
}
