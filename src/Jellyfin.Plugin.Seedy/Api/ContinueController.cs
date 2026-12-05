using System;
using System.Linq;
using System.Text.Json;
using System.Threading.Tasks;
using Jellyfin.Plugin.Seedy.Services;
using MediaBrowser.Controller.Dto;
using MediaBrowser.Controller.Entities;
using MediaBrowser.Controller.Library;
using MediaBrowser.Model.Dto;
using MediaBrowser.Model.Querying;
using Microsoft.AspNetCore.Authorization;
using Microsoft.AspNetCore.Mvc;

namespace Jellyfin.Plugin.Seedy.Api;

/// <summary>Continue watching: Jellyfin's resume list without the episodes a person moved past.</summary>
[ApiController]
[Route("Seedy")]
[Authorize]
[Produces("application/json")]
public class ContinueController : ControllerBase
{
    private readonly IUserManager _users;
    private readonly ILibraryManager _library;
    private readonly ContinueWatching _continue;
    private readonly PrefsService _prefs;

    /// <summary>
    /// Initializes a new instance of the <see cref="ContinueController"/> class.
    /// </summary>
    /// <param name="users">User manager.</param>
    /// <param name="library">Library manager.</param>
    /// <param name="continueWatching">Continue watching.</param>
    /// <param name="prefs">Profile preferences.</param>
    public ContinueController(IUserManager users, ILibraryManager library, ContinueWatching continueWatching, PrefsService prefs)
    {
        _users = users;
        _library = library;
        _continue = continueWatching;
        _prefs = prefs;
    }

    /// <summary>What the person is in the middle of, most recent first; same shape as /UserItems/Resume.</summary>
    /// <param name="limit">How many (1 to 200).</param>
    /// <param name="parentId">Only under this library, show or season.</param>
    /// <param name="fields">Extra item fields, comma-separated, on top of what cards need.</param>
    /// <returns>The titles.</returns>
    [HttpGet("Home/Continue")]
    public async Task<ActionResult<QueryResult<BaseItemDto>>> GetContinue([FromQuery] int limit = 16, [FromQuery] Guid? parentId = null, [FromQuery] string? fields = null)
    {
        var user = User.GetUser(_users);
        if (user is null)
        {
            return Unauthorized();
        }

        return await _continue.ListAsync(user, parentId ?? Guid.Empty, Math.Clamp(limit, 1, 200), Options(fields)).ConfigureAwait(false);
    }

    /// <summary>
    /// Continue watching and Next up in one list, the title watched last first (Settings · Home screen › Show Next up
    /// in Continue watching). Next up follows the person's settings, as the apps ask Jellyfin for it.
    /// </summary>
    /// <param name="limit">How many (1 to 200).</param>
    /// <param name="fields">Extra item fields, comma-separated, on top of what cards need.</param>
    /// <returns>The titles.</returns>
    [HttpGet("Home/Watching")]
    public async Task<ActionResult<QueryResult<BaseItemDto>>> GetWatching([FromQuery] int limit = 16, [FromQuery] string? fields = null)
    {
        var user = User.GetUser(_users);
        if (user is null)
        {
            return Unauthorized();
        }

        var custom = _prefs.Get(user.Id.ToString("N")).Custom;
        var days = custom.TryGetValue("home.nextUpDays", out var d) && d.ValueKind == JsonValueKind.Number && d.TryGetInt32(out var n) ? n : 365;
        var rewatching = custom.TryGetValue("home.rewatching", out var r) && r.ValueKind == JsonValueKind.True;
        return await _continue.WithNextUpListAsync(user, Math.Clamp(limit, 1, 200), days, rewatching, Options(fields)).ConfigureAwait(false);
    }

    // What cards need, plus the fields asked for.
    private static DtoOptions Options(string? fields)
    {
        var options = HomeService.CardOptions;
        var extra = (fields ?? string.Empty).Split(',', StringSplitOptions.RemoveEmptyEntries | StringSplitOptions.TrimEntries)
            .Select(f => Enum.TryParse<ItemFields>(f, true, out var v) ? v : (ItemFields?)null)
            .OfType<ItemFields>();
        options.Fields = [.. options.Fields.Union(extra)];
        return options;
    }

    /// <summary>Takes a title out of Continue watching without marking it watched (an episode takes its show's others along).</summary>
    /// <param name="itemId">The title.</param>
    /// <returns>No content.</returns>
    [HttpDelete("Home/Continue/{itemId}")]
    public ActionResult RemoveContinue([FromRoute] Guid itemId)
    {
        var user = User.GetUser(_users);
        if (user is null)
        {
            return Unauthorized();
        }

        var item = _library.GetItemById<BaseItem>(itemId, user);
        if (item is null)
        {
            return NotFound();
        }

        _continue.Remove(user, item);
        return NoContent();
    }
}
