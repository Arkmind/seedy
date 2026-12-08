using System;
using System.Collections.Generic;
using System.Globalization;
using System.Linq;
using System.Threading;
using System.Threading.Tasks;
using Jellyfin.Data.Enums;
using Jellyfin.Plugin.Seedy.Data;
using MediaBrowser.Controller.Entities;
using MediaBrowser.Controller.Entities.Movies;
using MediaBrowser.Controller.Entities.TV;
using MediaBrowser.Controller.Library;
using MediaBrowser.Controller.Providers;
using MediaBrowser.Model.Entities;
using Microsoft.Extensions.Hosting;
using Microsoft.Extensions.Logging;

namespace Jellyfin.Plugin.Seedy.Services;

/// <summary>
/// Asks TMDB for the titles' names and descriptions in Seedy's other languages, through Jellyfin's own TMDB provider
/// (its key, its cache, the same source as the library). A daily task goes through the whole library; titles added
/// or refreshed since are done a couple of minutes later.
/// </summary>
public sealed class TitleLanguagesFetch : IHostedService, IDisposable
{
    // Jellyfin's TMDB provider: the one whose answers follow the language asked for.
    private const string Tmdb = "TheMovieDb";

    // How many TMDB lookups run at once, and how long after a library change the new titles are looked up.
    private const int Lookups = 4;
    private static readonly TimeSpan Settle = TimeSpan.FromMinutes(2);

    // When a text is asked for again: sooner while TMDB had no translation yet (new episodes often get theirs later).
    private static readonly TimeSpan RetryMissing = TimeSpan.FromDays(7);
    private static readonly TimeSpan Refresh = TimeSpan.FromDays(120);

    private static readonly BaseItemKind[] Kinds = [BaseItemKind.Series, BaseItemKind.Season, BaseItemKind.Episode, BaseItemKind.Movie, BaseItemKind.BoxSet];

    private readonly ILibraryManager _library;
    private readonly IProviderManager _providers;
    private readonly TitleLanguages _texts;
    private readonly ILogger<TitleLanguagesFetch> _logger;
    private readonly SemaphoreSlim _running = new(1, 1);
    private readonly HashSet<Guid> _pending = [];
    private readonly Timer _timer;

    /// <summary>
    /// Initializes a new instance of the <see cref="TitleLanguagesFetch"/> class.
    /// </summary>
    /// <param name="library">Library manager.</param>
    /// <param name="providers">Provider manager.</param>
    /// <param name="texts">Title texts.</param>
    /// <param name="logger">Logger.</param>
    public TitleLanguagesFetch(ILibraryManager library, IProviderManager providers, TitleLanguages texts, ILogger<TitleLanguagesFetch> logger)
    {
        _library = library;
        _providers = providers;
        _texts = texts;
        _logger = logger;
        _timer = new Timer(_ => _ = RunPendingAsync(), null, Timeout.Infinite, Timeout.Infinite);
    }

    /// <inheritdoc />
    public Task StartAsync(CancellationToken cancellationToken)
    {
        _library.ItemAdded += OnChanged;
        _library.ItemUpdated += OnChanged;
        _library.ItemRemoved += OnRemoved;
        return Task.CompletedTask;
    }

    /// <inheritdoc />
    public Task StopAsync(CancellationToken cancellationToken)
    {
        _library.ItemAdded -= OnChanged;
        _library.ItemUpdated -= OnChanged;
        _library.ItemRemoved -= OnRemoved;
        _timer.Change(Timeout.Infinite, Timeout.Infinite);
        return Task.CompletedTask;
    }

    /// <inheritdoc />
    public void Dispose()
    {
        _timer.Dispose();
        _running.Dispose();
    }

