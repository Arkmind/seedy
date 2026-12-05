using System;
using System.Collections.Generic;
using System.Globalization;
using System.Linq;
using System.Threading;
using System.Threading.Tasks;
using Jellyfin.Data;
using Jellyfin.Data.Enums;
using Jellyfin.Data.Queries;
using Jellyfin.Database.Implementations.Entities;
using Jellyfin.Database.Implementations.Enums;
using Jellyfin.Plugin.Seedy.Api;
using Jellyfin.Plugin.Seedy.Data;
using Jellyfin.Plugin.Seedy.Services.Media;
using MediaBrowser.Common.Net;
using MediaBrowser.Controller.Configuration;
using MediaBrowser.Controller.Devices;
using MediaBrowser.Controller.Dto;
using MediaBrowser.Controller.Entities;
using MediaBrowser.Controller.Entities.TV;
using MediaBrowser.Controller.Library;
using MediaBrowser.Model.Entities;
using Microsoft.Extensions.Hosting;
using Microsoft.Extensions.Logging;

namespace Jellyfin.Plugin.Seedy.Services;

/// <summary>
/// "Tell me when a request is ready" in browsers (Settings · Profile): every 5 minutes Seedy looks at the requests of
/// each profile that has a browser subscribed (Seerr's, and music and books when the server tells people about those),
/// and sends a notification when one is approved or ready, as the Android app does on phones. What each request was
/// at the last look is kept per profile; the first look only records it. A browser stops getting them when its device
/// is signed out, when the browser drops the subscription, or when the profile turns the setting off.
/// </summary>
public sealed class RequestAlerts : IHostedService, IDisposable
{
    private static readonly TimeSpan Every = TimeSpan.FromMinutes(5);

    private readonly SeedyDatabase _db;
    private readonly WebPush _push;
    private readonly SeerrService _seerr;
    private readonly MediaRequestService _media;
    private readonly PrefsService _prefs;
    private readonly IUserManager _users;
    private readonly IDeviceManager _devices;
    private readonly ILibraryManager _library;
    private readonly IServerConfigurationManager _config;
    private readonly ILogger<RequestAlerts> _logger;

    // One look at a time (the 5-minute round and a browser that just subscribed may meet).
    private readonly SemaphoreSlim _gate = new(1, 1);
    private CancellationTokenSource? _stop;
    private Task? _loop;

    /// <summary>
    /// Initializes a new instance of the <see cref="RequestAlerts"/> class.
    /// </summary>
    /// <param name="db">Database.</param>
    /// <param name="push">Web Push.</param>
    /// <param name="seerr">Seerr.</param>
    /// <param name="media">Music and book requests.</param>
    /// <param name="prefs">Profile preferences.</param>
    /// <param name="users">User manager.</param>
    /// <param name="devices">Device manager.</param>
    /// <param name="library">Library manager.</param>
    /// <param name="config">Server configuration.</param>
    /// <param name="logger">Logger.</param>
    public RequestAlerts(
        SeedyDatabase db,
        WebPush push,
        SeerrService seerr,
        MediaRequestService media,
        PrefsService prefs,
        IUserManager users,
        IDeviceManager devices,
        ILibraryManager library,
        IServerConfigurationManager config,
        ILogger<RequestAlerts> logger)
    {
        _db = db;
        _push = push;
        _seerr = seerr;
        _media = media;
        _prefs = prefs;
        _users = users;
        _devices = devices;
        _library = library;
        _config = config;
        _logger = logger;
    }

    /// <summary>Where a request is, as far as its notifications go.</summary>
    public enum Stage
    {
        /// <summary>Waiting for an admin.</summary>
        Waiting,

        /// <summary>Approved, on its way.</summary>
        Approved,

        /// <summary>On the server.</summary>
        Ready,

        /// <summary>Declined or failed.</summary>
        Closed
    }

    /// <inheritdoc />
    public Task StartAsync(CancellationToken cancellationToken)
    {
        _stop = new CancellationTokenSource();
        _loop = Task.Run(() => Loop(_stop.Token), CancellationToken.None);
        return Task.CompletedTask;
    }

    /// <inheritdoc />
    public async Task StopAsync(CancellationToken cancellationToken)
    {
        if (_stop is null || _loop is null)
        {
            return;
        }

        await _stop.CancelAsync().ConfigureAwait(false);
        await Task.WhenAny(_loop, Task.Delay(Timeout.Infinite, cancellationToken)).ConfigureAwait(false);
    }

