using System;
using System.Collections.Generic;
using System.Text.Json.Serialization;
using Jellyfin.Plugin.Seedy.Services;
using MediaBrowser.Model.Dto;

namespace Jellyfin.Plugin.Seedy.Api;

// Wire types for /Seedy/*. Names are camelCase to match web/src/api/seedy.ts; Jellyfin's own
// BaseItemDto stays PascalCase inside them. Jellyfin binds JSON case-sensitively, hence the attributes.

#pragma warning disable SA1402, SA1649, CA1002, CA2227, SA1600

public sealed class BrandingDto
{
    [JsonPropertyName("name")] public string Name { get; set; } = "Seedy";
    [JsonPropertyName("accent")] public string Accent { get; set; } = "#ff9fff";
    [JsonPropertyName("hasLogo")] public bool HasLogo { get; set; }
    [JsonPropertyName("logoVersion")] public string LogoVersion { get; set; } = "0";
    [JsonPropertyName("signInBackground")] public string SignInBackground { get; set; } = "backdrops";
    [JsonPropertyName("logoFileName")] [JsonIgnore(Condition = JsonIgnoreCondition.WhenWritingNull)] public string? LogoFileName { get; set; }

    /// <summary>Gets or sets the plugin version ("0.1.0"); only on the public /Seedy/Client answer.</summary>
    [JsonPropertyName("version")] [JsonIgnore(Condition = JsonIgnoreCondition.WhenWritingNull)] public string? Version { get; set; }

    /// <summary>Gets or sets the API contract the apps check (<see cref="ConfigMapper.ApiLevel"/>); only on /Seedy/Client.</summary>
    [JsonPropertyName("api")] [JsonIgnore(Condition = JsonIgnoreCondition.WhenWritingNull)] public int? Api { get; set; }
}

public sealed class PlaybackPrefsDto
{
    [JsonPropertyName("skipIntro")] public string SkipIntro { get; set; } = "button";
    [JsonPropertyName("skipRecap")] public string SkipRecap { get; set; } = "button";
    [JsonPropertyName("skipCredits")] public string SkipCredits { get; set; } = "button";
    [JsonPropertyName("autoPlayNext")] public bool AutoPlayNext { get; set; } = true;
    [JsonPropertyName("upNextSeconds")] public int UpNextSeconds { get; set; } = 15;
    [JsonPropertyName("moviePicksSeconds")] public int MoviePicksSeconds { get; set; } = 15;
    [JsonPropertyName("seekBackSeconds")] public int SeekBackSeconds { get; set; } = 10;
    [JsonPropertyName("seekForwardSeconds")] public int SeekForwardSeconds { get; set; } = 30;
    [JsonPropertyName("pauseScreenSeconds")] public int PauseScreenSeconds { get; set; } = 10;
    [JsonPropertyName("maxQuality")] public string MaxQuality { get; set; } = "auto";
}

public sealed class SubtitlePrefsDto
{
    [JsonPropertyName("size")] public string Size { get; set; } = "M";
    [JsonPropertyName("lift")] public bool Lift { get; set; } = true;
}

public sealed class HomeRowPrefDto
{
    [JsonPropertyName("kind")] public string Kind { get; set; } = string.Empty;
    [JsonPropertyName("enabled")] public bool Enabled { get; set; } = true;
    [JsonPropertyName("count")] [JsonIgnore(Condition = JsonIgnoreCondition.WhenWritingNull)] public int? Count { get; set; }
    [JsonPropertyName("pinned")] public bool Pinned { get; set; }
}

public sealed class PrivacyPrefsDto
{
    [JsonPropertyName("personalRecs")] public bool PersonalRecs { get; set; } = true;
    [JsonPropertyName("countInTop10")] public bool CountInTop10 { get; set; } = true;
}

public sealed class UserPrefsDto
{
    [JsonPropertyName("playback")] public PlaybackPrefsDto Playback { get; set; } = new();
    [JsonPropertyName("subtitles")] public SubtitlePrefsDto Subtitles { get; set; } = new();
    [JsonPropertyName("adaptRowOrder")] public bool AdaptRowOrder { get; set; } = true;
    [JsonPropertyName("hiddenRows")] public List<string> HiddenRows { get; set; } = [];
    [JsonPropertyName("hiddenSeeds")] public List<string> HiddenSeeds { get; set; } = [];
    [JsonPropertyName("volume")] public double? Volume { get; set; }
    [JsonPropertyName("rowOrder")] public string RowOrder { get; set; } = "auto";
    [JsonPropertyName("rows")] public List<HomeRowPrefDto> Rows { get; set; } = [];
    [JsonPropertyName("privacy")] public PrivacyPrefsDto Privacy { get; set; } = new();
    [JsonPropertyName("notifyRequests")] public bool NotifyRequests { get; set; } = true;
    [JsonPropertyName("custom")] public Dictionary<string, System.Text.Json.JsonElement> Custom { get; set; } = [];
}

/// <summary>A partial preferences update: only fields present are applied.</summary>
public sealed class UserPrefsPatch
{
    [JsonPropertyName("playback")] public PlaybackPrefsDto? Playback { get; set; }
    [JsonPropertyName("subtitles")] public SubtitlePrefsDto? Subtitles { get; set; }
    [JsonPropertyName("adaptRowOrder")] public bool? AdaptRowOrder { get; set; }
    [JsonPropertyName("hiddenRows")] public List<string>? HiddenRows { get; set; }
    [JsonPropertyName("hiddenSeeds")] public List<string>? HiddenSeeds { get; set; }
    [JsonPropertyName("volume")] public double? Volume { get; set; }
    [JsonPropertyName("rowOrder")] public string? RowOrder { get; set; }
    [JsonPropertyName("rows")] public List<HomeRowPrefDto>? Rows { get; set; }
    [JsonPropertyName("privacy")] public PrivacyPrefsDto? Privacy { get; set; }
    [JsonPropertyName("notifyRequests")] public bool? NotifyRequests { get; set; }
    /// <summary>Gets or sets keys to merge into the custom bag; a JSON null removes a key.</summary>
    [JsonPropertyName("custom")] public Dictionary<string, System.Text.Json.JsonElement>? Custom { get; set; }
}

