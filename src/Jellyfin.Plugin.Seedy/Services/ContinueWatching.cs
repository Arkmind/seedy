using System;
using System.Collections.Generic;
using System.Linq;
using System.Threading;
using System.Threading.Tasks;
using Jellyfin.Data;
using Jellyfin.Data.Enums;
using Jellyfin.Database.Implementations.Entities;
using Jellyfin.Database.Implementations.Enums;
using Jellyfin.Plugin.Seedy.Data;
using MediaBrowser.Controller.Dto;
using MediaBrowser.Controller.Entities;
using MediaBrowser.Controller.Entities.TV;
using MediaBrowser.Controller.Library;
using MediaBrowser.Controller.MediaSegments;
using MediaBrowser.Controller.Session;
using MediaBrowser.Controller.TV;
using MediaBrowser.Model.Dto;
using MediaBrowser.Model.Entities;
using MediaBrowser.Model.Querying;
using Microsoft.Extensions.Hosting;
using Microsoft.Extensions.Logging;

namespace Jellyfin.Plugin.Seedy.Services;

/// <summary>
/// Continue watching, tidier than Jellyfin's resume list. A show keeps only the episode the person is on, not the
/// ones they moved past, and stopping in the credits counts as finishing, from any app.
/// </summary>
public sealed class ContinueWatching : IHostedService
{
    // Up next opens right where the credits start, so a stop a moment before them still counts.
    private static readonly long Slack = TimeSpan.FromSeconds(2).Ticks;

    // In-progress titles looked at for one list, before the rules drop some.
    private const int Candidates = 300;

    // Episodes of a show looked at to tell whether the person moved past one.
    private const int ShowHistory = 50;

    private readonly ILibraryManager _library;
    private readonly IUserDataManager _userData;
    private readonly IDtoService _dto;
    private readonly IMediaSegmentManager _segments;
    private readonly ISessionManager _sessions;
    private readonly ITVSeriesManager _tv;
    private readonly SeedyDatabase _db;
    private readonly ILogger<ContinueWatching> _logger;

    /// <summary>
    /// Initializes a new instance of the <see cref="ContinueWatching"/> class.
    /// </summary>
    /// <param name="library">Library manager.</param>
    /// <param name="userData">User data manager.</param>
    /// <param name="dto">DTO service.</param>
    /// <param name="segments">Media segment manager.</param>
    /// <param name="sessions">Session manager.</param>
    /// <param name="tv">TV series manager.</param>
    /// <param name="db">Database (the play log).</param>
    /// <param name="logger">Logger.</param>
    public ContinueWatching(ILibraryManager library, IUserDataManager userData, IDtoService dto, IMediaSegmentManager segments, ISessionManager sessions, ITVSeriesManager tv, SeedyDatabase db, ILogger<ContinueWatching> logger)
    {
        _library = library;
        _userData = userData;
        _dto = dto;
        _segments = segments;
        _sessions = sessions;
        _tv = tv;
        _db = db;
        _logger = logger;
    }

    /// <inheritdoc />
    public Task StartAsync(CancellationToken cancellationToken)
    {
        _sessions.PlaybackStopped += OnStopped;
        return Task.CompletedTask;
    }

    /// <inheritdoc />
    public Task StopAsync(CancellationToken cancellationToken)
    {
        _sessions.PlaybackStopped -= OnStopped;
        return Task.CompletedTask;
    }

    /// <summary>Gets what the person is in the middle of, most recent first.</summary>
    /// <param name="user">The person.</param>
    /// <param name="parentId">Only titles under this library, show or season (empty: everywhere).</param>
    /// <param name="limit">How many to return.</param>
    /// <param name="options">Fields for the items.</param>
    /// <returns>The titles.</returns>
    public async Task<QueryResult<BaseItemDto>> ListAsync(User user, Guid parentId, int limit, DtoOptions options)
        => new(_dto.GetBaseItemDtos(await ItemsAsync(user, parentId, limit).ConfigureAwait(false), options, user));

