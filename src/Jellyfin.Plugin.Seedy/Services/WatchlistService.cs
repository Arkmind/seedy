using System;
using System.Collections.Generic;
using System.Globalization;
using System.Linq;
using System.Threading;
using System.Threading.Tasks;
using Jellyfin.Data.Enums;
using Jellyfin.Database.Implementations.Entities;
using Jellyfin.Plugin.Seedy.Api;
using Jellyfin.Plugin.Seedy.Data;
using MediaBrowser.Controller.Dto;
using MediaBrowser.Controller.Entities;
using MediaBrowser.Controller.Entities.Movies;
using MediaBrowser.Controller.Entities.TV;
using MediaBrowser.Controller.Library;
using MediaBrowser.Model.Entities;
using MediaBrowser.Model.Querying;
using Microsoft.Extensions.Hosting;
using Microsoft.Extensions.Logging;

namespace Jellyfin.Plugin.Seedy.Services;

/// <summary>
/// Each profile's watchlist: movies and shows to watch later, including titles from Requests that aren't on the server
/// yet (they turn into the library title once it arrives). A movie leaves the list once watched, a show once every
/// episode is.
/// </summary>
public sealed class WatchlistService : IHostedService
{
    // How many titles from Requests are looked up in Seerr at once.
    private const int SeerrLookups = 4;

    private readonly ILibraryManager _library;
    private readonly IUserDataManager _userData;
    private readonly IUserManager _users;
    private readonly IDtoService _dto;
    private readonly SeedyDatabase _db;
    private readonly SeerrService _seerr;
    private readonly ILogger<WatchlistService> _logger;

    /// <summary>
    /// Initializes a new instance of the <see cref="WatchlistService"/> class.
    /// </summary>
    /// <param name="library">Library manager.</param>
    /// <param name="userData">User data manager.</param>
    /// <param name="users">User manager.</param>
    /// <param name="dto">DTO service.</param>
    /// <param name="db">Seedy database.</param>
    /// <param name="seerr">Seerr.</param>
    /// <param name="logger">Logger.</param>
    public WatchlistService(ILibraryManager library, IUserDataManager userData, IUserManager users, IDtoService dto, SeedyDatabase db, SeerrService seerr, ILogger<WatchlistService> logger)
    {
        _library = library;
        _userData = userData;
        _users = users;
        _dto = dto;
        _db = db;
        _seerr = seerr;
        _logger = logger;
    }

    /// <inheritdoc />
    public Task StartAsync(CancellationToken cancellationToken)
    {
        _userData.UserDataSaved += OnUserData;
        return Task.CompletedTask;
    }

    /// <inheritdoc />
    public Task StopAsync(CancellationToken cancellationToken)
    {
        _userData.UserDataSaved -= OnUserData;
        return Task.CompletedTask;
    }

    private static string N(Guid id) => id.ToString("N", CultureInfo.InvariantCulture);

    /// <summary>Gets what can go on a watchlist for an item: a movie, or the show of a show, season or episode.</summary>
    /// <param name="item">The item.</param>
    /// <returns>The movie or show, or null.</returns>
    public static BaseItem? Listable(BaseItem? item) => item switch
    {
        Movie or Series => item,
        Season s => s.Series,
        Episode e => e.Series,
        _ => null
    };

    /// <summary>Gets a profile's watchlist, newest first. Titles from Requests that reached the library come back as
    /// library items; the others carry their Seerr state when Seerr answers.</summary>
    /// <param name="user">The person.</param>
    /// <param name="seerrMe">Their Seerr id, if any.</param>
    /// <param name="ct">Cancellation.</param>
    /// <returns>The list.</returns>
    public async Task<WatchlistDto> ListAsync(User user, int? seerrMe, CancellationToken ct)
    {
        var uid = N(user.Id);
        var rows = _db.Watchlist(uid);
        foreach (var row in rows.Where(r => r.ItemId is null && r.TmdbId is not null))
        {
            if (FindByTmdb(user, row.MediaType, row.TmdbId!.Value) is { } arrived)
            {
                _db.ResolveWatchlist(uid, row.Key, N(arrived.Id));
                row.Key = row.ItemId = N(arrived.Id);
            }
        }

        // The item's own entry wins over a title that became the same item.
        rows = rows.GroupBy(r => r.Key).Select(g => g.First()).ToList();
        var items = new Dictionary<string, BaseItem>(StringComparer.Ordinal);
        foreach (var row in rows.Where(r => r.ItemId is not null))
        {
            // Gone from the server, or out of this profile's reach: left out, kept in case it comes back.
            if (Guid.TryParse(row.ItemId, out var id) && _library.GetItemById<BaseItem>(id, user) is { } item)
            {
                items[row.ItemId!] = item;
            }
        }

        var dtos = _dto.GetBaseItemDtos(items.Values.ToList(), HomeService.CardOptions, user)
            .ToDictionary(d => N(d.Id), StringComparer.Ordinal);
        var titles = await TitlesAsync(rows.Where(r => r.ItemId is null && r.TmdbId is not null).ToList(), seerrMe, ct).ConfigureAwait(false);

        var list = new WatchlistDto();
        foreach (var row in rows)
        {
            if (row.ItemId is not null)
            {
                if (dtos.TryGetValue(row.ItemId, out var dto))
                {
                    list.Items.Add(new WatchlistEntryDto { Key = row.Key, AddedAt = row.AddedAt, Item = dto });
                }
            }
            else if (titles.TryGetValue(row.Key, out var title))
            {
                list.Items.Add(new WatchlistEntryDto { Key = row.Key, AddedAt = row.AddedAt, Title = title });
            }
        }

        return list;
    }

