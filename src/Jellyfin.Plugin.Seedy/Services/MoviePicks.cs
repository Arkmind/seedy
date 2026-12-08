using System;
using System.Collections.Generic;
using System.Linq;
using System.Threading;
using System.Threading.Tasks;
using Jellyfin.Database.Implementations.Entities;
using MediaBrowser.Controller.Collections;
using MediaBrowser.Controller.Dto;
using MediaBrowser.Controller.Entities;
using MediaBrowser.Controller.Entities.Movies;
using MediaBrowser.Controller.Library;
using MediaBrowser.Model.Entities;

namespace Jellyfin.Plugin.Seedy.Services;

/// <summary>
/// What the end of a movie offers: the film that follows it in its collection (John Wick → John Wick: Chapter 2),
/// then Jellyfin's similar titles.
/// </summary>
public sealed class MoviePicks
{
    private readonly ICollectionManager _collections;
    private readonly ISimilarItemsManager _similar;
    private readonly ILibraryManager _library;
    private readonly IUserDataManager _userData;

    /// <summary>
    /// Initializes a new instance of the <see cref="MoviePicks"/> class.
    /// </summary>
    /// <param name="collections">Collection manager.</param>
    /// <param name="similar">Similar items manager.</param>
    /// <param name="library">Library manager.</param>
    /// <param name="userData">User data manager.</param>
    public MoviePicks(ICollectionManager collections, ISimilarItemsManager similar, ILibraryManager library, IUserDataManager userData)
    {
        _collections = collections;
        _similar = similar;
        _library = library;
        _userData = userData;
    }

    /// <summary>
    /// The picks for the end of <paramref name="movie"/>: its collection's next film first, then similar titles. The
    /// rest of a franchise stays out (no Chapter 3 under Chapter 2), and so do other copies of the same film.
    /// </summary>
    /// <param name="user">The viewer.</param>
    /// <param name="movie">The movie being watched.</param>
    /// <param name="limit">How many.</param>
    /// <param name="ct">Cancellation.</param>
    /// <returns>The picks, best first.</returns>
    public async Task<List<BaseItem>> GetAsync(User user, Movie movie, int limit, CancellationToken ct)
    {
        var (next, franchise) = Next(user, movie);
        var taken = new HashSet<string>(franchise) { FilmKey(movie) };
        var picks = new List<BaseItem>();
        if (next is not null)
        {
            picks.Add(next);
            taken.Add(FilmKey(next));
        }

        var similar = await _similar.GetSimilarItemsAsync(movie, [], user, new DtoOptions(false), limit + 8, _library.GetLibraryOptions(movie), ct).ConfigureAwait(false);
        foreach (var item in similar)
        {
            if (picks.Count >= limit)
            {
                break;
            }

            if (!item.IsFolder && taken.Add(item is Movie m ? FilmKey(m) : "id:" + item.Id.ToString("N")))
            {
                picks.Add(item);
            }
        }

        return picks;
    }

    /// <summary>
    /// The film after <paramref name="movie"/> in release order: the first one the person hasn't watched, or the one
    /// right after it when they've seen them all (a rewatch). Franchises (collections Jellyfin matched on TMDB) come
    /// before hand-made collections, smaller ones first, so "Iron Man" wins over a big "Marvel" one. Also returns the
    /// franchise's films; a hand-made collection is more of a theme, whose films are fine to suggest too.
    /// </summary>
    private (Movie? Next, IEnumerable<string> Franchise) Next(User user, Movie movie)
    {
        var self = FilmKey(movie);
        var library = movie.GetTopParent()?.Id;
        var collections = _collections.GetCollectionsContainingItem(user, movie.Id)
            .Select(b => (Box: b, Films: Films(user, b, library)))
            .OrderBy(c => c.Box.HasProviderId(MetadataProvider.Tmdb) ? 0 : 1)
            .ThenBy(c => c.Films.Count);
        foreach (var (box, films) in collections)
        {
            var at = films.FindIndex(f => f.Key == self);
            if (at < 0 || at == films.Count - 1)
            {
                continue;
            }

            var after = films.Skip(at + 1).ToList();
            return ((after.Find(f => !f.Played) ?? after[0]).Movie, box.HasProviderId(MetadataProvider.Tmdb) ? films.Select(f => f.Key) : []);
        }

        return (null, []);
    }

    private sealed record Film(string Key, Movie Movie, bool Played);

    // A collection's films in release order, each film once: two copies (4K and HD libraries) count as one, played if
    // either is, and the copy in the movie's own library is the one offered.
    private List<Film> Films(User user, BoxSet box, Guid? library) =>
        box.GetLinkedChildren(user).OfType<Movie>()
            .Where(m => !m.IsVirtualItem && m.IsVisible(user))
            .GroupBy(FilmKey)
            .Select(g =>
            {
                var copies = g.ToList();
                var pick = copies.Find(m => m.GetTopParent()?.Id == library) ?? copies[0];
                return new Film(g.Key, pick, copies.Exists(m => _userData.GetUserData(user, m) is { Played: true }));
            })
            .OrderBy(f => Released(f.Movie))
            .ThenBy(f => f.Movie.SortName ?? f.Movie.Name, StringComparer.OrdinalIgnoreCase)
            .ToList();

    private static DateTime Released(Movie m) =>
        m.PremiereDate ?? (m.ProductionYear is int y and > 0 ? new DateTime(y, 7, 1, 0, 0, 0, DateTimeKind.Utc) : DateTime.MaxValue);

    // One film whatever the copy: its TMDB or IMDb id, else the item itself.
    private static string FilmKey(Movie m) =>
        m.GetProviderId(MetadataProvider.Tmdb) is { Length: > 0 } tmdb ? "tmdb:" + tmdb
        : m.GetProviderId(MetadataProvider.Imdb) is { Length: > 0 } imdb ? "imdb:" + imdb
        : "id:" + m.Id.ToString("N");
}