public sealed class RequestsFeaturesDto
{
    [JsonPropertyName("connected")] public bool Connected { get; set; }
    [JsonPropertyName("discover")] public bool Discover { get; set; }
    [JsonPropertyName("upcomingMovies")] public bool UpcomingMovies { get; set; }
    [JsonPropertyName("requestButtons")] public bool RequestButtons { get; set; }
    [JsonPropertyName("requestInSearch")] public bool RequestInSearch { get; set; }
    [JsonPropertyName("canRequest")] public bool CanRequest { get; set; }
    [JsonPropertyName("allow4k")] public bool Allow4k { get; set; }
    [JsonPropertyName("seerrUrl")] public string? SeerrUrl { get; set; }
    [JsonPropertyName("account")] public SeerrAccountRefDto? Account { get; set; }
}

/// <summary>The person's own Seerr account, as their settings show it.</summary>
public sealed class SeerrAccountRefDto
{
    [JsonPropertyName("name")] public string Name { get; set; } = string.Empty;

    /// <summary>Gets or sets how it was linked: "jellyfin" (Seerr's Jellyfin sign-in) or "manual" (by an admin).</summary>
    [JsonPropertyName("linkedBy")] public string LinkedBy { get; set; } = "jellyfin";
}

public sealed class PasswordStateDto
{
    [JsonPropertyName("changedAt")] public DateTime? ChangedAt { get; set; }
}

/// <summary>Settings › Devices: everywhere the person is signed in.</summary>
public sealed class MyDevicesDto
{
    [JsonPropertyName("devices")] public List<MyDeviceDto> Devices { get; set; } = new();
}

public sealed class MyDeviceDto
{
    [JsonPropertyName("id")] public string Id { get; set; } = string.Empty;

    /// <summary>Gets or sets the name people know it by: the admin's custom name, else the one the app reported.</summary>
    [JsonPropertyName("name")] public string Name { get; set; } = string.Empty;

    /// <summary>Gets or sets the name the app reported ("Firefox on Linux", "Pixel 9").</summary>
    [JsonPropertyName("reportedName")] public string ReportedName { get; set; } = string.Empty;

    [JsonPropertyName("appName")] public string AppName { get; set; } = string.Empty;
    [JsonPropertyName("appVersion")] public string AppVersion { get; set; } = string.Empty;

    /// <summary>Gets or sets when this sign-in started (UTC).</summary>
    [JsonPropertyName("signedInAt")] public DateTime SignedInAt { get; set; }

    /// <summary>Gets or sets when the device first showed up for this person (UTC).</summary>
    [JsonPropertyName("firstSeenAt")] public DateTime FirstSeenAt { get; set; }

    [JsonPropertyName("lastActiveAt")] public DateTime? LastActiveAt { get; set; }

    /// <summary>Gets or sets the last address it connected from, when known.</summary>
    [JsonPropertyName("ip")] public string? Ip { get; set; }

    /// <summary>Gets or sets "home" (inside the server's local network), "away", or null when the address is unknown.</summary>
    [JsonPropertyName("network")] public string? Network { get; set; }

    /// <summary>Gets or sets a value indicating whether the request came from this device.</summary>
    [JsonPropertyName("current")] public bool Current { get; set; }

    /// <summary>Gets or sets a value indicating whether it is in use right now.</summary>
    [JsonPropertyName("active")] public bool Active { get; set; }

    /// <summary>Gets or sets a value indicating whether it first showed up in the last week.</summary>
    [JsonPropertyName("isNew")] public bool IsNew { get; set; }

    [JsonPropertyName("playing")] public MyDevicePlayingDto? Playing { get; set; }
}

public sealed class MyDevicePlayingDto
{
    [JsonPropertyName("itemId")] public string ItemId { get; set; } = string.Empty;

    /// <summary>Gets or sets the series for an episode, the item's own name otherwise.</summary>
    [JsonPropertyName("title")] public string Title { get; set; } = string.Empty;

    [JsonPropertyName("type")] public string Type { get; set; } = string.Empty;
    [JsonPropertyName("season")] public int? Season { get; set; }
    [JsonPropertyName("episode")] public int? Episode { get; set; }
    [JsonPropertyName("paused")] public bool Paused { get; set; }
}

/// <summary>Settings › API keys: the person's keys.</summary>
public sealed class MyApiKeysDto
{
    [JsonPropertyName("keys")] public List<MyApiKeyDto> Keys { get; set; } = new();

    /// <summary>Gets or sets how many keys a profile can hold.</summary>
    [JsonPropertyName("max")] public int Max { get; set; }
}

public sealed class MyApiKeyDto
{
    [JsonPropertyName("id")] public string Id { get; set; } = string.Empty;
    [JsonPropertyName("name")] public string Name { get; set; } = string.Empty;

    /// <summary>Gets or sets the key's last four characters; the key itself is only shown when made.</summary>
    [JsonPropertyName("last4")] public string Last4 { get; set; } = string.Empty;
    [JsonPropertyName("createdAt")] public DateTime CreatedAt { get; set; }

    /// <summary>Gets or sets when it stops working; null for never.</summary>
    [JsonPropertyName("expiresAt")] public DateTime? ExpiresAt { get; set; }

    /// <summary>Gets or sets when it last reached the server (to a few minutes); null if never.</summary>
    [JsonPropertyName("lastUsedAt")] public DateTime? LastUsedAt { get; set; }
}

/// <summary>A key just made: the only time its token is given out.</summary>
public sealed class NewApiKeyDto
{
    [JsonPropertyName("key")] public MyApiKeyDto Key { get; set; } = new();
    [JsonPropertyName("token")] public string Token { get; set; } = string.Empty;
}

public sealed class NewApiKeyBody
{
    [JsonPropertyName("name")] public string? Name { get; set; }

    /// <summary>Gets or sets how long it lasts: "30d", "1m", "6m", "1y" or "never".</summary>
    [JsonPropertyName("expires")] public string? Expires { get; set; }
}

public sealed class SignedOutDto
{
    [JsonPropertyName("signedOut")] public int SignedOut { get; set; }
}