    // Titles not on the server, with what Seerr says of them now (request state, poster); the saved name otherwise.
    private async Task<Dictionary<string, SeerrItemDto>> TitlesAsync(List<WatchlistRecord> rows, int? me, CancellationToken ct)
    {
        var map = new Dictionary<string, SeerrItemDto>(StringComparer.Ordinal);
        foreach (var row in rows)
        {
            map[row.Key] = new SeerrItemDto { TmdbId = row.TmdbId!.Value, MediaType = row.MediaType, Title = row.Title, Year = row.Year, PosterPath = row.PosterPath };
        }

        if (rows.Count == 0 || !SeerrService.IsConfigured)
        {
            return map;
        }

        using var gate = new SemaphoreSlim(SeerrLookups);
        await Task.WhenAll(rows.Select(async row =>
        {
            await gate.WaitAsync(ct).ConfigureAwait(false);
            try
            {
                if (await _seerr.TitleAsync(row.MediaType, row.TmdbId!.Value, me, ct).ConfigureAwait(false) is { } live)
                {
                    map[row.Key] = live;
                }
            }
            catch (Exception ex) when (ex is SeerrException or System.Net.Http.HttpRequestException or TaskCanceledException)
            {
                _logger.LogDebug(ex, "Couldn't look up {Key} in Seerr", row.Key);
            }
            finally
            {
                gate.Release();
            }
        })).ConfigureAwait(false);
        return map;
    }

    /// <summary>Gets the keys on a profile's watchlist: library items, and every TMDB title (library ones included),
    /// so apps can light the bookmark on any card.</summary>
    /// <param name="user">The person.</param>
    /// <returns>Item ids and "movie:123" / "tv:123" keys.</returns>
    public WatchlistKeysDto Keys(User user)
    {
        var keys = new WatchlistKeysDto();
        foreach (var row in _db.Watchlist(N(user.Id)))
        {
            if (row.ItemId is not null)
            {
                keys.ItemIds.Add(row.ItemId);
            }

            if (row.TmdbId is { } tmdb)
            {
                keys.Titles.Add(SeedyDatabase.TitleKey(row.MediaType, tmdb));
            }
        }

        return keys;
    }

    /// <summary>Adds a library movie or show (a season or episode adds its show).</summary>
    /// <param name="user">The person.</param>
    /// <param name="item">The item.</param>
    /// <returns>The key it's under, or null when it can't go on a watchlist.</returns>
    public string? AddItem(User user, BaseItem item)
    {
        if (Listable(item) is not { } title)
        {
            return null;
        }

        var tmdb = int.TryParse(title.GetProviderId(MetadataProvider.Tmdb), NumberStyles.Integer, CultureInfo.InvariantCulture, out var t) ? t : (int?)null;
        var key = N(title.Id);
        _db.AddToWatchlist(N(user.Id), new WatchlistRecord
        {
            Key = key,
            ItemId = key,
            TmdbId = tmdb,
            MediaType = title is Series ? "tv" : "movie",
            Title = title.Name ?? string.Empty,
            Year = title.ProductionYear?.ToString(CultureInfo.InvariantCulture),
            AddedAt = DateTime.UtcNow
        });
        return key;
    }