    /// <summary>Gets what the person is in the middle of, most recent first, as library items.</summary>
    /// <param name="user">The person.</param>
    /// <param name="parentId">Only titles under this library, show or season (empty: everywhere).</param>
    /// <param name="limit">How many to return.</param>
    /// <returns>The titles.</returns>
    public async Task<List<BaseItem>> ItemsAsync(User user, Guid parentId, int limit)
    {
        var candidates = _library.GetItemList(new InternalItemsQuery(user)
        {
            OrderBy = [(ItemSortBy.DatePlayed, SortOrder.Descending)],
            IsResumable = true,
            ParentId = parentId,
            AncestorIds = parentId == Guid.Empty ? ShownLibraries(user) : [],
            Recursive = true,
            MediaTypes = [MediaType.Video],
            IsVirtualItem = false,
            CollapseBoxSetItems = false,
            Limit = Candidates,
            DtoOptions = new DtoOptions(false)
        });
        var data = _userData.GetUserDataBatch(candidates, user);
        var shows = candidates.OfType<Episode>().Where(e => e.SeriesId != Guid.Empty).ToLookup(e => e.SeriesId);
        // Each show is looked at once, when the list reaches it (a short row never queries the rest).
        var hiddenByShow = new Dictionary<Guid, HashSet<Guid>>();

        var picked = new List<BaseItem>();
        foreach (var item in candidates)
        {
            if (picked.Count >= limit)
            {
                break;
            }

            if (item is Episode { SeriesId: var seriesId } && seriesId != Guid.Empty)
            {
                if (!hiddenByShow.TryGetValue(seriesId, out var hidden))
                {
                    hiddenByShow[seriesId] = hidden = MovedPast(user, seriesId, shows[seriesId].ToList(), data);
                }

                if (hidden.Contains(item.Id))
                {
                    continue;
                }
            }

            // Left in the credits before this rule existed, or before the credits were found: finished.
            if (data.TryGetValue(item.Id, out var d) && await InCreditsAsync(item, d.PlaybackPositionTicks).ConfigureAwait(false))
            {
                Finish(user, item);
                continue;
            }

            picked.Add(item);
        }

        return picked;
    }

    /// <summary>
    /// Continue watching with Next up mixed in (Settings · Home screen › Show Next up in Continue watching): each title
    /// once, the one watched last first. A next episode counts from when its show was last played.
    /// </summary>
    /// <param name="user">The person.</param>
    /// <param name="limit">How many to return.</param>
    /// <param name="nextUpDays">Shows not played for this many days leave Next up (0: never).</param>
    /// <param name="rewatching">Next up includes shows being watched again.</param>
    /// <param name="options">Fields for the items.</param>
    /// <returns>The titles.</returns>
    public async Task<QueryResult<BaseItemDto>> WithNextUpListAsync(User user, int limit, int nextUpDays, bool rewatching, DtoOptions options)
        => new(_dto.GetBaseItemDtos(await WithNextUpAsync(user, limit, nextUpDays, rewatching).ConfigureAwait(false), options, user));

    private async Task<List<BaseItem>> WithNextUpAsync(User user, int limit, int nextUpDays, bool rewatching)
    {
        var resume = await ItemsAsync(user, Guid.Empty, limit).ConfigureAwait(false);
        var resumeData = _userData.GetUserDataBatch(resume, user);
        var entries = resume.Select(i => (Item: (BaseItem)i, At: LastPlayed(resumeData, i))).ToList();

        // No episode in progress in Next up: those are in Continue watching.
        var shows = resume.OfType<Episode>().Select(e => e.SeriesId).ToHashSet();
        foreach (var (ep, at) in NextUp(user, limit, Guid.Empty, Cutoff(nextUpDays), rewatching, resumable: false))
        {
            if (shows.Add(ep.SeriesId))
            {
                entries.Add((ep, at ?? ShowLastPlayed(user, ep.SeriesId)));
            }
        }

        // A stable sort: titles never played (a first episode) keep Next up's order, at the end.
        return entries.OrderByDescending(e => e.At).Take(limit).Select(e => e.Item).ToList();
    }

    /// <summary>
    /// Next up (Settings · Home screen): the next episode of each show, the show played last first, as the apps ask
    /// Jellyfin for it, plus the shows being watched again that Jellyfin leaves out (see <see cref="Rewatches"/>).
    /// </summary>
    /// <param name="user">The person.</param>
    /// <param name="limit">How many to return.</param>
    /// <param name="nextUpDays">Shows not played for this many days leave Next up (0: never).</param>
    /// <param name="rewatching">Jellyfin's own "rewatching" Next up, which also offers shows seen before.</param>
    /// <param name="options">Fields for the items.</param>
    /// <returns>The episodes.</returns>
    public QueryResult<BaseItemDto> NextUpList(User user, int limit, int nextUpDays, bool rewatching, DtoOptions options)
        => new(_dto.GetBaseItemDtos(NextUp(user, limit, Guid.Empty, Cutoff(nextUpDays), rewatching, resumable: false).Select(n => (BaseItem)n.Item).ToList(), options, user));