public sealed class MeDto
{
    [JsonPropertyName("isAdmin")] public bool IsAdmin { get; set; }
    [JsonPropertyName("branding")] public BrandingDto Branding { get; set; } = new();
    [JsonPropertyName("prefs")] public UserPrefsDto Prefs { get; set; } = new();
    [JsonPropertyName("defaults")] public PlaybackPrefsDto Defaults { get; set; } = new();
    [JsonPropertyName("requests")] public RequestsFeaturesDto Requests { get; set; } = new();
    [JsonPropertyName("media")] public MediaFeaturesDto Media { get; set; } = new();
    [JsonPropertyName("historyEnabled")] public bool HistoryEnabled { get; set; }

    /// <summary>Gets or sets the admin's Home rows as this person can have them (unavailable ones switched off).</summary>
    [JsonPropertyName("homeRows")] public List<HomeRowSettingDto> HomeRows { get; set; } = [];
    [JsonPropertyName("pluginVersion")] public string PluginVersion { get; set; } = "0.1.0";

    /// <summary>Gets or sets a value indicating whether the request's token belongs to another app or device (Seedy
    /// picked up Jellyfin web's sign-in): the web app then trades it through POST /Seedy/Me/Token.</summary>
    [JsonPropertyName("borrowedToken")] public bool BorrowedToken { get; set; }

    /// <summary>Gets a value indicating whether this Seedy keeps watchlists (/Seedy/Me/Watchlist); older plugins leave it out.</summary>
    [JsonPropertyName("watchlist")] public bool Watchlist { get; } = true;
}

public sealed class HomeRowDto : IHasTitleNames
{
    [JsonPropertyName("id")] public string Id { get; set; } = string.Empty;
    [JsonPropertyName("kind")] public string Kind { get; set; } = string.Empty;
    [JsonPropertyName("title")] public string? Title { get; set; }
    [JsonPropertyName("seedId")] public string? SeedId { get; set; }
    [JsonPropertyName("seedName")] public string? SeedName { get; set; }
    [JsonPropertyName("genre")] public string? Genre { get; set; }
    [JsonPropertyName("libraryId")] public string? LibraryId { get; set; }
    [JsonPropertyName("libraryName")] public string? LibraryName { get; set; }
    [JsonPropertyName("collectionType")] public string? CollectionType { get; set; }
    [JsonPropertyName("collectionId")] public string? CollectionId { get; set; }

    public void UseNames(Func<Guid, string?> nameOf)
    {
        if (Guid.TryParse(SeedId, out var id) && nameOf(id) is { } name)
        {
            SeedName = name;
        }
    }
}

public sealed class HomeDto
{
    [JsonPropertyName("rows")] public List<HomeRowDto> Rows { get; set; } = [];
}

public sealed class FeaturedEntryDto : IHasTitleNames
{
    [JsonPropertyName("item")] public BaseItemDto Item { get; set; } = null!;
    [JsonPropertyName("reason")] public string Reason { get; set; } = string.Empty;
    /// <summary>Gets or sets the recent watch a recommendation is like ("Because you watched …"); the reason stays for older apps.</summary>
    [JsonPropertyName("because")] public string? Because { get; set; }
    /// <summary>Gets or sets the id of that recent watch, to name it in the app's language.</summary>
    [JsonIgnore] public Guid? BecauseId { get; set; }
    [JsonPropertyName("play")] public BaseItemDto? Play { get; set; }

    public void UseNames(Func<Guid, string?> nameOf)
    {
        if (Because is not null && BecauseId is { } id && nameOf(id) is { } name)
        {
            Because = name;
        }
    }
}

public sealed class Top10EntryDto
{
    [JsonPropertyName("item")] public BaseItemDto Item { get; set; } = null!;
    [JsonPropertyName("profiles")] public int Profiles { get; set; }
    [JsonPropertyName("plays")] public int Plays { get; set; }
}

public sealed class Top10Dto
{
    [JsonPropertyName("items")] public List<Top10EntryDto> Items { get; set; } = [];
    [JsonPropertyName("quiet")] public bool Quiet { get; set; }
}

public sealed class OriginBody
{
    [JsonPropertyName("itemId")] public string ItemId { get; set; } = string.Empty;
    [JsonPropertyName("row")] public string Row { get; set; } = string.Empty;
}

public sealed class TokenDto
{
    [JsonPropertyName("accessToken")] public string AccessToken { get; set; } = string.Empty;
}

public sealed class DecoderBody
{
    [JsonPropertyName("itemId")] public string ItemId { get; set; } = string.Empty;
    [JsonPropertyName("onClient")] public bool OnClient { get; set; }
}

public sealed class DecoderDto
{
    [JsonPropertyName("deviceId")] public string DeviceId { get; set; } = string.Empty;
    [JsonPropertyName("itemId")] public string ItemId { get; set; } = string.Empty;
}

public sealed class LoadedDto
{
    /// <summary>Gets or sets "sent" (bytes of the file, direct play) or "converted" (how far ffmpeg got).</summary>
    [JsonPropertyName("kind")] public string Kind { get; set; } = "sent";
    [JsonPropertyName("deviceId")] public string DeviceId { get; set; } = string.Empty;
    [JsonPropertyName("ip")] public string Ip { get; set; } = string.Empty;
    [JsonPropertyName("itemId")] public string ItemId { get; set; } = string.Empty;
    [JsonPropertyName("start")] public double Start { get; set; }
    [JsonPropertyName("end")] public double End { get; set; }
}

public sealed class WatchlistDto
{
    [JsonPropertyName("items")] public List<WatchlistEntryDto> Items { get; set; } = [];
}

/// <summary>A watchlist entry: a library title (`item`), or a title from Requests that isn't on the server yet (`title`).</summary>
public sealed class WatchlistEntryDto
{
    /// <summary>Gets or sets the entry's key: the item id, or "movie:123" / "tv:123".</summary>
    [JsonPropertyName("key")] public string Key { get; set; } = string.Empty;
    [JsonPropertyName("addedAt")] public DateTime AddedAt { get; set; }
    [JsonPropertyName("item")] [JsonIgnore(Condition = JsonIgnoreCondition.WhenWritingNull)] public BaseItemDto? Item { get; set; }
    [JsonPropertyName("title")] [JsonIgnore(Condition = JsonIgnoreCondition.WhenWritingNull)] public SeerrItemDto? Title { get; set; }
}

