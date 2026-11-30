using System;
using Jellyfin.Plugin.Seedy.Data;
using Jellyfin.Plugin.Seedy.Services;
using MediaBrowser.Common.Api;
using MediaBrowser.Controller.Library;
using Microsoft.AspNetCore.Authorization;
using Microsoft.AspNetCore.Mvc;

namespace Jellyfin.Plugin.Seedy.Api;

/// <summary>Seedy Wrapped, and the moments players report for it.</summary>
[ApiController]
// Under Seedy/Me: the page /wrapped is served as /seedy/wrapped, and routes ignore case.
[Route("Seedy")]
[Authorize]
[Produces("application/json")]
public class WrappedController : ControllerBase
{
    private readonly Wrapped _wrapped;
    private readonly SeedyDatabase _db;
    private readonly IUserManager _users;

    /// <summary>
    /// Initializes a new instance of the <see cref="WrappedController"/> class.
    /// </summary>
    /// <param name="wrapped">Wrapped builder.</param>
    /// <param name="db">Database.</param>
    /// <param name="users">User manager.</param>
    public WrappedController(Wrapped wrapped, SeedyDatabase db, IUserManager users)
    {
        _wrapped = wrapped;
        _db = db;
        _users = users;
    }

    /// <summary>The years the person can open, and this year's Wrapped while it's December.</summary>
    /// <param name="tz">The app's time zone (IANA id); Wrapped is built in it.</param>
    /// <returns>Status.</returns>
    [HttpGet("Me/Wrapped")]
    public ActionResult<WrappedStatusDto> Status([FromQuery] string? tz)
    {
        if (User.GetUser(_users) is not { } user)
        {
            return Unauthorized();
        }

        _wrapped.SeenIn(user.Id.ToString("N"), tz);
        return _wrapped.Status(user);
    }

    /// <summary>The person's Wrapped for a year.</summary>
    /// <param name="year">Year.</param>
    /// <param name="tz">The app's time zone (IANA id).</param>
    /// <returns>The Wrapped.</returns>
    [HttpGet("Me/Wrapped/{year:int}")]
    public ActionResult<WrappedDto> Get([FromRoute] int year, [FromQuery] string? tz)
    {
        if (User.GetUser(_users) is not { } user)
        {
            return Unauthorized();
        }

        _wrapped.SeenIn(user.Id.ToString("N"), tz);
        if (_wrapped.Get(user, year) is not { } dto)
        {
            return NotFound();
        }

        _wrapped.Opened(user, year, User.GetClaim("Jellyfin-Client"), User.GetClaim("Jellyfin-Device"));
        return dto;
    }

    /// <summary>Records the furthest story the person reached in their Wrapped, for Admin › Wrapped.</summary>
    /// <param name="year">Year.</param>
    /// <param name="body">The story.</param>
    /// <returns>No content.</returns>
    [HttpPost("Me/Wrapped/{year:int}/Seen")]
    public ActionResult Seen([FromRoute] int year, [FromBody] WrappedSeenBody body)
    {
        if (User.GetUser(_users) is not { } user)
        {
            return Unauthorized();
        }

        return _wrapped.Seen(user, year, body.Story) ? NoContent() : BadRequest(new { message = "No such story." });
    }

    /// <summary>Everyone's Wrapped for a year and who opened theirs. Administrators only.</summary>
    /// <param name="year">Year.</param>
    /// <returns>The profiles.</returns>
    [HttpGet("Admin/Wrapped/{year:int}/People")]
    [Authorize(Policy = Policies.RequiresElevation)]
    public ActionResult<WrappedPeopleDto> People([FromRoute] int year) => _wrapped.People(year);

    /// <summary>A profile's Wrapped, as they see it, any month. Administrators only; it doesn't count as theirs opened.</summary>
    /// <param name="year">Year.</param>
    /// <param name="userId">The profile.</param>
    /// <returns>The Wrapped.</returns>
    [HttpGet("Admin/Wrapped/{year:int}/People/{userId}")]
    [Authorize(Policy = Policies.RequiresElevation)]
    public ActionResult<WrappedDto> Person([FromRoute] int year, [FromRoute] string userId)
    {
        if (!Guid.TryParse(userId, out var id) || _users.GetUserById(id) is not { } user)
        {
            return NotFound();
        }

        return _wrapped.Get(user, year, true, true) is { } dto ? dto : NotFound();
    }

    /// <summary>Records a moment from a player: an intro skipped, a "Still watching?" asked or answered.</summary>
    /// <param name="moment">The moment.</param>
    /// <returns>No content.</returns>
    [HttpPost("Me/Moments")]
    public ActionResult Moment([FromBody] MomentDto moment)
    {
        if (User.GetUser(_users) is not { } user)
        {
            return Unauthorized();
        }

        if (!Wrapped.MomentKinds.Contains(moment.Kind))
        {
            return BadRequest(new { message = "Unknown moment." });
        }

        if (!ConfigMapper.Current.PlayLogEnabled)
        {
            return NoContent();
        }

        var item = Guid.TryParse(moment.ItemId, out var id) ? id.ToString("N") : null;
        _db.InsertMoment(new MomentRecord(user.Id.ToString("N"), moment.Kind, item, Math.Clamp(moment.Ms ?? 0, 0, 3_600_000), DateTime.UtcNow));
        return NoContent();
    }

    /// <summary>Builds a year's Wrapped again for everyone. Administrators only.</summary>
    /// <param name="year">Year.</param>
    /// <returns>How many profiles got one.</returns>
    [HttpPost("Admin/Wrapped/{year:int}")]
    [Authorize(Policy = Policies.RequiresElevation)]
    public ActionResult Build([FromRoute] int year)
    {
        if (year < 2000 || year > DateTime.UtcNow.Year)
        {
            return BadRequest(new { message = "No Wrapped for that year." });
        }

        if (!_wrapped.CanRebuild(year))
        {
            return BadRequest(new { message = "The play log no longer holds all of that year, so its Wrapped is kept as it is." });
        }

        return Ok(new { built = _wrapped.BuildYear(year, null, true) });
    }
}