    /// <summary>Goes through the library: looks up what's missing or old, forgets what's gone.</summary>
    /// <param name="progress">Progress (0–100).</param>
    /// <param name="ct">Cancellation.</param>
    /// <returns>A task.</returns>
    public async Task RunAsync(IProgress<double>? progress, CancellationToken ct)
    {
        await _running.WaitAsync(ct).ConfigureAwait(false);
        try
        {
            var items = _library.GetItemList(new InternalItemsQuery { IncludeItemTypes = Kinds, IsVirtualItem = false, Recursive = true });
            var ids = items.Select(i => i.Id).ToHashSet();
            var gone = _texts.All()
                .Select(t => Guid.TryParse(t.ItemId, out var id) ? id : Guid.Empty)
                .Where(id => !ids.Contains(id))
                .Distinct()
                .Select(id => (id, (string?)null))
                .ToList();
            _texts.Remove(gone);

            // Series before their seasons and episodes, as listed in Kinds.
            var ordered = items.OrderBy(i => Array.IndexOf(Kinds, i.GetBaseItemKind())).ToList();
            await FetchAsync(ordered, progress, ct).ConfigureAwait(false);
            _logger.LogInformation("Title languages: {Count} titles checked, {Gone} gone", ordered.Count, gone.Count);
        }
        finally
        {
            _running.Release();
        }
    }

    private void OnChanged(object? sender, ItemChangeEventArgs e)
    {
        if (e.Item is not (Movie or Series or Season or Episode or BoxSet) || e.Item.IsVirtualItem)
        {
            return;
        }

        lock (_pending)
        {
            _pending.Add(e.Item.Id);
        }

        _timer.Change(Settle, Timeout.InfiniteTimeSpan);
    }

    private void OnRemoved(object? sender, ItemChangeEventArgs e)
    {
        if (e.Item is Movie or Series or Season or Episode or BoxSet)
        {
            _texts.Remove([(e.Item.Id, null)]);
        }
    }

    private async Task RunPendingAsync()
    {
        List<Guid> ids;
        lock (_pending)
        {
            ids = [.. _pending];
            _pending.Clear();
        }

        if (ids.Count == 0)
        {
            return;
        }

        // The daily pass is running: it gets to these too, or the next one does.
        if (!await _running.WaitAsync(0).ConfigureAwait(false))
        {
            return;
        }

        try
        {
            var items = ids.Select(_library.GetItemById).OfType<BaseItem>()
                .OrderBy(i => Array.IndexOf(Kinds, i.GetBaseItemKind()))
                .ToList();
            await FetchAsync(items, null, CancellationToken.None).ConfigureAwait(false);
        }
        catch (Exception ex)
        {
            _logger.LogWarning(ex, "Title languages: looking up new titles failed");
        }
        finally
        {
            _running.Release();
        }
    }

    private async Task FetchAsync(IReadOnlyList<BaseItem> items, IProgress<double>? progress, CancellationToken ct)
    {
        var now = DateTime.UtcNow;
        var todo = new List<(BaseItem Item, string Lang)>();
        var stale = new List<(Guid Id, string? Lang)>();
        foreach (var item in items)
        {
            if (item.IsVirtualItem || item.ExtraType.HasValue)
            {
                continue;
            }

            var own = TitleLanguages.LanguageOf(item.GetPreferredMetadataLanguage());
            foreach (var lang in TitleLanguages.Languages)
            {
                var have = _texts.Get(item.Id, lang);
                if (lang == own)
                {
                    // The library is in this language now (its language changed): Jellyfin's own text wins.
                    if (have is not null)
                    {
                        stale.Add((item.Id, lang));
                    }
                }
                else if (have is null
                    || now - have.FetchedAt > Refresh
                    || (((have.Name is null && have.Kind != "Season") || have.Overview is null) && now - have.FetchedAt > RetryMissing))
                {
                    todo.Add((item, lang));
                }
            }
        }

        _texts.Remove(stale);
        if (todo.Count == 0)
        {
            progress?.Report(100);
            return;
        }

        var batch = new List<TitleText>();
        var done = 0;
        var failures = 0;
        await Parallel.ForEachAsync(todo, new ParallelOptions { MaxDegreeOfParallelism = Lookups, CancellationToken = ct }, async (job, token) =>
        {
            TitleText? text = null;
            try
            {
                text = await LookUpAsync(job.Item, job.Lang, token).ConfigureAwait(false);
            }
            catch (OperationCanceledException) when (token.IsCancellationRequested)
            {
                throw;
            }
            catch (Exception ex)
            {
                if (Interlocked.Increment(ref failures) <= 5)
                {
                    _logger.LogWarning(ex, "Title languages: TMDB lookup failed for {Name} ({Lang})", job.Item.Name, job.Lang);
                }
            }

            List<TitleText>? save = null;
            lock (batch)
            {
                if (text is not null)
                {
                    batch.Add(text);
                }

                if (batch.Count >= 50)
                {
                    save = [.. batch];
                    batch.Clear();
                }

                progress?.Report(100.0 * ++done / todo.Count);
            }

            if (save is not null)
            {
                _texts.Save(save);
            }
        }).ConfigureAwait(false);

        _texts.Save(batch);
        if (failures > 0)
        {
            _logger.LogWarning("Title languages: {Failures} of {Count} TMDB lookups failed", failures, todo.Count);
        }
    }