/// <summary>What's on a watchlist, for lighting bookmarks: library item ids, and every TMDB title as "movie:123" / "tv:123".</summary>
public sealed class WatchlistKeysDto
{
    [JsonPropertyName("itemIds")] public List<string> ItemIds { get; set; } = [];
    [JsonPropertyName("titles")] public List<string> Titles { get; set; } = [];
}

/// <summary>What a title from Requests shows on the watchlist until it reaches the server.</summary>
public sealed class WatchlistTitleBody
{
    [JsonPropertyName("title")] public string? Title { get; set; }
    [JsonPropertyName("year")] public string? Year { get; set; }
    [JsonPropertyName("posterPath")] public string? PosterPath { get; set; }
}

/// <summary>Where an added title went on the watchlist.</summary>
public sealed class WatchlistAddedDto
{
    [JsonPropertyName("key")] public string Key { get; set; } = string.Empty;
}

public sealed class HistoryEntryDto : IHasTitleNames
{
    [JsonPropertyName("id")] public string Id { get; set; } = string.Empty;
    [JsonPropertyName("itemId")] public string ItemId { get; set; } = string.Empty;
    [JsonPropertyName("titleId")] public string TitleId { get; set; } = string.Empty;
    [JsonPropertyName("titleName")] public string TitleName { get; set; } = string.Empty;
    [JsonPropertyName("itemName")] public string ItemName { get; set; } = string.Empty;
    [JsonPropertyName("itemType")] public string ItemType { get; set; } = string.Empty;
    [JsonPropertyName("item")] public BaseItemDto? Item { get; set; }
    [JsonPropertyName("startedAt")] public DateTime StartedAt { get; set; }
    [JsonPropertyName("stoppedAt")] public DateTime? StoppedAt { get; set; }
    [JsonPropertyName("positionTicks")] public long PositionTicks { get; set; }
    [JsonPropertyName("runtimeTicks")] public long RuntimeTicks { get; set; }
    [JsonPropertyName("finished")] public bool Finished { get; set; }
    [JsonPropertyName("deviceName")] public string? DeviceName { get; set; }
    [JsonPropertyName("client")] public string? Client { get; set; }
    [JsonPropertyName("hidden")] public bool Hidden { get; set; }

    public void UseNames(Func<Guid, string?> nameOf)
    {
        if (Guid.TryParse(TitleId, out var title) && nameOf(title) is { } titleName)
        {
            TitleName = titleName;
        }

        if (Guid.TryParse(ItemId, out var item) && nameOf(item) is { } itemName)
        {
            ItemName = itemName;
        }
    }
}

public sealed class HistoryDto
{
    [JsonPropertyName("items")] public List<HistoryEntryDto> Items { get; set; } = [];
    [JsonPropertyName("total")] public int Total { get; set; }
}

public sealed class HistoryOptionsDto
{
    [JsonPropertyName("years")] public List<int> Years { get; set; } = [];
    [JsonPropertyName("devices")] public List<string> Devices { get; set; } = [];
}

public sealed class HiddenBody
{
    [JsonPropertyName("hidden")] public bool Hidden { get; set; }
}

public class SeerrItemDto
{
    [JsonPropertyName("tmdbId")] public int TmdbId { get; set; }
    [JsonPropertyName("mediaType")] public string MediaType { get; set; } = "movie";
    [JsonPropertyName("title")] public string Title { get; set; } = string.Empty;
    [JsonPropertyName("year")] public string? Year { get; set; }
    [JsonPropertyName("rating")] public double? Rating { get; set; }
    [JsonPropertyName("posterPath")] public string? PosterPath { get; set; }
    [JsonPropertyName("backdropPath")] public string? BackdropPath { get; set; }
    [JsonPropertyName("overview")] public string? Overview { get; set; }
    [JsonPropertyName("status")] public string Status { get; set; } = "none";
    [JsonPropertyName("requestedBy")] public string? RequestedBy { get; set; }
    [JsonPropertyName("requestedByMe")] public bool RequestedByMe { get; set; }
    [JsonPropertyName("jellyfinItemId")] public string? JellyfinItemId { get; set; }
}

public sealed class SeerrUpcomingDto : SeerrItemDto
{
    /// <summary>Gets or sets the release day as yyyy-MM-dd (a calendar date, not a moment).</summary>
    [JsonPropertyName("releaseDate")] public string ReleaseDate { get; set; } = string.Empty;
    [JsonPropertyName("releaseKind")] public string? ReleaseKind { get; set; }
}

public sealed class SeerrCastDto
{
    [JsonPropertyName("id")] public int Id { get; set; }
    [JsonPropertyName("name")] public string Name { get; set; } = string.Empty;
    [JsonPropertyName("character")] public string? Character { get; set; }
    [JsonPropertyName("profilePath")] public string? ProfilePath { get; set; }
}

public sealed class SeerrCrewDto
{
    [JsonPropertyName("name")] public string Name { get; set; } = string.Empty;
    [JsonPropertyName("job")] public string Job { get; set; } = string.Empty;
}

/* One Seerr request: the title, who asked and when, and where it is now. A series request's status is its seasons'
   (available once the requested seasons are in), not the whole show's. */
public sealed class RequestDto : SeerrItemDto
{
    [JsonPropertyName("requestId")] public int RequestId { get; set; }
    [JsonPropertyName("requestedAt")] public DateTime RequestedAt { get; set; }
    [JsonPropertyName("requestStatus")] public string RequestStatus { get; set; } = "pending";
    [JsonPropertyName("seasons")] [JsonIgnore(Condition = JsonIgnoreCondition.WhenWritingNull)] public List<int>? Seasons { get; set; }
    [JsonPropertyName("is4k")] public bool Is4k { get; set; }
    [JsonPropertyName("availableAt")] [JsonIgnore(Condition = JsonIgnoreCondition.WhenWritingNull)] public DateTime? AvailableAt { get; set; }

