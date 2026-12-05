using System;
using System.Threading;
using System.Threading.Tasks;
using Jellyfin.Plugin.Seedy.Services;
using MediaBrowser.Controller.Entities;
using MediaBrowser.Controller.Library;
using Microsoft.AspNetCore.Authorization;
using Microsoft.AspNetCore.Mvc;

namespace Jellyfin.Plugin.Seedy.Api;

/// <summary>The person's watchlist: movies and shows to watch later, from the library or from Requests.</summary>
[ApiController]
[Route("Seedy/Me/Watchlist")]
[Authorize]
[Produces("application/json")]
public class WatchlistController : ControllerBase
{
    private readonly IUserManager _users;
    private readonly ILibraryManager _library;
    private readonly WatchlistService _watchlist;
    private readonly SeerrService _seerr;

    /// <summary>
    /// Initializes a new instance of the <see cref="WatchlistController"/> class.
    /// </summary>
    /// <param name="users">User manager.</param>
    /// <param name="library">Library manager.</param>
    /// <param name="watchlist">Watchlists.</param>
    /// <param name="seerr">Seerr.</param>
    public WatchlistController(IUserManager users, ILibraryManager library, WatchlistService watchlist, SeerrService seerr)
    {
        _users = users;
        _library = library;
        _watchlist = watchlist;
        _seerr = seerr;
    }

    /// <summary>The watchlist, newest first.</summary>
    /// <param name="ct">Cancellation.</param>
    /// <returns>The entries.</returns>
    [HttpGet]
    public async Task<ActionResult<WatchlistDto>> Get(CancellationToken ct)
    {
        var user = User.GetUser(_users);
        if (user is null)
        {
            return Unauthorized();
        }

        int? me = null;
        if (SeerrService.IsConfigured && user.MaxParentalRatingScore is null)
        {
            try
            {
                me = (await _seerr.AccountFor(user, ct).ConfigureAwait(false)).User?.Id;
            }
            catch (SeerrException)
            {
                // The list still shows, without "requested by you".
            }
        }

        return await _watchlist.ListAsync(user, me, ct).ConfigureAwait(false);
    }

    /// <summary>What's on the watchlist, as keys (for lighting bookmarks).</summary>
    /// <returns>Item ids and TMDB titles.</returns>
    [HttpGet("Keys")]
    public ActionResult<WatchlistKeysDto> Keys()
    {
        var user = User.GetUser(_users);
        return user is null ? Unauthorized() : _watchlist.Keys(user);
    }

    /// <summary>Adds a movie or show (a season or episode adds its show).</summary>
    /// <param name="itemId">The item.</param>
    /// <returns>Where it went.</returns>
    [HttpPost("Items/{itemId}")]
    public ActionResult<WatchlistAddedDto> AddItem([FromRoute] Guid itemId)
    {
        var user = User.GetUser(_users);
        if (user is null)
        {
            return Unauthorized();
        }

        if (_library.GetItemById<BaseItem>(itemId, user) is not { } item)
        {
            return NotFound();
        }

        return _watchlist.AddItem(user, item) is { } key
            ? new WatchlistAddedDto { Key = key }
            : BadRequest(new { message = "Only movies and shows go on a watchlist." });
    }

    /// <summary>Takes a movie or show off (a season or episode takes its show off).</summary>
    /// <param name="itemId">The item.</param>
    /// <returns>No content.</returns>
    [HttpDelete("Items/{itemId}")]
    public ActionResult RemoveItem([FromRoute] Guid itemId)
    {
        var user = User.GetUser(_users);
        if (user is null)
        {
            return Unauthorized();
        }

        if (_library.GetItemById<BaseItem>(itemId, user) is { } item)
        {
            _watchlist.RemoveItem(user, item);
        }
        else
        {
            // Gone from the server: its entry still goes.
            _watchlist.RemoveKey(user, itemId.ToString("N", System.Globalization.CultureInfo.InvariantCulture));
        }

        return NoContent();
    }

    /// <summary>Adds a title from Requests; one already on the server goes on as its library item.</summary>
    /// <param name="mediaType">movie or tv.</param>
    /// <param name="tmdbId">TMDB id.</param>
    /// <param name="body">Its name, year and poster, shown until it arrives.</param>
    /// <returns>Where it went.</returns>
    [HttpPost("Titles/{mediaType}/{tmdbId:int}")]
    public ActionResult<WatchlistAddedDto> AddTitle([FromRoute] string mediaType, [FromRoute] int tmdbId, [FromBody] WatchlistTitleBody? body)
    {
        var user = User.GetUser(_users);
        if (user is null)
        {
            return Unauthorized();
        }

        if (mediaType is not ("movie" or "tv") || tmdbId <= 0)
        {
            return BadRequest(new { message = "Unknown title." });
        }

        return new WatchlistAddedDto { Key = _watchlist.AddTitle(user, mediaType, tmdbId, body ?? new WatchlistTitleBody()) };
    }

    /// <summary>Takes a title off, whether it's still a Requests title or already its library item.</summary>
    /// <param name="mediaType">movie or tv.</param>
    /// <param name="tmdbId">TMDB id.</param>
    /// <returns>No content.</returns>
    [HttpDelete("Titles/{mediaType}/{tmdbId:int}")]
    public ActionResult RemoveTitle([FromRoute] string mediaType, [FromRoute] int tmdbId)
    {
        var user = User.GetUser(_users);
        if (user is null)
        {
            return Unauthorized();
        }

        if (mediaType is not ("movie" or "tv"))
        {
            return BadRequest(new { message = "Unknown title." });
        }

        _watchlist.RemoveTitle(user, mediaType, tmdbId);
        return NoContent();
    }
}