    /// <inheritdoc />
    public void Dispose()
    {
        _stop?.Dispose();
        _gate.Dispose();
    }

    /// <summary>A browser just subscribed for a profile: a first look now, so what moves on from here is told.</summary>
    /// <param name="userId">User id ("N").</param>
    public void Subscribed(string userId)
    {
        var ct = _stop?.Token ?? CancellationToken.None;
        _ = Task.Run(
            async () =>
            {
                try
                {
                    await LookAsync(userId, ct).ConfigureAwait(false);
                }
#pragma warning disable CA1031 // A failed first look is just made again by the next round.
                catch (Exception ex) when (ex is not OperationCanceledException)
#pragma warning restore CA1031
                {
                    _logger.LogWarning(ex, "Seedy's first look at a profile's requests failed");
                }
            },
            CancellationToken.None);
    }

    /// <summary>A browser stopped getting a profile's notifications: with none left, forget what was seen, so turning
    /// them back on starts with a quiet first look.</summary>
    /// <param name="userId">User id ("N").</param>
    public void Unsubscribed(string userId)
    {
        if (_db.PushSubscriptions(userId).Count == 0)
        {
            _db.SaveRequestWatch(userId, null);
        }
    }

    private async Task Loop(CancellationToken ct)
    {
        try
        {
            await Task.Delay(TimeSpan.FromMinutes(1), ct).ConfigureAwait(false);
            while (!ct.IsCancellationRequested)
            {
                foreach (var userId in _db.PushSubscriptions().Select(s => s.UserId).Distinct(StringComparer.Ordinal).ToList())
                {
                    try
                    {
                        await LookAsync(userId, ct).ConfigureAwait(false);
                    }
#pragma warning disable CA1031 // One profile's failure doesn't stop the others'.
                    catch (Exception ex) when (ex is not OperationCanceledException)
#pragma warning restore CA1031
                    {
                        _logger.LogWarning(ex, "Seedy couldn't look at a profile's requests for notifications");
                    }
                }

                await Task.Delay(Every, ct).ConfigureAwait(false);
            }
        }
        catch (OperationCanceledException)
        {
            // Server stopping.
        }
    }

    // ── One look ──

    private sealed record Watched(string Key, Stage Stage);

    private sealed record Change(string Key, Stage To);

    /// <summary>Gets a Seerr request's stage: ready once the seasons asked for are in.</summary>
    /// <param name="r">The request.</param>
    /// <returns>Its stage.</returns>
    public static Stage StageOf(RequestDto r) => r switch
    {
        _ when r.Status == "available" || (r.Status == "partial" && r.RequestStatus == "completed") => Stage.Ready,
        _ when r.RequestStatus is "declined" or "failed" => Stage.Closed,
        _ when r.RequestStatus == "pending" => Stage.Waiting,
        _ => Stage.Approved
    };

    /// <summary>Gets a music or book request's stage.</summary>
    /// <param name="r">The request.</param>
    /// <returns>Its stage.</returns>
    public static Stage StageOf(MediaRequestDto r) => r.Status switch
    {
        "ready" => Stage.Ready,
        "pending" => Stage.Waiting,
        "failed" or "declined" or "cancelled" => Stage.Closed,
        _ => Stage.Approved
    };

    private async Task LookAsync(string userId, CancellationToken ct)
    {
        await _gate.WaitAsync(ct).ConfigureAwait(false);
        try
        {
            await LookLockedAsync(userId, ct).ConfigureAwait(false);
        }
        finally
        {
            _gate.Release();
        }
    }