    /// <summary>
    /// A show's next episode, whenever it was last played, for its Play button: the one after the furthest seen, or,
    /// for a show being watched again, the one after the episode finished last.
    /// </summary>
    /// <param name="user">The person.</param>
    /// <param name="seriesId">The show.</param>
    /// <param name="resumable">Whether the episode may be one in progress.</param>
    /// <returns>The episode, if there's one.</returns>
    public Episode? NextEpisode(User user, Guid seriesId, bool resumable)
        => NextUp(user, 1, seriesId, DateTime.MinValue, rewatching: false, resumable).Select(n => n.Item).FirstOrDefault();

    /// <summary>A show's next episode (see <see cref="NextEpisode"/>), as a card.</summary>
    /// <param name="user">The person.</param>
    /// <param name="seriesId">The show.</param>
    /// <param name="options">Fields for the item.</param>
    /// <returns>The episode, or nothing.</returns>
    public QueryResult<BaseItemDto> NextEpisodeList(User user, Guid seriesId, DtoOptions options)
        => new(_dto.GetBaseItemDtos(NextEpisode(user, seriesId, resumable: false) is { } ep ? new List<BaseItem> { ep } : new List<BaseItem>(), options, user));

    private static DateTime Cutoff(int nextUpDays) => nextUpDays > 0 ? DateTime.UtcNow.AddDays(-nextUpDays) : DateTime.MinValue;

    // Jellyfin's Next up (one show's, with a series id), then the shows being watched again it leaves out. Each comes
    // with when its show was last played, looked up only when rewatches have to be slotted in (null: Jellyfin's order).
    private List<(Episode Item, DateTime? At)> NextUp(User user, int limit, Guid seriesId, DateTime cutoff, bool rewatching, bool resumable)
    {
        var next = _tv.GetNextUp(
            new NextUpQuery
            {
                User = user,
                SeriesId = seriesId == Guid.Empty ? null : seriesId,
                Limit = limit,
                EnableResumable = resumable,
                EnableRewatching = rewatching,
                EnableTotalRecordCount = false,
                NextUpDateCutoff = cutoff
            },
            new DtoOptions(false)).Items.OfType<Episode>().Select(e => (Item: e, At: (DateTime?)null)).ToList();
        var again = Rewatches(user, seriesId, cutoff, resumable, next.Select(n => n.Item.SeriesId).ToHashSet(), limit);
        if (again.Count == 0)
        {
            return next;
        }

        // Slotted in as Jellyfin orders Next up: the show played last first.
        return next.Select(n => (n.Item, At: (DateTime?)ShowLastPlayed(user, n.Item.SeriesId)))
            .Concat(again.Select(a => (a.Item, At: (DateTime?)a.At)))
            .OrderByDescending(n => n.At)
            .Take(limit)
            .ToList();
    }

