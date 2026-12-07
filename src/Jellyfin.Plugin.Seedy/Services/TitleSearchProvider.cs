using System;
using System.Collections.Generic;
using System.Linq;
using System.Runtime.CompilerServices;
using System.Threading;
using System.Threading.Tasks;
using Jellyfin.Data.Enums;
using MediaBrowser.Controller.Library;
using MediaBrowser.Model.Configuration;

namespace Jellyfin.Plugin.Seedy.Services;

/// <summary>
/// Finds titles by their name in any of Seedy's languages ("Le Seigneur des anneaux" in an English library), for
/// every app's search. Jellyfin takes the results of search providers like this one instead of its own database
/// search when there are any, so when a name in another language matches, the database's matches are added too.
/// </summary>
public sealed class TitleSearchProvider : IExternalSearchProvider
{
    private readonly TitleLanguages _texts;
    private readonly ILibraryManager _library;
    private readonly ISearchManager _search;

    /// <summary>
    /// Initializes a new instance of the <see cref="TitleSearchProvider"/> class.
    /// </summary>
    /// <param name="texts">Title texts.</param>
    /// <param name="library">Library manager.</param>
    /// <param name="search">Search manager.</param>
    public TitleSearchProvider(TitleLanguages texts, ILibraryManager library, ISearchManager search)
    {
        _texts = texts;
        _library = library;
        _search = search;
    }

    /// <inheritdoc />
    public string Name => "Seedy: titles in other languages";

    /// <inheritdoc />
    public MetadataPluginType Type => MetadataPluginType.SearchProvider;

    /// <inheritdoc />
    public int Priority => 50;

    /// <inheritdoc />
    public bool CanSearch(SearchProviderQuery query) => !_texts.IsEmpty;

    /// <inheritdoc />
    public async IAsyncEnumerable<SearchResult> SearchAsync(SearchProviderQuery query, [EnumeratorCancellation] CancellationToken cancellationToken)
    {
        foreach (var r in await FindAsync(query, cancellationToken).ConfigureAwait(false))
        {
            yield return r;
        }
    }

    /// <inheritdoc />
    Task<IReadOnlyList<SearchResult>> ISearchProvider.SearchAsync(SearchProviderQuery query, CancellationToken cancellationToken)
        => FindAsync(query, cancellationToken);

    private async Task<IReadOnlyList<SearchResult>> FindAsync(SearchProviderQuery query, CancellationToken ct)
    {
        var include = query.IncludeItemTypes.Select(k => k.ToString()).ToHashSet(StringComparer.Ordinal);
        var exclude = query.ExcludeItemTypes.Select(k => k.ToString()).ToHashSet(StringComparer.Ordinal);
        var found = _texts.Search(query.SearchTerm, include)
            .Where(m => !exclude.Contains(m.Value.Kind) && Fits(m.Key, m.Value.Kind, query))
            .ToDictionary(m => m.Key, m => m.Value.Score);
        if (found.Count == 0)
        {
            return [];
        }

        // Jellyfin's database search, which these results replace.
        foreach (var provider in _search.GetProviders().Where(p => p is not IExternalSearchProvider && p.CanSearch(query)))
        {
            foreach (var r in await provider.SearchAsync(query, ct).ConfigureAwait(false))
            {
                if (!found.TryGetValue(r.ItemId, out var score) || score < r.Score)
                {
                    found[r.ItemId] = r.Score;
                }
            }
        }

        return found.Select(kv => new SearchResult(kv.Key, kv.Value))
            .OrderByDescending(r => r.Score)
            .Take(query.Limit ?? 100)
            .ToList();
    }

    // The query's media types and folder; Jellyfin checks the person's access to the results itself.
    private bool Fits(Guid id, string kind, SearchProviderQuery query)
    {
        if (query.MediaTypes.Length > 0 && !(query.MediaTypes.Contains(MediaType.Video) && kind is nameof(BaseItemKind.Movie) or nameof(BaseItemKind.Episode)))
        {
            return false;
        }

        if (query.ParentId is not { } parent || parent == Guid.Empty)
        {
            return true;
        }

        var item = _library.GetItemById(id);
        return item is not null
            && (item.GetParents().Any(p => p.Id == parent) || _library.GetCollectionFolders(item).Any(f => f.Id == parent));
    }
}