    private async Task LookLockedAsync(string userId, CancellationToken ct)
    {
        var subs = _db.PushSubscriptions(userId);
        var user = Guid.TryParseExact(userId, "N", out var uid) ? _users.GetUserById(uid) : null;
        if (user is null)
        {
            subs.ForEach(s => _db.RemovePushSubscription(s.Endpoint, userId));
            _db.SaveRequestWatch(userId, null);
            return;
        }

        // A browser whose device was signed out of the profile stops.
        var devices = _devices.GetDevices(new DeviceQuery { UserId = user.Id }).Items.Select(d => d.DeviceId).ToHashSet(StringComparer.Ordinal);
        foreach (var gone in subs.Where(s => !devices.Contains(s.DeviceId)))
        {
            _db.RemovePushSubscription(gone.Endpoint, userId);
        }

        subs = subs.Where(s => devices.Contains(s.DeviceId)).ToList();
        if (subs.Count == 0 || !_prefs.Get(userId).NotifyRequests || user.HasPermission(PermissionKind.IsDisabled))
        {
            _db.SaveRequestWatch(userId, null);
            return;
        }

        var seerr = await SeerrRequestsAsync(user, ct).ConfigureAwait(false);
        var media = await MediaRequestsAsync(user, ct).ConfigureAwait(false);
        // One of them didn't answer: look again next time rather than forget its requests.
        if (seerr is null || media is null)
        {
            return;
        }

        var now = seerr.Select(r => new Watched("seerr:" + r.RequestId.ToString(CultureInfo.InvariantCulture), StageOf(r)))
            .Concat(media.Select(r => new Watched("media:" + r.Id, StageOf(r))))
            .ToList();
        var changes = Diff(Decode(_db.RequestWatch(userId)), now);
        _db.SaveRequestWatch(userId, Encode(now));
        if (changes.Count == 0)
        {
            return;
        }

        var seerrBy = seerr.ToDictionary(r => "seerr:" + r.RequestId.ToString(CultureInfo.InvariantCulture), StringComparer.Ordinal);
        var mediaBy = media.ToDictionary(r => "media:" + r.Id, StringComparer.Ordinal);
        foreach (var lang in subs.Select(s => Words.Lang(s.Lang)).Distinct(StringComparer.Ordinal))
        {
            var notes = changes.Select(c => seerrBy.TryGetValue(c.Key, out var r) ? SeerrNote(user, r, c, lang)
                    : mediaBy.TryGetValue(c.Key, out var m) ? MediaNote(m, c, lang)
                    : null)
                .OfType<Note>()
                .ToList();
            foreach (var s in subs.Where(s => Words.Lang(s.Lang) == lang))
            {
                foreach (var note in notes)
                {
                    var result = await _push.SendAsync(s, note.Message(userId), WebPush.TopicOf(userId + note.Key), ct).ConfigureAwait(false);
                    if (result == PushResult.Gone)
                    {
                        // The browser dropped it, for every profile.
                        _db.RemovePushSubscription(s.Endpoint, null);
                        break;
                    }
                }
            }
        }

        Unsubscribed(userId);
    }

    private async Task<List<RequestDto>?> SeerrRequestsAsync(User user, CancellationToken ct)
    {
        if (!SeerrService.IsConfigured || user.MaxParentalRatingScore is not null)
        {
            return [];
        }

        try
        {
            // The account is never made from here: that waits for the person to open Requests.
            var (account, _) = await _seerr.AccountFor(user, ct).ConfigureAwait(false);
            return account is null ? [] : (await _seerr.RequestListAsync(account.Id, false, "all", "added", 0, 100, ct).ConfigureAwait(false)).Results;
        }
        catch (SeerrException ex)
        {
            _logger.LogDebug("Seerr didn't answer for {User}'s notifications: {Message}", user.Username, ex.Message);
            return null;
        }
    }

    private async Task<List<MediaRequestDto>?> MediaRequestsAsync(User user, CancellationToken ct)
    {
        if (!ConfigMapper.Current.MediaNotifyOnReady || !(MediaRequestService.MusicEnabled || MediaRequestService.BooksEnabled))
        {
            return [];
        }

        try
        {
            return (await _media.ListAsync(user, false, null, ct).ConfigureAwait(false)).Results;
        }
        catch (MediaServiceException ex)
        {
            _logger.LogDebug("Music and book requests didn't answer for {User}'s notifications: {Message}", user.Username, ex.Message);
            return null;
        }
    }

    /// <summary>What moved on since the last look: approved (it was waiting) or ready (it wasn't). With no last look,
    /// nothing. A request seen for the first time that's already ready arrived between two looks, so it counts; one
    /// approved straight away doesn't (the person just asked).</summary>
    private static List<Change> Diff(Dictionary<string, Stage>? before, List<Watched> now)
    {
        if (before is null)
        {
            return [];
        }

        var changes = new List<Change>();
        foreach (var w in now)
        {
            Stage? was = before.TryGetValue(w.Key, out var b) ? b : null;
            if ((w.Stage == Stage.Ready && was != Stage.Ready) || (w.Stage == Stage.Approved && was == Stage.Waiting))
            {
                changes.Add(new Change(w.Key, w.Stage));
            }
        }

        return changes;
    }

