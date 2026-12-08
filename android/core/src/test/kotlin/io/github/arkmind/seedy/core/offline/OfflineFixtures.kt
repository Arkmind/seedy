package io.github.arkmind.seedy.core.offline

import org.jellyfin.sdk.model.api.BaseItemDto
import org.jellyfin.sdk.model.api.BaseItemKind
import org.jellyfin.sdk.model.api.UserItemDataDto
import java.util.UUID

internal val showA: UUID = UUID(1, 0)
internal val showB: UUID = UUID(2, 0)
internal val seasonA1: UUID = UUID(1, 1)

internal fun movie(n: Long, played: Boolean = false) = BaseItemDto(
    id = UUID(0, n), type = BaseItemKind.MOVIE, name = "Movie $n", runTimeTicks = 72_000_000_000,
    userData = UserItemDataDto(playbackPositionTicks = 0, playCount = 0, isFavorite = false, played = played, key = "", itemId = UUID(0, n)),
)

internal fun episode(series: UUID, season: Int, n: Int, played: Boolean = false) = BaseItemDto(
    id = UUID(series.mostSignificantBits, (season * 100 + n).toLong()), type = BaseItemKind.EPISODE, name = "Episode $n",
    seriesId = series, seriesName = "Show ${series.mostSignificantBits}", seasonId = UUID(series.mostSignificantBits, season.toLong()),
    parentIndexNumber = season, indexNumber = n, runTimeTicks = 30_000_000_000,
    userData = UserItemDataDto(playbackPositionTicks = 0, playCount = 0, isFavorite = false, played = played, key = "", itemId = UUID(0, 0)),
)

internal fun entry(item: BaseItemDto, state: OfflineState = OfflineState.Done, smart: Boolean = false, size: Long = 1_000_000_000, doneAt: Long = 0) = OfflineEntry(
    itemId = item.id.toString(), item = item, state = state, smart = smart, size = size, doneAt = doneAt,
    series = item.seriesId?.let { BaseItemDto(id = it, type = BaseItemKind.SERIES, name = item.seriesName) },
    season = item.seasonId?.let { BaseItemDto(id = it, type = BaseItemKind.SEASON, name = "Season ${item.parentIndexNumber}", indexNumber = item.parentIndexNumber) },
)