    /* When the request last changed (approved, declined…). */
    [JsonPropertyName("updatedAt")] [JsonIgnore(Condition = JsonIgnoreCondition.WhenWritingNull)] public DateTime? UpdatedAt { get; set; }

    /* What Sonarr/Radarr are downloading for it right now. */
    [JsonPropertyName("download")] [JsonIgnore(Condition = JsonIgnoreCondition.WhenWritingNull)] public RequestDownloadDto? Download { get; set; }

    /* Requested seasons that haven't started airing (they download once they do). */
    [JsonPropertyName("unaired")] [JsonIgnore(Condition = JsonIgnoreCondition.WhenWritingNull)] public List<int>? Unaired { get; set; }

    /* A movie's home release (yyyy-MM-dd) when it's still ahead. */
    [JsonPropertyName("releaseDate")] [JsonIgnore(Condition = JsonIgnoreCondition.WhenWritingNull)] public string? ReleaseDate { get; set; }
}

public sealed class RequestDownloadDto
{
    /* 0–1 over everything downloading for the request. */
    [JsonPropertyName("fraction")] public double Fraction { get; set; }
    /* Set when every download belongs to one season. */
    [JsonPropertyName("season")] [JsonIgnore(Condition = JsonIgnoreCondition.WhenWritingNull)] public int? Season { get; set; }
}

public sealed class MyRequestsDto
{
    [JsonPropertyName("results")] public List<RequestDto> Results { get; set; } = [];
    [JsonPropertyName("open")] public int Open { get; set; }
}

/* A page of requests (Requests · My requests and All requests). */
public sealed class RequestListDto
{
    [JsonPropertyName("results")] public List<RequestDto> Results { get; set; } = [];
    [JsonPropertyName("total")] public int Total { get; set; }
}

/* What the Requests page shows the person: which tabs and actions Seerr allows them, and the tabs' counts. */
public sealed class RequestSummaryDto
{
    /* Seerr's Manage requests or View requests: the All requests tab. */
    [JsonPropertyName("canViewAll")] public bool CanViewAll { get; set; }
    /* Seerr's Manage requests: approve, decline, retry and remove anyone's request. */
    [JsonPropertyName("canManage")] public bool CanManage { get; set; }
    /* The person's requests still waiting or on the way. */
    [JsonPropertyName("open")] public int Open { get; set; }
    /* Everyone's requests waiting for approval (with canViewAll). */
    [JsonPropertyName("pending")] [JsonIgnore(Condition = JsonIgnoreCondition.WhenWritingNull)] public int? Pending { get; set; }
}

/* A title on a Requests row (trending, popular, upcoming). Upcoming ones carry their date; an upcoming season of a
   series already requested carries its number. */
public sealed class SeerrTitleDto : SeerrItemDto
{
    [JsonPropertyName("releaseDate")] [JsonIgnore(Condition = JsonIgnoreCondition.WhenWritingNull)] public string? ReleaseDate { get; set; }
    [JsonPropertyName("season")] [JsonIgnore(Condition = JsonIgnoreCondition.WhenWritingNull)] public int? Season { get; set; }
}

public sealed class SeerrTitlesDto
{
    [JsonPropertyName("results")] public List<SeerrTitleDto> Results { get; set; } = [];
    [JsonPropertyName("pages")] public int Pages { get; set; }
}

/// <summary>A page of the Requests page's sorted and filtered titles.</summary>
public sealed class SeerrBrowseDto
{
    [JsonPropertyName("results")] public List<SeerrTitleDto> Results { get; set; } = [];

    /// <summary>Gets or sets how many titles match, on the first page, when Seerr knows (not with filters Seedy applies).</summary>
    [JsonPropertyName("total")] [JsonIgnore(Condition = JsonIgnoreCondition.WhenWritingNull)] public int? Total { get; set; }

    /// <summary>Gets or sets where the next page starts; null at the end.</summary>
    [JsonPropertyName("next")] [JsonIgnore(Condition = JsonIgnoreCondition.WhenWritingNull)] public string? Next { get; set; }
}

/// <summary>A genre of movies, shows or both. Its id is the movie genre's for genres both have (Action stands for
/// shows' Action &amp; Adventure too).</summary>
public sealed class SeerrGenreDto
{
    [JsonPropertyName("id")] public int Id { get; set; }
    [JsonPropertyName("name")] public string Name { get; set; } = string.Empty;
    [JsonPropertyName("movie")] public bool Movie { get; set; }
    [JsonPropertyName("tv")] public bool Tv { get; set; }
}

public sealed class SeerrLanguageDto
{
    [JsonPropertyName("code")] public string Code { get; set; } = string.Empty;
    [JsonPropertyName("name")] public string Name { get; set; } = string.Empty;
}

/// <summary>A studio, network or keyword; `sub` is a studio's country.</summary>
public sealed class SeerrNamedDto
{
    [JsonPropertyName("id")] public int Id { get; set; }
    [JsonPropertyName("name")] public string Name { get; set; } = string.Empty;
    [JsonPropertyName("sub")] [JsonIgnore(Condition = JsonIgnoreCondition.WhenWritingNull)] public string? Sub { get; set; }
}

public sealed class SeerrBrowseOptionsDto
{
    [JsonPropertyName("genres")] public List<SeerrGenreDto> Genres { get; set; } = [];
    [JsonPropertyName("languages")] public List<SeerrLanguageDto> Languages { get; set; } = [];
    [JsonPropertyName("networks")] public List<SeerrNamedDto> Networks { get; set; } = [];
}

public sealed class SeerrSeasonDto
{
    [JsonPropertyName("seasonNumber")] public int SeasonNumber { get; set; }
    [JsonPropertyName("name")] public string Name { get; set; } = string.Empty;
    [JsonPropertyName("episodeCount")] public int EpisodeCount { get; set; }
    [JsonPropertyName("airDate")] public string? AirDate { get; set; }
    [JsonPropertyName("status")] public string Status { get; set; } = "none";
    [JsonPropertyName("status4k")] public string Status4k { get; set; } = "none";
    [JsonPropertyName("posterPath")] public string? PosterPath { get; set; }
    /* Set while the season is airing: how many of its episodes are out. */
    [JsonPropertyName("airedEpisodes")] public int? AiredEpisodes { get; set; }
    [JsonPropertyName("requestedBy")] public string? RequestedBy { get; set; }
    [JsonPropertyName("requestedByMe")] public bool RequestedByMe { get; set; }
    [JsonPropertyName("requestedBy4k")] public string? RequestedBy4k { get; set; }
    [JsonPropertyName("requestedByMe4k")] public bool RequestedByMe4k { get; set; }
}

