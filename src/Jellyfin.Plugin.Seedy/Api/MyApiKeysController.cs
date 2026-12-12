using System;
using System.Linq;
using System.Threading.Tasks;
using Jellyfin.Plugin.Seedy.Services;
using MediaBrowser.Controller.Library;
using Microsoft.AspNetCore.Authorization;
using Microsoft.AspNetCore.Http;
using Microsoft.AspNetCore.Mvc;

namespace Jellyfin.Plugin.Seedy.Api;

/// <summary>
/// Settings › API keys: tokens that act as the person, for scripts and apps that can't sign in. Jellyfin's own API keys
/// belong to no one and can do everything; these can do only what the person can. Managing them takes a real sign-in,
/// so a key can't make itself a longer-lived one.
/// </summary>
[ApiController]
[Route("Seedy/Me/ApiKeys")]
[Authorize]
[Produces("application/json")]
public class MyApiKeysController : ControllerBase
{
    private const int MaxName = 64;

    private readonly IUserManager _users;
    private readonly ApiKeys _keys;

    /// <summary>
    /// Initializes a new instance of the <see cref="MyApiKeysController"/> class.
    /// </summary>
    /// <param name="users">User manager.</param>
    /// <param name="keys">API keys.</param>
    public MyApiKeysController(IUserManager users, ApiKeys keys)
    {
        _users = users;
        _keys = keys;
    }

    /// <summary>The person's keys, newest first. The keys themselves are only shown when made.</summary>
    /// <returns>Keys.</returns>
    [HttpGet]
    public ActionResult<MyApiKeysDto> Get()
    {
        var user = User.GetUser(_users);
        if (user is null)
        {
            return Unauthorized();
        }

        if (_keys.IsKeyRequest(User))
        {
            return KeyForbidden();
        }

        return new MyApiKeysDto { Keys = _keys.List(user.Id).Select(ToDto).ToList(), Max = ApiKeys.MaxPerProfile };
    }

    /// <summary>Makes a key.</summary>
    /// <param name="body">Its name and how long it lasts ("30d", "1m", "6m", "1y" or "never").</param>
    /// <returns>The key, with the token in full this once.</returns>
    [HttpPost]
    public async Task<ActionResult<NewApiKeyDto>> Create([FromBody] NewApiKeyBody body)
    {
        var user = User.GetUser(_users);
        if (user is null)
        {
            return Unauthorized();
        }

        if (_keys.IsKeyRequest(User))
        {
            return KeyForbidden();
        }

        var name = body.Name?.Trim() ?? string.Empty;
        if (name.Length == 0 || name.Length > MaxName)
        {
            return BadRequest($"Name the key in 1 to {MaxName} characters.");
        }

        if (!ApiKeys.TryExpiry(body.Expires, DateTime.UtcNow, out var expiresAt))
        {
            return BadRequest($"Expires must be one of: {string.Join(", ", ApiKeys.Lifetimes)}.");
        }

        if (_keys.List(user.Id).Count >= ApiKeys.MaxPerProfile)
        {
            return Conflict($"A profile can hold up to {ApiKeys.MaxPerProfile} keys. Revoke one first.");
        }

        var (key, token) = await _keys.Create(user, name, expiresAt).ConfigureAwait(false);
        return new NewApiKeyDto { Key = ToDto(key), Token = token };
    }

    /// <summary>Revokes a key: whatever uses it is cut off at once.</summary>
    /// <param name="id">Key id.</param>
    /// <returns>No content.</returns>
    [HttpDelete("{id}")]
    public async Task<ActionResult> Revoke([FromRoute] string id)
    {
        var user = User.GetUser(_users);
        if (user is null)
        {
            return Unauthorized();
        }

        if (_keys.IsKeyRequest(User))
        {
            return KeyForbidden();
        }

        return await _keys.Revoke(user.Id, id).ConfigureAwait(false) ? NoContent() : NotFound();
    }

    private static MyApiKeyDto ToDto(ApiKeyInfo k) => new()
    {
        Id = k.Row.Id,
        Name = k.Row.Name,
        Last4 = k.Last4,
        CreatedAt = k.Row.CreatedAt,
        ExpiresAt = k.Row.ExpiresAt,
        LastUsedAt = k.LastUsedAt
    };

    private ObjectResult KeyForbidden()
        => StatusCode(StatusCodes.Status403Forbidden, "API keys can't manage API keys. Sign in to Seedy to do that.");
}