    // Shows being watched again. Jellyfin's Next up offers the episode after the furthest one seen, so once a person has
    // seen up to the newest episode, starting the show over leaves it out of Next up (and of Continue watching, between
    // two episodes) unless they turned on "Include shows I'm rewatching". A show counts here when its newest episode was
    // seen and the episode finished last comes before it; its next episode is the one after that. Only real plays count
    // (watched to the end or past the middle, from the play log): marking a show watched sets last played dates too.
    private List<(Episode Item, DateTime At)> Rewatches(User user, Guid seriesId, DateTime cutoff, bool resumable, HashSet<Guid> skip, int limit)
    {
        var userId = user.Id.ToString("N");

        // As Jellyfin's Next up: the shows played last, without the libraries hidden from "Latest" (unless asked for one).
        var shown = seriesId == Guid.Empty ? ShownLibraries(user) : [];
        var shows = (seriesId != Guid.Empty ? [seriesId] : _db.RecentShows(userId, cutoff, limit).Select(Guid.Parse))
            .Where(s => !skip.Contains(s))
            .Where(s => shown.Length == 0 || (_library.GetItemById(s) is { } series && _library.GetCollectionFolders(series).Any(f => shown.Contains(f.Id))))
            .ToArray();
        if (shows.Length == 0)
        {
            return [];
        }

        var episodes = _library.GetItemList(new InternalItemsQuery(user)
        {
            AncestorIds = shows,
            IncludeItemTypes = [BaseItemKind.Episode],
            IsVirtualItem = false,
            Recursive = true,
            DtoOptions = new DtoOptions(false)
        }).OfType<Episode>().Where(e => !IsSpecial(e) && shows.Contains(e.SeriesId)).ToList();
        var data = _userData.GetUserDataBatch(episodes, user);
        var found = new List<(Episode, DateTime)>();
        foreach (var show in shows)
        {
            var eps = episodes.Where(e => e.SeriesId == show).OrderBy(Order).ToList();
            if (eps.Count < 2)
            {
                continue;
            }

            var last = eps.IndexOf(eps.MaxBy(e => LastPlayed(data, e))!);
            var at = LastPlayed(data, eps[last]);
            if (at == DateTime.MinValue || at < cutoff || last == eps.Count - 1 || !Played(data, eps[last]) || !Played(data, eps[^1]))
            {
                continue;
            }

            var next = eps[last + 1];
            if ((!resumable && data.TryGetValue(next.Id, out var d) && d.PlaybackPositionTicks > 0)
                || !_db.WatchedAt(userId, eps[last].Id.ToString("N"), at))
            {
                continue;
            }

            found.Add((next, at));
        }

        return found;
    }

    private static bool Played(Dictionary<Guid, UserItemData> data, BaseItem item) => data.TryGetValue(item.Id, out var d) && d.Played;

    // When any episode of a show was last played.
    private DateTime ShowLastPlayed(User user, Guid seriesId)
    {
        var last = _library.GetItemList(new InternalItemsQuery(user)
        {
            AncestorIds = [seriesId],
            IncludeItemTypes = [BaseItemKind.Episode],
            IsVirtualItem = false,
            Recursive = true,
            OrderBy = [(ItemSortBy.DatePlayed, SortOrder.Descending)],
            Limit = 1,
            DtoOptions = new DtoOptions(false)
        });
        return last.Count > 0 && _userData.GetUserData(user, last[0])?.LastPlayedDate is { } at ? at : DateTime.MinValue;
    }

    // The libraries the person shows in Continue watching: Jellyfin's resume list leaves out the ones they hid from
    // "Latest" (Settings · Home screen), and so does this one.
    private Guid[] ShownLibraries(User user)
    {
        var excluded = user.GetPreferenceValues<Guid>(PreferenceKind.LatestItemExcludes);
        if (excluded.Length == 0)
        {
            return [];
        }

        return _library.GetUserRootFolder().GetChildren(user, true)
            .Where(f => f is Folder && !excluded.Contains(f.Id))
            .Select(f => f.Id)
            .ToArray();
    }

    // Episodes the person moved past: one with a later episode of the same show watched or in progress since, or, for
    // a show with several in progress, all but the one played last. Their resume points stay; they just don't show.
    // Specials don't count as moving on, and are moved past by anything played after them. A later episode only
    // opened for a moment (no resume point, not watched) doesn't count: the show would drop out of Continue watching
    // and Next up both.
    private HashSet<Guid> MovedPast(User user, Guid seriesId, List<Episode> inProgress, Dictionary<Guid, UserItemData> data)
    {
        var hidden = new HashSet<Guid>();
        var watched = _library.GetItemList(new InternalItemsQuery(user)
        {
            AncestorIds = [seriesId],
            IncludeItemTypes = [BaseItemKind.Episode],
            IsPlayed = true,
            IsVirtualItem = false,
            Recursive = true,
            OrderBy = [(ItemSortBy.DatePlayed, SortOrder.Descending)],
            Limit = ShowHistory,
            DtoOptions = new DtoOptions(false)
        }).OfType<Episode>().Where(w => inProgress.All(e => e.Id != w.Id)).ToList();
        var watchedData = _userData.GetUserDataBatch(watched, user);
        var history = inProgress.Select(e => (Ep: e, At: LastPlayed(data, e)))
            .Concat(watched.Select(e => (Ep: e, At: LastPlayed(watchedData, e))))
            .ToList();

        foreach (var ep in inProgress)
        {
            var at = LastPlayed(data, ep);
            if (history.Any(h => h.Ep.Id != ep.Id && h.At > at && !IsSpecial(h.Ep) && (IsSpecial(ep) || Order(h.Ep).CompareTo(Order(ep)) > 0)))
            {
                hidden.Add(ep.Id);
            }
        }

        foreach (var ep in inProgress.Where(e => !hidden.Contains(e.Id)).OrderByDescending(e => LastPlayed(data, e)).Skip(1))
        {
            hidden.Add(ep.Id);
        }

        return hidden;
    }