public sealed class SeerrMediaStateDto
{
    [JsonPropertyName("mediaType")] public string MediaType { get; set; } = "movie";
    [JsonPropertyName("tmdbId")] public int TmdbId { get; set; }
    [JsonIgnore] public int MediaId { get; set; }

    /// <summary>Gets or sets "Sonarr" or "Radarr" when the title was sent to one.</summary>
    [JsonPropertyName("arr")] public string? Arr { get; set; }

    /// <summary>Gets or sets whether that *arr still monitors it (null: couldn't ask).</summary>
    [JsonPropertyName("monitored")] public bool? Monitored { get; set; }
}

public sealed class DeletePreviewDto
{
    [JsonPropertyName("items")] public List<DeletePreviewItemDto> Items { get; set; } = [];
    [JsonPropertyName("bytes")] public long Bytes { get; set; }
}

public sealed class DeletePreviewItemDto
{
    [JsonPropertyName("id")] public string Id { get; set; } = string.Empty;
    [JsonPropertyName("name")] public string Name { get; set; } = string.Empty;
    [JsonPropertyName("type")] public string Type { get; set; } = string.Empty;
    [JsonPropertyName("canDelete")] public bool CanDelete { get; set; }
    [JsonPropertyName("bytes")] public long Bytes { get; set; }

    /// <summary>Gets or sets the files and folders Jellyfin removes.</summary>
    [JsonPropertyName("paths")] public List<string> Paths { get; set; } = [];

    /// <summary>Gets or sets what's in them: a group per season (series), the video files, then everything else.</summary>
    [JsonPropertyName("groups")] public List<DeleteGroupDto> Groups { get; set; } = [];

    /// <summary>Gets or sets the title in Seerr, for people who may clear it there.</summary>
    [JsonPropertyName("seerr")] public SeerrMediaStateDto? Seerr { get; set; }
}

public sealed class DeleteGroupDto
{
    /// <summary>Gets or sets "season", "media" or "extras".</summary>
    [JsonPropertyName("kind")] public string Kind { get; set; } = "media";
    [JsonPropertyName("id")] public string? Id { get; set; }
    [JsonPropertyName("name")] public string? Name { get; set; }
    [JsonPropertyName("index")] public int? Index { get; set; }
    [JsonPropertyName("episodes")] public int Episodes { get; set; }
    [JsonPropertyName("files")] public int Files { get; set; }
    [JsonPropertyName("bytes")] public long Bytes { get; set; }

    /// <summary>Gets or sets the first video's height and codec ("2160", "hevc").</summary>
    [JsonPropertyName("height")] public int? Height { get; set; }
    [JsonPropertyName("codec")] public string? Codec { get; set; }
}

public sealed class SharePersonDto
{
    [JsonPropertyName("id")] public string Id { get; set; } = string.Empty;
    [JsonPropertyName("name")] public string Name { get; set; } = string.Empty;
    [JsonPropertyName("hasImage")] public bool HasImage { get; set; }
}

public sealed class SeerrDetailsDto : SeerrItemDto
{
    [JsonPropertyName("tagline")] public string? Tagline { get; set; }
    [JsonPropertyName("genres")] public List<string> Genres { get; set; } = [];
    [JsonPropertyName("runtime")] public int? Runtime { get; set; }
    [JsonPropertyName("releaseDate")] public string? ReleaseDate { get; set; }
    [JsonPropertyName("certification")] public string? Certification { get; set; }
    [JsonPropertyName("cast")] public List<SeerrCastDto> Cast { get; set; } = [];
    [JsonPropertyName("crew")] public List<SeerrCrewDto> Crew { get; set; } = [];
    [JsonPropertyName("seasons")] public List<SeerrSeasonDto>? Seasons { get; set; }
    [JsonPropertyName("networks")] public List<string>? Networks { get; set; }
    [JsonPropertyName("numberOfSeasons")] public int? NumberOfSeasons { get; set; }
    [JsonPropertyName("trailerUrl")] public string? TrailerUrl { get; set; }
    [JsonPropertyName("status4k")] public string? Status4k { get; set; }
}

public sealed class SeerrResultsDto<T>
{
    [JsonPropertyName("results")] public List<T> Results { get; set; } = [];
    [JsonPropertyName("total")] public int Total { get; set; }
}

public sealed class RequestBody
{
    [JsonPropertyName("mediaType")] public string MediaType { get; set; } = "movie";
    [JsonPropertyName("tmdbId")] public int TmdbId { get; set; }
    [JsonPropertyName("seasons")] public List<int>? Seasons { get; set; }
    [JsonPropertyName("is4k")] public bool Is4k { get; set; }

    /* Advanced (as Seerr allows the person): which Sonarr/Radarr server, quality profile and folder, and who the request is for. */
    [JsonPropertyName("serverId")] public int? ServerId { get; set; }
    [JsonPropertyName("profileId")] public int? ProfileId { get; set; }
    [JsonPropertyName("rootFolder")] public string? RootFolder { get; set; }
    [JsonPropertyName("userId")] public int? UserId { get; set; }
}

/* What the request dialog needs to know about the signed-in person and the servers behind Seerr. */
public sealed class RequestOptionsDto
{
    [JsonPropertyName("quota")] public RequestQuotaDto? Quota { get; set; }
    [JsonPropertyName("autoApprove")] public bool AutoApprove { get; set; }
    [JsonPropertyName("autoApprove4k")] public bool AutoApprove4k { get; set; }
    [JsonPropertyName("can4k")] public bool Can4k { get; set; }
    [JsonPropertyName("advanced")] public RequestAdvancedDto? Advanced { get; set; }
}