    private static string Encode(List<Watched> now) => string.Join(';', now.Select(w => w.Key + "=" + w.Stage));

    private static Dictionary<string, Stage>? Decode(string? text)
    {
        if (text is null)
        {
            return null;
        }

        var map = new Dictionary<string, Stage>(StringComparer.Ordinal);
        foreach (var part in text.Split(';', StringSplitOptions.RemoveEmptyEntries))
        {
            var at = part.LastIndexOf('=');
            if (at > 0 && Enum.TryParse<Stage>(part[(at + 1)..], out var stage))
            {
                map[part[..at]] = stage;
            }
        }

        return map;
    }

    // ── What the notifications say (board "Android · Notification shade", in a browser) ──

    private sealed record Button(string Title, string Url);

    private sealed record Note(string Key, string Title, string Body, string Url, string? Icon = null, string? Image = null, List<Button>? Buttons = null, string Lang = "en")
    {
        public object Message(string userId) => new Dictionary<string, object?>
        {
            ["title"] = Title,
            ["body"] = Body,
            ["url"] = Url,
            ["tag"] = "seedy-request:" + userId + ":" + Key,
            ["icon"] = Icon,
            ["image"] = Image,
            ["lang"] = Lang,
            ["actions"] = (Buttons ?? []).Select(a => new Dictionary<string, string> { ["title"] = a.Title, ["url"] = a.Url }).ToList()
        };
    }

    // The server's base URL ("" or "/jellyfin").
    private string Root => _config.GetNetworkConfiguration().BaseUrl?.TrimEnd('/') ?? string.Empty;

    // Seedy's pages, at the server address or under /seedy.
    private string Page(string path) => Root + (RootRedirectStartupFilter.AtRoot ? string.Empty : "/seedy") + path;

    private string Image(Guid id, ImageType type, int width)
        => string.Create(CultureInfo.InvariantCulture, $"{Root}/Items/{id:N}/Images/{type}?maxWidth={width}&quality=90");

    private static string? Tmdb(string? path, string size)
        => string.IsNullOrEmpty(path) ? null : path.StartsWith("http", StringComparison.Ordinal) ? path : "https://image.tmdb.org/t/p/" + size + path;

    private static string SeasonList(string lang, List<int> seasons)
    {
        var n = seasons.OrderBy(s => s).Select(s => s.ToString(CultureInfo.InvariantCulture)).ToList();
        return n.Count <= 1
            ? Words.T(lang, "Season {n}", ("n", n.FirstOrDefault() ?? string.Empty))
            : Words.T(lang, "Seasons {list} and {last}", ("list", string.Join(", ", n.SkipLast(1))), ("last", n[^1]));
    }

    private Note SeerrNote(User user, RequestDto r, Change c, string lang)
    {
        var key = "seerr:" + r.RequestId.ToString(CultureInfo.InvariantCulture);
        var item = Guid.TryParse(r.JellyfinItemId, out var g) ? _library.GetItemById(g) : null;
        var requests = Page("/requests/my");
        var open = item is not null ? Page("/details/" + item.Id.ToString("N")) : Page($"/request/{r.MediaType}/{r.TmdbId.ToString(CultureInfo.InvariantCulture)}");
        var poster = item?.HasImage(ImageType.Primary) == true ? Image(item.Id, ImageType.Primary, 192) : Tmdb(r.PosterPath, "w185");
        var tv = r.MediaType == "tv";
        var seasons = (r.Seasons ?? []).OrderBy(s => s).ToList();
        if (c.To == Stage.Approved)
        {
            var what = tv ? (seasons.Count > 0 ? SeasonList(lang, seasons) : Words.T(lang, "All seasons")) : Words.T(lang, "Movie");
            return new Note(
                key,
                Words.T(lang, "Request approved"),
                Words.T(lang, "{title} · {what}. {service} is looking for it now.", ("title", r.Title), ("what", what), ("service", tv ? "Sonarr" : "Radarr")),
                requests,
                poster,
                Lang: lang);
        }

        if (!tv)
        {
            var actions = new List<Button>();
            if (item is not null)
            {
                actions.Add(new Button(Words.T(lang, "Play"), Page("/play/" + item.Id.ToString("N"))));
            }

            actions.Add(new Button(Words.T(lang, "Details"), open));
            var backdrop = item?.HasImage(ImageType.Backdrop) == true ? Image(item.Id, ImageType.Backdrop, 720) : Tmdb(r.BackdropPath, "w780");
            return new Note(key, Words.T(lang, "{title} is ready", ("title", r.Title)), Words.T(lang, "The movie you asked for is on the server."), open, poster, backdrop, actions, lang);
        }

        var library = item is null ? null : _library.GetCollectionFolders(item).FirstOrDefault()?.Name;
        var text = (library, seasons.Count) switch
        {
            (not null, 1) => Words.T(lang, "Season {n}, which you asked for, is in {library} now.", ("n", seasons[0]), ("library", library)),
            (not null, > 1) => Words.T(lang, "{seasons}, which you asked for, are in {library} now.", ("seasons", SeasonList(lang, seasons)), ("library", library)),
            _ => Words.T(lang, "The show you asked for is on the server.")
        };
        var list = new List<Button>();
        // "Play S3 E1": the first episode of the first season asked for.
        if (item is not null && FirstEpisode(user, item.Id, seasons.Count > 0 ? seasons[0] : null) is { } first)
        {
            var tag = Words.T(lang, "S{s} E{e}", ("s", first.ParentIndexNumber ?? 0), ("e", first.IndexNumber ?? 0));
            list.Add(new Button(Words.T(lang, "Play {episode}", ("episode", tag)), Page("/play/" + first.Id.ToString("N"))));
        }

        list.Add(new Button(Words.T(lang, "See request"), requests));
        return new Note(key, Words.T(lang, "{title} is ready to watch", ("title", r.Title)), text, open, poster, null, list, lang);
    }