    // The item's text in a language; a text with no name nor description when TMDB has nothing (so it isn't asked
    // again every day), null when the item can't be looked up.
    private async Task<TitleText?> LookUpAsync(BaseItem item, string lang, CancellationToken ct)
    {
        var found = item switch
        {
            Movie m when HasAny(m, MetadataProvider.Tmdb, MetadataProvider.Imdb) => await LookUpAsync<Movie, MovieInfo>(m, lang, ct).ConfigureAwait(false),
            Series s when HasAny(s, MetadataProvider.Tmdb, MetadataProvider.Imdb, MetadataProvider.Tvdb) => await LookUpAsync<Series, SeriesInfo>(s, lang, ct).ConfigureAwait(false),
            Season s when SeriesHasTmdb(s.Series) => await LookUpAsync<Season, SeasonInfo>(s, lang, ct).ConfigureAwait(false),
            Episode e when SeriesHasTmdb(e.Series) => await LookUpAsync<Episode, EpisodeInfo>(e, lang, ct).ConfigureAwait(false),
            BoxSet b when HasAny(b, MetadataProvider.Tmdb) => await LookUpAsync<BoxSet, BoxSetInfo>(b, lang, ct).ConfigureAwait(false),
            _ => (Found?)null
        };
        if (found is null)
        {
            return null;
        }

        // What the admin locked stays as they wrote it, in every language.
        var locked = item.LockedFields ?? [];
        var name = locked.Contains(MetadataField.Name) || (item is Episode && TitleLanguages.IsStandInEpisodeName(found.Name)) ? null : Blank(found.Name);
        var overview = locked.Contains(MetadataField.Overview) ? null : Blank(found.Overview);
        return new TitleText(item.Id.ToString("N", CultureInfo.InvariantCulture), lang, item.GetBaseItemKind().ToString(), name, overview, Blank(found.Tagline), DateTime.UtcNow);
    }

    private async Task<Found?> LookUpAsync<TItem, TInfo>(TItem item, string lang, CancellationToken ct)
        where TItem : BaseItem, IHasLookupInfo<TInfo>
        where TInfo : ItemLookupInfo, new()
    {
        if (item.IsLocked)
        {
            return null;
        }

        var provider = _providers.GetMetadataProviders<TItem>(item, _library.GetLibraryOptions(item), true)
            .OfType<IRemoteMetadataProvider<TItem, TInfo>>()
            .FirstOrDefault(p => string.Equals(p.Name, Tmdb, StringComparison.Ordinal));
        if (provider is null)
        {
            return null;
        }

        var info = item.GetLookupInfo();
        info.MetadataLanguage = lang;
        info.MetadataCountryCode = TitleLanguages.CountryOf(lang);
        var result = await provider.GetMetadata(info, ct).ConfigureAwait(false);
        var found = result is { HasMetadata: true } ? result.Item : null;
        return new Found(found?.Name, found?.Overview, found?.Tagline);
    }

    private static bool HasAny(BaseItem item, params MetadataProvider[] ids) => ids.Any(p => !string.IsNullOrEmpty(item.GetProviderId(p)));

    private static bool SeriesHasTmdb(Series? series) => series is not null && !string.IsNullOrEmpty(series.GetProviderId(MetadataProvider.Tmdb));

    private static string? Blank(string? s) => string.IsNullOrWhiteSpace(s) ? null : s.Trim();

    private sealed record Found(string? Name, string? Overview, string? Tagline);
}
