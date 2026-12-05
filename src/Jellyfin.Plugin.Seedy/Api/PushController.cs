using System.Linq;
using System.Text.Json.Serialization;
using Jellyfin.Data.Queries;
using Jellyfin.Plugin.Seedy.Data;
using Jellyfin.Plugin.Seedy.Services;
using MediaBrowser.Controller.Devices;
using MediaBrowser.Controller.Library;
using Microsoft.AspNetCore.Authorization;
using Microsoft.AspNetCore.Http;
using Microsoft.AspNetCore.Mvc;

namespace Jellyfin.Plugin.Seedy.Api;

/// <summary>A browser asking for the profile's request notifications.</summary>
public sealed class PushSubscribeBody
{
    /// <summary>Gets or sets the browser's push address.</summary>
    [JsonPropertyName("endpoint")] public string Endpoint { get; set; } = string.Empty;

    /// <summary>Gets or sets the browser's public key (base64url).</summary>
    [JsonPropertyName("p256dh")] public string P256dh { get; set; } = string.Empty;

    /// <summary>Gets or sets the browser's auth secret (base64url).</summary>
    [JsonPropertyName("auth")] public string Auth { get; set; } = string.Empty;

    /// <summary>Gets or sets the language the app shows there.</summary>
    [JsonPropertyName("lang")] public string? Lang { get; set; }
}

/// <summary>Seedy's key for browsers to subscribe with.</summary>
public sealed class PushKeyDto
{
    /// <summary>Gets or sets the public key (base64url).</summary>
    [JsonPropertyName("publicKey")] public string PublicKey { get; set; } = string.Empty;
}

/// <summary>
/// Settings · Profile › Tell me when a request is ready, in this browser: Web Push subscriptions for the signed-in
/// profile (<see cref="RequestAlerts"/> sends the notifications).
/// </summary>
[ApiController]
[Route("Seedy/Me/Push")]
[Authorize]
[Produces("application/json")]
public class PushController : ControllerBase
{
    private readonly IUserManager _users;
    private readonly IDeviceManager _devices;
    private readonly SeedyDatabase _db;
    private readonly WebPush _push;
    private readonly RequestAlerts _alerts;

    /// <summary>
    /// Initializes a new instance of the <see cref="PushController"/> class.
    /// </summary>
    /// <param name="users">User manager.</param>
    /// <param name="devices">Device manager.</param>
    /// <param name="db">Database.</param>
    /// <param name="push">Web Push.</param>
    /// <param name="alerts">Request notifications.</param>
    public PushController(IUserManager users, IDeviceManager devices, SeedyDatabase db, WebPush push, RequestAlerts alerts)
    {
        _users = users;
        _devices = devices;
        _db = db;
        _push = push;
        _alerts = alerts;
    }

    /// <summary>Seedy's public key, which the browser subscribes with.</summary>
    /// <returns>The key.</returns>
    [HttpGet]
    public ActionResult<PushKeyDto> Key() => new PushKeyDto { PublicKey = _push.PublicKey };

    /// <summary>Starts (or refreshes) this browser's notifications for the signed-in profile.</summary>
    /// <param name="body">The browser's subscription.</param>
    /// <returns>Nothing.</returns>
    [HttpPost]
    public ActionResult Subscribe([FromBody] PushSubscribeBody body)
    {
        var user = User.GetUser(_users);
        if (user is null)
        {
            return Unauthorized();
        }

        if (!WebPush.IsPushService(body.Endpoint) || !WebPush.AreKeys(body.P256dh, body.Auth))
        {
            return BadRequest(new { message = "This browser's push service isn't one Seedy can send to." });
        }

        // The device the sign-in belongs to (the token's own, even when the app uses Jellyfin Web's sign-in), so that
        // signing it out stops the notifications.
        var token = User.GetClaim("Jellyfin-Token");
        var device = string.IsNullOrEmpty(token) ? null : _devices.GetDevices(new DeviceQuery { AccessToken = token }).Items.FirstOrDefault()?.DeviceId;
        device ??= User.GetClaim("Jellyfin-DeviceId");
        if (string.IsNullOrEmpty(device))
        {
            return StatusCode(StatusCodes.Status403Forbidden, new { message = "Notifications need a signed-in device." });
        }

        var userId = user.Id.ToString("N");
        _db.SavePushSubscription(new PushSubscription(body.Endpoint, userId, device, body.P256dh.Trim(), body.Auth.Trim(), Words.Lang(body.Lang)));
        _alerts.Subscribed(userId);
        return NoContent();
    }

    /// <summary>Stops this browser's notifications for the signed-in profile.</summary>
    /// <param name="endpoint">The browser's push address.</param>
    /// <returns>Nothing.</returns>
    [HttpDelete]
    public ActionResult Unsubscribe([FromQuery] string endpoint)
    {
        var user = User.GetUser(_users);
        if (user is null)
        {
            return Unauthorized();
        }

        var userId = user.Id.ToString("N");
        _db.RemovePushSubscription(endpoint, userId);
        _alerts.Unsubscribed(userId);
        return NoContent();
    }
}