public sealed class RequestQuotaDto
{
    [JsonPropertyName("limit")] public int Limit { get; set; }
    [JsonPropertyName("days")] public int Days { get; set; }
    [JsonPropertyName("used")] public int Used { get; set; }
    [JsonPropertyName("remaining")] public int Remaining { get; set; }
}

public sealed class RequestAdvancedDto
{
    [JsonPropertyName("servers")] public List<RequestServerDto> Servers { get; set; } = [];
    /* Seerr users the request can be made for; empty when the person can only request as themselves. */
    [JsonPropertyName("users")] public List<SeerrUserDto> Users { get; set; } = [];
    [JsonPropertyName("me")] public int Me { get; set; }
}

public sealed class RequestServerDto
{
    [JsonPropertyName("id")] public int Id { get; set; }
    [JsonPropertyName("name")] public string Name { get; set; } = string.Empty;
    [JsonPropertyName("is4k")] public bool Is4k { get; set; }
    [JsonPropertyName("isDefault")] public bool IsDefault { get; set; }
    [JsonPropertyName("profileId")] public int? ProfileId { get; set; }
    [JsonPropertyName("rootFolder")] public string? RootFolder { get; set; }
    [JsonPropertyName("profiles")] public List<RequestProfileDto> Profiles { get; set; } = [];
    [JsonPropertyName("rootFolders")] public List<RequestFolderDto> RootFolders { get; set; } = [];
}

public sealed class RequestProfileDto
{
    [JsonPropertyName("id")] public int Id { get; set; }
    [JsonPropertyName("name")] public string Name { get; set; } = string.Empty;
}

public sealed class RequestFolderDto
{
    [JsonPropertyName("path")] public string Path { get; set; } = string.Empty;
    [JsonPropertyName("freeSpace")] public long? FreeSpace { get; set; }
}

public sealed class RequestResultDto
{
    [JsonPropertyName("status")] public string Status { get; set; } = "pending";
}

// Admin

public sealed class HomeRowSettingDto
{
    [JsonPropertyName("kind")] public string Kind { get; set; } = string.Empty;
    [JsonPropertyName("enabled")] public bool Enabled { get; set; } = true;
    [JsonPropertyName("count")] [JsonIgnore(Condition = JsonIgnoreCondition.WhenWritingNull)] public int? Count { get; set; }
}

public sealed class AdminHomeDto
{
    [JsonPropertyName("rows")] public List<HomeRowSettingDto> Rows { get; set; } = [];
    [JsonPropertyName("adaptOrder")] public bool AdaptOrder { get; set; } = true;
    [JsonPropertyName("because")] public BecauseDto Because { get; set; } = new();
    [JsonPropertyName("top10")] public Top10SettingsDto Top10 { get; set; } = new();
    [JsonPropertyName("genres")] public GenreSettingsDto Genres { get; set; } = new();
    [JsonPropertyName("featured")] public FeaturedSettingsDto Featured { get; set; } = new();
}

public sealed class BecauseDto
{
    [JsonPropertyName("watchedWhen")] public string WatchedWhen { get; set; } = "finished";
    [JsonPropertyName("lookBackDays")] public int LookBackDays { get; set; } = 60;
    [JsonPropertyName("minTitles")] public int MinTitles { get; set; } = 4;
}

public sealed class Top10SettingsDto
{
    [JsonPropertyName("periodDays")] public int PeriodDays { get; set; } = 7;
    [JsonPropertyName("minProfiles")] public int MinProfiles { get; set; } = 3;
}

public sealed class GenreSettingsDto
{
    [JsonPropertyName("windowDays")] public int WindowDays { get; set; } = 90;
    [JsonPropertyName("starting")] public List<string> Starting { get; set; } = [];
}

public sealed class FeaturedSettingsDto
{
    [JsonPropertyName("mode")] public string Mode { get; set; } = "both";
    [JsonPropertyName("picks")] public List<string> Picks { get; set; } = [];
    /// <summary>Gets or sets how many titles the hero rotates through; apps that don't send it keep the stored one.</summary>
    [JsonPropertyName("count")] public int? Count { get; set; }
}

public sealed class AdminRequestsDto
{
    [JsonPropertyName("url")] public string Url { get; set; } = string.Empty;
    [JsonPropertyName("apiKeyHint")] [JsonIgnore(Condition = JsonIgnoreCondition.WhenWritingNull)] public string? ApiKeyHint { get; set; }
    [JsonPropertyName("showDiscover")] public bool ShowDiscover { get; set; } = true;
    [JsonPropertyName("showUpcomingMovies")] public bool ShowUpcomingMovies { get; set; } = true;
    [JsonPropertyName("showRequestButtons")] public bool ShowRequestButtons { get; set; } = true;
    [JsonPropertyName("showRequestInSearch")] public bool ShowRequestInSearch { get; set; } = true;
    [JsonPropertyName("upcomingSource")] public string UpcomingSource { get; set; } = "requests";
    [JsonPropertyName("who")] public string Who { get; set; } = "everyone";
    [JsonPropertyName("allow4k")] public bool Allow4k { get; set; }
}

public sealed class AdminPlayLogDto
{
    [JsonPropertyName("enabled")] public bool Enabled { get; set; } = true;
    [JsonPropertyName("retentionDays")] public int RetentionDays { get; set; } = 365;
    [JsonPropertyName("useTop10")] public bool UseTop10 { get; set; } = true;
    [JsonPropertyName("useHistory")] public bool UseHistory { get; set; } = true;
    [JsonPropertyName("useRowOrder")] public bool UseRowOrder { get; set; } = true;
    [JsonPropertyName("useGenres")] public bool UseGenres { get; set; } = true;
}

public sealed class AdminConfigDto
{
    [JsonPropertyName("opensAt")] public string OpensAt { get; set; } = "alongside";
    [JsonPropertyName("branding")] public BrandingDto Branding { get; set; } = new();
    [JsonPropertyName("playbackDefaults")] public PlaybackPrefsDto PlaybackDefaults { get; set; } = new();
    [JsonPropertyName("home")] public AdminHomeDto Home { get; set; } = new();
    [JsonPropertyName("requests")] public AdminRequestsDto Requests { get; set; } = new();
    [JsonPropertyName("playLog")] public AdminPlayLogDto PlayLog { get; set; } = new();

