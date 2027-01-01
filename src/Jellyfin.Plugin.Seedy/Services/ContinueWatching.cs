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

    // An episode before the furthest one seen takes the show's place once played this long (half, for a short one).
    private static readonly TimeSpan GoingBack = TimeSpan.FromMinutes(10);

    // Jellyfin dates a play a moment after the play log closes it.
    private static readonly TimeSpan SameTime = TimeSpan.FromMinutes(2);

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
    /// Jellyfin for it, except in the shows the person went back in (a rewatch, a season slept through): there it's the
    /// episode after the one they last watched through.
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
    /// when the person went back in the show, the one after the episode they last watched through.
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

    // Jellyfin's Next up (one show's, with a series id), with the shows the person went back in moved back. Each comes
    // with when its show was last played, looked up only when those have to be slotted in (null: Jellyfin's order).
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
        var back = Rewinds(user, seriesId, cutoff, limit);
        if (back.Count == 0)
        {
            return next;
        }

        // A show the person went back in goes on from there, in place of Jellyfin's pick, slotted in as Jellyfin orders
        // Next up (the show played last first). Its episode in progress is in Continue watching.
        var inProgress = _userData.GetUserDataBatch(back.Values.Select(b => (BaseItem)b.Item).ToList(), user)
            .Where(d => d.Value.PlaybackPositionTicks > 0).Select(d => d.Key).ToHashSet();
        return next.Where(n => !back.ContainsKey(n.Item.SeriesId))
            .Select(n => (n.Item, At: (DateTime?)ShowLastPlayed(user, n.Item.SeriesId)))
            .Concat(back.Values.Where(b => resumable || !inProgress.Contains(b.Item.Id)).Select(b => (b.Item, At: (DateTime?)b.At)))
            .OrderByDescending(n => n.At)
            .Take(limit)
            .ToList();
    }

    // The shows the person went back in (see Rewind), each with the episode they're back at and when they watched the
    // one before it through. As Jellyfin's Next up: the shows played last, without the libraries hidden from "Latest"
    // (unless asked for one show).
    private Dictionary<Guid, (Episode Item, DateTime At)> Rewinds(User user, Guid seriesId, DateTime cutoff, int limit)
    {
        var shown = seriesId == Guid.Empty ? ShownLibraries(user) : [];
        var through = _db.WatchedThrough(user.Id.ToString("N"), cutoff, seriesId == Guid.Empty ? null : seriesId.ToString("N"), limit)
            .Select(t => (Show: Guid.Parse(t.ShowId), Item: Guid.Parse(t.ItemId), t.At))
            .Where(t => shown.Length == 0 || (_library.GetItemById(t.Show) is { } series && _library.GetCollectionFolders(series).Any(f => shown.Contains(f.Id))))
            .ToList();
        var found = new Dictionary<Guid, (Episode, DateTime)>();
        if (through.Count == 0)
        {
            return found;
        }

        var episodes = ShowEpisodes(user, through.Select(t => t.Show).ToArray());
        var data = _userData.GetUserDataBatch(episodes.Values.SelectMany(e => e).ToList(), user);
        foreach (var t in through)
        {
            if (episodes.TryGetValue(t.Show, out var eps) && Rewind(eps, data, t.Item, t.At) is >= 0 and var i)
            {
                found[t.Show] = (eps[i], t.At);
            }
        }

        return found;
    }

    // Where the person went back to in a show: the episode after the one they last watched through (an episode played
    // to the end, see SeedyDatabase.WatchedThrough), when that one comes before episodes they'd already seen and they
    // haven't seen (or marked watched) the furthest one since. That's a rewatch, or going back after sleeping through a
    // season with autoplay on. -1 when the show goes on from the furthest episode seen, as Jellyfin's Next up has it.
    private static int Rewind(List<Episode> eps, Dictionary<Guid, UserItemData> data, Guid through, DateTime at)
    {
        var w = eps.FindIndex(e => e.Id == through);
        var furthest = eps.FindLastIndex(e => Played(data, e));
        return w >= 0 && w < furthest && LastPlayed(data, eps[furthest]) <= at + SameTime ? w + 1 : -1;
    }

    // Shows' regular episodes (specials apart), in order.
    private Dictionary<Guid, List<Episode>> ShowEpisodes(User user, Guid[] shows)
        => _library.GetItemList(new InternalItemsQuery(user)
        {
            AncestorIds = shows,
            IncludeItemTypes = [BaseItemKind.Episode],
            IsVirtualItem = false,
            Recursive = true,
            DtoOptions = new DtoOptions(false)
        }).OfType<Episode>().Where(e => !IsSpecial(e) && shows.Contains(e.SeriesId))
            .GroupBy(e => e.SeriesId).ToDictionary(g => g.Key, g => g.OrderBy(Order).ToList());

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

        var furthest = watched.Where(e => !IsSpecial(e)).Concat(inProgress.Where(e => !IsSpecial(e) && Played(data, e)))
            .Select(e => ((int, int)?)Order(e)).Max();
        GoneBack(user, seriesId, inProgress, data, furthest, hidden);

        foreach (var ep in inProgress.Where(e => !hidden.Contains(e.Id)).OrderByDescending(e => LastPlayed(data, e)).Skip(1))
        {
            hidden.Add(ep.Id);
        }

        return hidden;
    }

    // Going back in a show. Once the person watched an earlier episode through (see Rewind), the episodes in progress
    // further on, from before, give way to the one after it. And an episode in progress before the furthest one seen
    // only takes the show's place once played long enough, or when it's that next one: playing a bit of an old episode
    // (for screenshots, say) doesn't move the show back. `furthest` comes from the recent history, so the show's
    // episodes are only listed when something might go back.
    private void GoneBack(User user, Guid seriesId, List<Episode> inProgress, Dictionary<Guid, UserItemData> data, (int, int)? furthest, HashSet<Guid> hidden)
    {
        var userId = user.Id.ToString("N");
        var through = _db.WatchedThrough(userId, DateTime.MinValue, seriesId.ToString("N"), 1).Select(t => (Item: Guid.Parse(t.ItemId), t.At)).FirstOrDefault();
        var throughEp = through.Item == Guid.Empty ? null : _library.GetItemById(through.Item) as Episode;
        var open = inProgress.Where(e => !hidden.Contains(e.Id) && !IsSpecial(e)).ToList();
        var maybe = open.Any(e => (furthest is { } f && Order(e).CompareTo(f) < 0)
            || (throughEp is not null && Order(e).CompareTo(Order(throughEp)) > 0 && LastPlayed(data, e) < through.At));
        if (!maybe)
        {
            return;
        }

        var eps = ShowEpisodes(user, [seriesId]).GetValueOrDefault(seriesId) ?? [];
        var all = _userData.GetUserDataBatch(eps, user);
        var last = eps.FindLastIndex(e => Played(all, e));
        var back = throughEp is null ? -1 : Rewind(eps, all, through.Item, through.At);
        foreach (var ep in open)
        {
            var i = eps.FindIndex(e => e.Id == ep.Id);
            if (i < 0 || i == back)
            {
                continue;
            }

            var leftBehind = back >= 0 && i >= back && LastPlayed(data, ep) < through.At;
            if (leftBehind || (i < last && !PlayedLongEnough(userId, ep, LastPlayed(data, ep))))
            {
                hidden.Add(ep.Id);
            }
        }
    }

    private bool PlayedLongEnough(string userId, Episode ep, DateTime at)
    {
        var half = TimeSpan.FromTicks((ep.RunTimeTicks ?? 0) / 2);
        return _db.PlayedAround(userId, ep.Id.ToString("N"), at) >= (half > TimeSpan.Zero && half < GoingBack ? half : GoingBack);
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

    // Marks a title watched and drops its resume point, as Jellyfin does when playback ends near the end. One watched
    // again is already marked (Jellyfin keeps it through a rewatch), but its resume point has to go too.
    // Saved through the server's cached copy of the item: saving refreshes the user data held on the instance it's
    // given, and a query's fresh instance would leave the cached one (what /Items/{id} reads) out of date.
    private void Finish(User user, BaseItem item)
    {
        item = _library.GetItemById(item.Id) ?? item;
        var data = _userData.GetUserData(user, item);
        if (data is null || data.PlaybackPositionTicks <= 0)
        {
            return;
        }

        data.Played = true;
        data.PlaybackPositionTicks = 0;
        _userData.SaveUserData(user, item, data, UserDataSaveReason.PlaybackFinished, CancellationToken.None);
        _logger.LogInformation("Seedy marked {Item} watched for {User}: it stopped in the credits", item.Name, user.Username);
    }
}