    private Episode? FirstEpisode(User user, Guid seriesId, int? season)
    {
        var query = new InternalItemsQuery(user)
        {
            AncestorIds = [seriesId],
            IncludeItemTypes = [BaseItemKind.Episode],
            IsVirtualItem = false,
            Recursive = true,
            OrderBy = [(ItemSortBy.ParentIndexNumber, SortOrder.Ascending), (ItemSortBy.IndexNumber, SortOrder.Ascending)],
            Limit = 40,
            DtoOptions = new DtoOptions(false)
        };
        if (season is not null)
        {
            query.ParentIndexNumber = season;
        }

        // Specials don't start a show.
        return _library.GetItemList(query).OfType<Episode>().FirstOrDefault(e => e.ParentIndexNumber is > 0 && e.IndexNumber is not null);
    }

    private Note MediaNote(MediaRequestDto r, Change c, string lang)
    {
        var key = "media:" + r.Id;
        var requests = Page("/requests/my");
        var item = Guid.TryParse(r.ItemId, out var g) ? _library.GetItemById(g) : null;
        var cover = item?.HasImage(ImageType.Primary) == true ? Image(item.Id, ImageType.Primary, 192) : r.CoverUrl;
        if (c.To == Stage.Approved)
        {
            var what = r.Mode switch
            {
                "artist" => Words.T(lang, "whole discography"),
                "future" => Words.T(lang, "new releases"),
                "albums" => r.Albums.Count == 1 ? r.Albums[0].Title : Words.Tn(lang, r.Albums.Count, "{n} album", "{n} albums"),
                _ => r.Subtitle ?? string.Empty
            };
            var service = MediaRequestService.ServiceName(r.Service);
            var text = string.IsNullOrWhiteSpace(what)
                ? Words.T(lang, "{title}. {service} is looking for it now.", ("title", r.Title), ("service", service))
                : Words.T(lang, "{title} · {what}. {service} is looking for it now.", ("title", r.Title), ("what", what), ("service", service));
            return new Note(key, Words.T(lang, "Request approved"), text, requests, cover, Lang: lang);
        }

        // Where the Requests page's ready button goes: the reader for e-books and comics, the item's page otherwise.
        var open = item is null ? requests
            : r.Kind == "book" && (r.Formats.Contains("ebook") || r.Formats.Contains("comic")) ? Page("/read/" + item.Id.ToString("N"))
            : Page("/details/" + item.Id.ToString("N"));
        return new Note(
            key,
            Words.T(lang, "{title} is ready", ("title", r.Title)),
            r.Kind == "music" ? Words.T(lang, "The music you asked for is on the server.") : Words.T(lang, "The book you asked for is on the server."),
            open,
            cover,
            null,
            [new Button(Words.T(lang, "See request"), requests)],
            lang);
    }
}