    /// <summary>Gets or sets music and book requests; null from older clients, which leaves them as they are.</summary>
    [JsonPropertyName("media")] public AdminMediaDto? Media { get; set; }
}

public sealed class SeerrStateDto
{
    [JsonPropertyName("state")] public string State { get; set; } = "off";
    [JsonPropertyName("message")] public string? Message { get; set; }
    [JsonPropertyName("checkedAt")] public DateTime? CheckedAt { get; set; }
}

public sealed class PlayLogStateDto
{
    [JsonPropertyName("enabled")] public bool Enabled { get; set; }
    [JsonPropertyName("retentionDays")] public int RetentionDays { get; set; }
    [JsonPropertyName("plays")] public int Plays { get; set; }
}

public sealed class AdminStatusDto
{
    [JsonPropertyName("pluginVersion")] public string PluginVersion { get; set; } = string.Empty;
    [JsonPropertyName("latestVersion")] public string? LatestVersion { get; set; }
    [JsonPropertyName("upToDate")] public bool? UpToDate { get; set; }
    [JsonPropertyName("serverVersion")] public string ServerVersion { get; set; } = string.Empty;
    [JsonPropertyName("serverSupported")] public bool ServerSupported { get; set; }
    [JsonPropertyName("serverStartedAt")] public DateTime ServerStartedAt { get; set; }
    [JsonPropertyName("os")] public string Os { get; set; } = string.Empty;

    /// <summary>Gets or sets the server clock's current UTC offset in minutes: daily and weekly task triggers use it.</summary>
    [JsonPropertyName("utcOffsetMinutes")] public int UtcOffsetMinutes { get; set; }
    [JsonPropertyName("seerr")] public SeerrStateDto Seerr { get; set; } = new();
    [JsonPropertyName("playLog")] public PlayLogStateDto PlayLog { get; set; } = new();
}

public sealed class SeerrTestBody
{
    [JsonPropertyName("url")] public string? Url { get; set; }
    [JsonPropertyName("apiKey")] public string? ApiKey { get; set; }
}

public sealed class SeerrTestResultDto
{
    [JsonPropertyName("ok")] public bool Ok { get; set; }
    [JsonPropertyName("message")] public string Message { get; set; } = string.Empty;
    [JsonPropertyName("version")] public string? Version { get; set; }
    [JsonPropertyName("radarr")] public bool Radarr { get; set; }
    [JsonPropertyName("sonarr")] public bool Sonarr { get; set; }
}

public sealed class KeyBody
{
    [JsonPropertyName("apiKey")] public string ApiKey { get; set; } = string.Empty;
}

public sealed class SeerrAccountDto
{
    [JsonPropertyName("userId")] public string UserId { get; set; } = string.Empty;
    [JsonPropertyName("name")] public string Name { get; set; } = string.Empty;
    [JsonPropertyName("isAdmin")] public bool IsAdmin { get; set; }
    [JsonPropertyName("maxParentalRating")] public string? MaxParentalRating { get; set; }
    [JsonPropertyName("hasImage")] public bool HasImage { get; set; }
    [JsonPropertyName("imageTag")] public string? ImageTag { get; set; }
    [JsonPropertyName("seerrUserId")] public int? SeerrUserId { get; set; }
    [JsonPropertyName("seerrName")] public string? SeerrName { get; set; }
    [JsonPropertyName("matchedBy")] public string? MatchedBy { get; set; }
    [JsonPropertyName("canRequest")] public bool CanRequest { get; set; }
}

public sealed class SeerrUserDto
{
    [JsonPropertyName("id")] public int Id { get; set; }
    [JsonPropertyName("displayName")] public string DisplayName { get; set; } = string.Empty;
    [JsonPropertyName("email")] public string? Email { get; set; }
    [JsonPropertyName("jellyfinUserId")] public string? JellyfinUserId { get; set; }
    [JsonPropertyName("avatar")] public string? Avatar { get; set; }
}

public sealed class LinkBody
{
    [JsonPropertyName("userId")] public string UserId { get; set; } = string.Empty;
    [JsonPropertyName("seerrUserId")] public int? SeerrUserId { get; set; }
}

public sealed class CanRequestBody
{
    [JsonPropertyName("userId")] public string UserId { get; set; } = string.Empty;
    [JsonPropertyName("canRequest")] public bool CanRequest { get; set; }
}

public sealed class PlayLogProfileDto
{
    [JsonPropertyName("userId")] public string UserId { get; set; } = string.Empty;
    [JsonPropertyName("name")] public string Name { get; set; } = string.Empty;
    [JsonPropertyName("imageTag")] public string? ImageTag { get; set; }
    [JsonPropertyName("plays")] public int Plays { get; set; }
    [JsonPropertyName("top10")] public bool Top10 { get; set; }
    [JsonPropertyName("history")] public bool History { get; set; }
}

public sealed class PlayLogProfileBody
{
    [JsonPropertyName("top10")] public bool? Top10 { get; set; }
    [JsonPropertyName("history")] public bool? History { get; set; }
}

#pragma warning restore SA1402, SA1649, CA1002, CA2227, SA1600

public sealed class RemoteStateBody
{
    [JsonPropertyName("asking")] public string? Asking { get; set; }
    [JsonPropertyName("text")] public string? Text { get; set; }
    [JsonPropertyName("itemId")] public string? ItemId { get; set; }
    [JsonPropertyName("fullscreen")] public bool Fullscreen { get; set; }
    [JsonPropertyName("miniPlayer")] public bool MiniPlayer { get; set; }
}

public sealed class RemoteStateDto
{
    [JsonPropertyName("deviceId")] public string DeviceId { get; set; } = string.Empty;
    [JsonPropertyName("asking")] public string? Asking { get; set; }
    [JsonPropertyName("text")] public string? Text { get; set; }
    [JsonPropertyName("itemId")] public string? ItemId { get; set; }
    [JsonPropertyName("fullscreen")] public bool Fullscreen { get; set; }
    [JsonPropertyName("miniPlayer")] public bool MiniPlayer { get; set; }
    [JsonPropertyName("at")] public DateTime At { get; set; }
}