    /// <summary>Adds a title from Requests. One that's already in the library goes on as the library item.</summary>
    /// <param name="user">The person.</param>
    /// <param name="mediaType">movie or tv.</param>
    /// <param name="tmdbId">TMDB id.</param>
    /// <param name="body">What to show until it arrives.</param>
    /// <returns>The key it's under.</returns>
    public string AddTitle(User user, string mediaType, int tmdbId, WatchlistTitleBody body)
    {
        if (FindByTmdb(user, mediaType, tmdbId) is { } item && AddItem(user, item) is { } itemKey)
        {
            return itemKey;
        }

        var key = SeedyDatabase.TitleKey(mediaType, tmdbId);
        _db.AddToWatchlist(N(user.Id), new WatchlistRecord
        {
            Key = key,
            TmdbId = tmdbId,
            MediaType = mediaType,
            Title = (body.Title ?? string.Empty).Trim(),
            Year = body.Year,
            PosterPath = body.PosterPath,
            AddedAt = DateTime.UtcNow
        });
        return key;
    }

    /// <summary>Takes a library item (or its show) off the watchlist.</summary>
    /// <param name="user">The person.</param>
    /// <param name="item">The item.</param>
    public void RemoveItem(User user, BaseItem item)
    {
        var keys = new List<string> { N(item.Id) };
        if (Listable(item) is { } title && title.Id != item.Id)
        {
            keys.Add(N(title.Id));
        }

        _db.RemoveFromWatchlist(N(user.Id), keys);
    }

    /// <summary>Takes an entry off the watchlist by its key.</summary>
    /// <param name="user">The person.</param>
    /// <param name="key">Item id ("N") or "movie:123" / "tv:123".</param>
    public void RemoveKey(User user, string key) => _db.RemoveFromWatchlist(N(user.Id), [key]);

    /// <summary>Takes a title off the watchlist, whether it's saved as a Requests title or as its library item.</summary>
    /// <param name="user">The person.</param>
    /// <param name="mediaType">movie or tv.</param>
    /// <param name="tmdbId">TMDB id.</param>
    public void RemoveTitle(User user, string mediaType, int tmdbId)
    {
        var keys = new List<string> { SeedyDatabase.TitleKey(mediaType, tmdbId) };
        if (FindByTmdb(user, mediaType, tmdbId) is { } item)
        {
            keys.Add(N(item.Id));
        }

        _db.RemoveFromWatchlist(N(user.Id), keys);
    }

    // The library's movie or show for a TMDB title, as this person can see it (with its provider ids, which a lean
    // query leaves out).
    private BaseItem? FindByTmdb(User user, string mediaType, int tmdbId) => _library.GetItemList(new InternalItemsQuery(user)
    {
        IncludeItemTypes = [mediaType == "tv" ? BaseItemKind.Series : BaseItemKind.Movie],
        HasAnyProviderId = new Dictionary<string, string> { [MetadataProvider.Tmdb.ToString()] = tmdbId.ToString(CultureInfo.InvariantCulture) },
        Recursive = true,
        IsVirtualItem = false,
        Limit = 1,
        DtoOptions = new DtoOptions(false) { Fields = [ItemFields.ProviderIds] }
    }).FirstOrDefault();

    // Watched: a movie leaves the list, a show once none of its episodes are left to watch.
    private void OnUserData(object? sender, UserDataSaveEventArgs e)
    {
        if (e.UserData is not { Played: true } || e.SaveReason is not (UserDataSaveReason.PlaybackFinished or UserDataSaveReason.TogglePlayed or UserDataSaveReason.UpdateUserData))
        {
            return;
        }

        try
        {
            var title = e.Item switch
            {
                Movie or Series => e.Item,
                Episode ep => ep.Series,
                _ => null
            };
            if (title is null)
            {
                return;
            }

            var uid = N(e.UserId);
            if (!_db.WatchlistedBy(N(title.Id)).Contains(uid, StringComparer.Ordinal))
            {
                return;
            }

            if (title is Series && e.Item is Episode && _users.GetUserById(e.UserId) is { } user && LeftToWatch(user, title))
            {
                return;
            }

            _db.RemoveFromWatchlist(uid, [N(title.Id)]);
        }
        catch (Exception ex) when (ex is not OperationCanceledException)
        {
            _logger.LogWarning(ex, "Couldn't update the watchlist after {Item} was watched", e.Item?.Id);
        }
    }

    // Whether a show still has an episode the person hasn't watched (specials count, as in Jellyfin's own Played flag).
    private bool LeftToWatch(User user, BaseItem series) => _library.GetItemList(new InternalItemsQuery(user)
    {
        AncestorIds = [series.Id],
        IncludeItemTypes = [BaseItemKind.Episode],
        IsPlayed = false,
        IsVirtualItem = false,
        Recursive = true,
        Limit = 1,
        DtoOptions = new DtoOptions(false)
    }).Count > 0;
}