    private static DateTime LastPlayed(Dictionary<Guid, UserItemData> data, BaseItem item)
        => data.TryGetValue(item.Id, out var d) && d.LastPlayedDate is { } at ? at : DateTime.MinValue;

    private static bool IsSpecial(Episode ep) => ep.ParentIndexNumber == 0;

    private static (int Season, int Episode) Order(Episode ep) => (ep.ParentIndexNumber ?? 0, ep.IndexNumber ?? 0);

    /// <summary>
    /// Takes a title out of Continue watching without marking it watched: its resume point goes. For an episode, the
    /// show's other episodes in progress go too: they were hidden behind it, and would otherwise take its place.
    /// </summary>
    /// <param name="user">The person.</param>
    /// <param name="item">The title.</param>
    public void Remove(User user, BaseItem item)
    {
        var titles = new List<BaseItem> { item };
        if (item is Episode { SeriesId: var seriesId } && seriesId != Guid.Empty)
        {
            titles.AddRange(_library.GetItemList(new InternalItemsQuery(user)
            {
                AncestorIds = [seriesId],
                IncludeItemTypes = [BaseItemKind.Episode],
                IsResumable = true,
                Recursive = true,
                DtoOptions = new DtoOptions(false)
            }).Where(e => e.Id != item.Id));
        }

        foreach (var title in titles)
        {
            // Through the server's cached copy, as in Finish.
            var target = _library.GetItemById(title.Id) ?? title;
            var data = _userData.GetUserData(user, target);
            if (data is null || data.PlaybackPositionTicks <= 0)
            {
                continue;
            }

            data.PlaybackPositionTicks = 0;
            _userData.SaveUserData(user, target, data, UserDataSaveReason.UpdateUserData, CancellationToken.None);
        }
    }

    // ── Credits ──

    private void OnStopped(object? sender, PlaybackStopEventArgs e)
    {
        if (e.PlayedToCompletion || e.Item is not Video item || item is Trailer || item.ExtraType is not null
            || e.Users is not { Count: > 0 } || e.PlaybackPositionTicks is not { } position)
        {
            return;
        }

        var users = e.Users.ToList();
        _ = Task.Run(async () =>
        {
            try
            {
                if (await InCreditsAsync(item, position).ConfigureAwait(false))
                {
                    foreach (var user in users)
                    {
                        Finish(user, item);
                    }
                }
            }
            catch (Exception ex)
            {
                _logger.LogWarning(ex, "Seedy couldn't check whether {Item} stopped in its credits", item.Name);
            }
        });
    }

    // Whether a position is in the credits (or after them): past the start of an Outro segment in the second half.
    // An "outro" in the first half is a bad detection.
    private async Task<bool> InCreditsAsync(BaseItem item, long position)
    {
        var runtime = item.RunTimeTicks ?? 0;
        if (position <= 0 || runtime <= 0 || !_segments.HasSegments(item.Id))
        {
            return false;
        }

        var outros = await _segments.GetSegmentsAsync(item, [MediaSegmentType.Outro], _library.GetLibraryOptions(item), true).ConfigureAwait(false);
        return outros.Any(s => s.EndTicks > s.StartTicks && s.StartTicks >= runtime / 2 && position >= s.StartTicks - Slack);
    }

    // Marks a title watched and drops its resume point, as Jellyfin does when playback ends near the end.
    // Saved through the server's cached copy of the item: saving refreshes the user data held on the instance it's
    // given, and a query's fresh instance would leave the cached one (what /Items/{id} reads) out of date.
    private void Finish(User user, BaseItem item)
    {
        item = _library.GetItemById(item.Id) ?? item;
        var data = _userData.GetUserData(user, item);
        if (data is null || data.Played || data.PlaybackPositionTicks <= 0)
        {
            return;
        }

        data.Played = true;
        data.PlaybackPositionTicks = 0;
        _userData.SaveUserData(user, item, data, UserDataSaveReason.PlaybackFinished, CancellationToken.None);
        _logger.LogInformation("Seedy marked {Item} watched for {User}: it stopped in the credits", item.Name, user.Username);
    }
}
