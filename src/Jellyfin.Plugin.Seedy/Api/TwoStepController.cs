using System;
using System.Collections.Generic;
using System.Linq;
using System.Threading;
using System.Threading.Tasks;
using Jellyfin.Data.Queries;
using Jellyfin.Database.Implementations.Entities;
using Jellyfin.Plugin.Seedy.Services;
using MediaBrowser.Common.Api;
using MediaBrowser.Common.Extensions;
using MediaBrowser.Controller;
using MediaBrowser.Controller.Devices;
using MediaBrowser.Controller.Library;
using MediaBrowser.Controller.Net;
using MediaBrowser.Model.Activity;
using MediaBrowser.Model.Querying;
using Microsoft.AspNetCore.Authorization;
using Microsoft.AspNetCore.Http;
using Microsoft.AspNetCore.Mvc;

namespace Jellyfin.Plugin.Seedy.Api;

/// <summary>
/// Two-step verification. /Seedy/TwoStep/*: answering a sign-in's challenge (no session yet, so the device asking has
/// to be the one that signed in). /Seedy/Me/TwoStep/*: the person's settings, and the requests their phone answers.
/// </summary>
[ApiController]
[Produces("application/json")]
public class TwoStepController : ControllerBase
{
    private const string DeviceClaim = "Jellyfin-DeviceId";
    private const string TokenClaim = "Jellyfin-Token";

    // A phone waits this long for a request before asking again.
    private static readonly TimeSpan LongestWait = TimeSpan.FromSeconds(25);

    private readonly TwoStep _twoStep;
    private readonly IUserManager _users;
    private readonly IAuthorizationContext _auth;
    private readonly IDeviceManager _devices;
    private readonly IActivityManager _activity;
    private readonly IServerApplicationHost _host;

    /// <summary>
    /// Initializes a new instance of the <see cref="TwoStepController"/> class.
    /// </summary>
    /// <param name="twoStep">Two-step verification.</param>
    /// <param name="users">User manager.</param>
    /// <param name="auth">Authorization context.</param>
    /// <param name="devices">Device manager.</param>
    /// <param name="activity">Activity log.</param>
    /// <param name="host">Server host.</param>
    public TwoStepController(TwoStep twoStep, IUserManager users, IAuthorizationContext auth, IDeviceManager devices, IActivityManager activity, IServerApplicationHost host)
    {
        _twoStep = twoStep;
        _users = users;
        _auth = auth;
        _devices = devices;
        _activity = activity;
        _host = host;
    }

    /// <summary>What a sign-in waiting for its second step offers.</summary>
    /// <param name="twoStep">Two-step verification.</param>
    /// <param name="user">Profile.</param>
    /// <param name="c">Challenge.</param>
    /// <returns>Description.</returns>
    public static TwoStepChallengeDto Describe(TwoStep twoStep, User user, TwoStepChallenge c)
    {
        var row = twoStep.Row(user.Id);
        return new TwoStepChallengeDto
        {
            Challenge = c.Id,
            UserId = user.Id.ToString("N"),
            UserName = user.Username,
            ImageTag = user.ProfileImage is null ? null : user.ProfileImage.LastModified.Ticks.ToString(System.Globalization.CultureInfo.InvariantCulture),
            App = twoStep.Apps(user.Id).Count > 0,
            Phones = twoStep.Phones(user.Id).Select(p => p.Name).ToList(),
            RecoveryLeft = twoStep.RecoveryLeft(user.Id),
            CanTrust = row?.Mode != "always",
            Issuer = twoStep.Issuer,
            ExpiresAt = c.Expires
        };
    }

    // ── Answering a challenge ──

    /// <summary>Signs in with a code from the authenticator app.</summary>
    /// <param name="body">Challenge and code.</param>
    /// <returns>How it went.</returns>
    [HttpPost("Seedy/TwoStep/Code")]
    [AllowAnonymous]
    public async Task<ActionResult<TwoStepResultDto>> Code([FromBody] TwoStepCodeBody body)
        => Reply(await _twoStep.VerifyCode(body.Challenge, await DeviceAsking().ConfigureAwait(false), body.Code, body.Trust).ConfigureAwait(false));

    /// <summary>Signs in with a recovery code.</summary>
    /// <param name="body">Challenge and code.</param>
    /// <returns>How it went.</returns>
    [HttpPost("Seedy/TwoStep/Recovery")]
    [AllowAnonymous]
    public async Task<ActionResult<TwoStepResultDto>> Recovery([FromBody] TwoStepCodeBody body)
        => Reply(await _twoStep.VerifyRecovery(body.Challenge, await DeviceAsking().ConfigureAwait(false), body.Code, body.Trust).ConfigureAwait(false));

    /// <summary>Sends (or sends again) a request to the person's phones.</summary>
    /// <param name="body">Challenge.</param>
    /// <returns>The number to show.</returns>
    [HttpPost("Seedy/TwoStep/Phone")]
    [AllowAnonymous]
    public async Task<ActionResult<TwoStepPhoneStartDto>> StartPhone([FromBody] TwoStepChallengeBody body)
    {
        var started = _twoStep.StartPhone(body.Challenge, await DeviceAsking().ConfigureAwait(false));
        if (started is not { } s)
        {
            return NotFound(new TwoStepResultDto { State = "expired" });
        }

        return new TwoStepPhoneStartDto { Number = s.Request.Number, Phones = s.Phones, ExpiresAt = s.Request.Expires };
    }

    /// <summary>Where the phone request stands; the session once a phone approved it.</summary>
    /// <param name="body">Challenge, and whether to trust this browser.</param>
    /// <returns>How it went.</returns>
    [HttpPost("Seedy/TwoStep/Phone/State")]
    [AllowAnonymous]
    public async Task<ActionResult<TwoStepResultDto>> PhoneState([FromBody] TwoStepChallengeBody body)
        => Reply(await _twoStep.PhoneState(body.Challenge, await DeviceAsking().ConfigureAwait(false), body.Trust).ConfigureAwait(false));

    // ── The phone's side ──

    /// <summary>The sign-in requests waiting on this phone; waits up to <paramref name="wait"/> seconds for one.</summary>
    /// <param name="wait">Seconds to wait (0 to 25).</param>
    /// <param name="cancel">Cancellation.</param>
    /// <returns>Requests, newest first.</returns>
    [HttpGet("Seedy/Me/TwoStep/Requests")]
    [Authorize]
    public async Task<ActionResult<List<TwoStepRequestDto>>> Requests([FromQuery] int? wait, CancellationToken cancel)
    {
        if (Me() is not { } user)
        {
            return Unauthorized();
        }

        var device = User.GetClaim(DeviceClaim);
        var seconds = Math.Clamp(wait ?? 0, 0, (int)LongestWait.TotalSeconds);
        var list = seconds == 0 ? _twoStep.PendingFor(user.Id, device) : await _twoStep.WaitFor(user.Id, device, TimeSpan.FromSeconds(seconds), cancel).ConfigureAwait(false);
        return list.Select(r => ToDto(r, user)).ToList();
    }

    /// <summary>The phone's answer: the number tapped, or none for "Not me".</summary>
    /// <param name="id">Request id.</param>
    /// <param name="body">Answer.</param>
    /// <returns>The request after it.</returns>
    [HttpPost("Seedy/Me/TwoStep/Requests/{id}/Answer")]
    [Authorize]
    public ActionResult<TwoStepRequestDto> Answer([FromRoute] string id, [FromBody] TwoStepAnswerBody body)
    {
        if (Me() is not { } user)
        {
            return Unauthorized();
        }

        var r = _twoStep.Answer(id, user.Id, User.GetClaim(DeviceClaim), body.Number);
        return r is null ? NotFound() : ToDto(r, user);
    }

    // ── Settings ──

    /// <summary>The person's two-step settings.</summary>
    /// <returns>Settings.</returns>
    [HttpGet("Seedy/Me/TwoStep")]
    [Authorize]
    public async Task<ActionResult<TwoStepStateDto>> Get()
    {
        if (Me() is not { } user)
        {
            return Unauthorized();
        }

        var id = user.Id.ToString("N");
        var row = _twoStep.Row(user.Id);
        var here = User.GetClaim(DeviceClaim);
        var approvers = _twoStep.Phones(user.Id);
        var approving = approvers.ToDictionary(a => a.DeviceId, StringComparer.Ordinal);
        var devices = _devices.GetDevices(new DeviceQuery { UserId = user.Id }).Items.GroupBy(d => d.DeviceId, StringComparer.Ordinal).ToDictionary(g => g.Key, g => g.Max(d => d.DateLastActivity), StringComparer.Ordinal);
        var codes = row is null ? [] : _twoStep.RecoveryCodes(user.Id);
        var apps = _twoStep.Apps(user.Id);
        var log = await _activity.GetPagedResultAsync(new ActivityLogQuery { Type = "UserPasswordChanged", Limit = 500 }).ConfigureAwait(false);
        var changed = log.Items.Where(e => e.UserId == user.Id).Select(e => (DateTime?)e.Date).Max();

        return new TwoStepStateDto
        {
            On = row is not null,
            Since = row?.OnSince,
            Mode = row?.Mode ?? "new",
            Required = TwoStep.RequiredFor(user),
            HasApp = apps.Count > 0,
            AppAddedAt = apps.FirstOrDefault()?.AddedAt,
            Apps = apps.Select(a => new TwoStepAppDto { Id = a.Id, Name = a.Name, AddedAt = a.AddedAt, LastUsedAt = a.LastUsedAt }).ToList(),
            Phones = approvers.Select(a => new TwoStepPhoneDto
            {
                Id = a.DeviceId,
                Name = a.Name,
                App = a.App,
                LastUsedAt = a.LastUsedAt ?? (devices.TryGetValue(a.DeviceId, out var seen) ? Utc(seen) : null),
                Approves = true,
                Current = a.DeviceId == here
            }).ToList(),
            Devices = _twoStep.PhoneDevices(user.Id).Select(d => new TwoStepPhoneDto
            {
                Id = d.Id,
                Name = d.Name,
                App = d.App,
                LastUsedAt = devices.TryGetValue(d.Id, out var seen) ? Utc(seen) : null,
                Approves = approving.ContainsKey(d.Id),
                Current = d.Id == here
            }).ToList(),
            RecoveryLeft = codes.Count(c => c.UsedAt is null),
            RecoveryTotal = codes.Count,
            Trusted = row is null ? [] : _twoStep.TrustedBrowsers(user.Id).Select(t => new TwoStepTrustedDto
            {
                Id = t.Id,
                Label = t.Label,
                LastUsedAt = t.LastUsedAt,
                ExpiresAt = t.ExpiresAt,
                Current = t.DeviceId == here
            }).ToList(),
            Recent = _twoStep.SignIns(user.Id, 10).Select(s => new TwoStepSignInDto
            {
                At = s.At,
                Device = s.Label,
                Ip = s.Ip,
                Network = s.Network,
                Outcome = s.Outcome,
                Via = s.Via
            }).ToList(),
            PasswordChangedAt = changed is { } d ? DateTime.SpecifyKind(d, DateTimeKind.Utc) : null,
            Issuer = _twoStep.Issuer
        };
    }

    /// <summary>A new authenticator secret to scan: turning two-step on, or adding an app.</summary>
    /// <param name="body">appOnly with add to add an app (appOnly alone replaces them all), and its name.</param>
    /// <returns>The secret and its QR address; 409 when two-step isn't in the state asked for, or there are as many apps as allowed.</returns>
    [HttpPost("Seedy/Me/TwoStep/Setup")]
    [Authorize]
    public ActionResult<TwoStepSetupDto> BeginSetup([FromBody] TwoStepSetupBody body)
    {
        if (Me() is not { } user)
        {
            return Unauthorized();
        }

        if (body.AppOnly != _twoStep.IsOn(user.Id) || (body.AppOnly && body.Add && !_twoStep.CanAddApp(user.Id)))
        {
            return Conflict();
        }

        var s = _twoStep.BeginSetup(user, body.AppOnly, replaceAll: !body.Add, name: body.Name);
        return new TwoStepSetupDto { Id = s.Id, Secret = s.Secret, Uri = _twoStep.UriOf(user, s), Issuer = _twoStep.Issuer };
    }

    /// <summary>Checks the first code from the new app. Turning two-step on, it answers with the recovery codes to save; adding an app, the app is in.</summary>
    /// <param name="body">Setup id and code.</param>
    /// <returns>Recovery codes (none when adding an app); 409 when the app couldn't be added.</returns>
    [HttpPost("Seedy/Me/TwoStep/Setup/Confirm")]
    [Authorize]
    public ActionResult<TwoStepCodesDto> ConfirmSetup([FromBody] TwoStepSetupBody body)
    {
        if (Me() is not { } user)
        {
            return Unauthorized();
        }

        var s = _twoStep.ConfirmSetup(user, body.Id, body.Code, body.Name);
        if (s is null)
        {
            return BadRequest(new TwoStepResultDto { State = "wrong" });
        }

        if (s.AppOnly)
        {
            return _twoStep.AddApp(user, s.Id) ? new TwoStepCodesDto() : Conflict();
        }

        return new TwoStepCodesDto { Codes = (s.Codes ?? []).Select(c => new TwoStepCodeDto { Code = c }).ToList() };
    }

    /// <summary>Turns two-step on, from a confirmed setup.</summary>
    /// <param name="body">Setup id and the phones that approve sign-ins.</param>
    /// <returns>The settings.</returns>
    [HttpPost("Seedy/Me/TwoStep/On")]
    [Authorize]
    public async Task<ActionResult<TwoStepStateDto>> TurnOn([FromBody] TwoStepSetupBody body)
    {
        if (Me() is not { } user)
        {
            return Unauthorized();
        }

        return _twoStep.Enable(user, body.Id, body.Phones ?? []) ? await Get().ConfigureAwait(false) : BadRequest();
    }

    /// <summary>Turns two-step off.</summary>
    /// <returns>No content; 403 when the admin asks admins to keep it on.</returns>
    [HttpPost("Seedy/Me/TwoStep/Off")]
    [Authorize]
    public ActionResult TurnOff()
    {
        if (Me() is not { } user)
        {
            return Unauthorized();
        }

        if (TwoStep.RequiredFor(user))
        {
            return Forbid();
        }

        _twoStep.Disable(user, null);
        return NoContent();
    }

    /// <summary>Removes every authenticator app (Seedy 1.1.0's Remove; a phone has to stay).</summary>
    /// <returns>No content; 409 when it's the last way in.</returns>
    [HttpDelete("Seedy/Me/TwoStep/App")]
    [Authorize]
    public ActionResult RemoveApps() => Removed(null);

    /// <summary>Removes one authenticator app (another app or a phone has to stay).</summary>
    /// <param name="id">The app.</param>
    /// <returns>No content; 404 when there's no such app, 409 when it's the last way in.</returns>
    [HttpDelete("Seedy/Me/TwoStep/Apps/{id}")]
    [Authorize]
    public ActionResult RemoveApp([FromRoute] string id) => Removed(id);

    /// <summary>Renames an authenticator app.</summary>
    /// <param name="id">The app.</param>
    /// <param name="body">New name; empty for "Authenticator app".</param>
    /// <returns>No content; 404 when there's no such app.</returns>
    [HttpPost("Seedy/Me/TwoStep/Apps/{id}")]
    [Authorize]
    public ActionResult RenameApp([FromRoute] string id, [FromBody] TwoStepNameBody body)
    {
        if (Me() is not { } user)
        {
            return Unauthorized();
        }

        return _twoStep.RenameApp(user, id, body.Name) ? NoContent() : NotFound();
    }

    private ActionResult Removed(string? appId)
    {
        if (Me() is not { } user)
        {
            return Unauthorized();
        }

        return _twoStep.RemoveApp(user, appId) switch
        {
            AppRemoval.Removed => NoContent(),
            AppRemoval.LastWayIn => Conflict(),
            _ => NotFound()
        };
    }

    /// <summary>Lets a phone approve sign-ins, or stops it.</summary>
    /// <param name="body">Device id (this device when empty) and on.</param>
    /// <returns>No content; 404 when it isn't one of the person's Seedy phones, 409 when it's the last way in.</returns>
    [HttpPost("Seedy/Me/TwoStep/Phones")]
    [Authorize]
    public ActionResult SetPhone([FromBody] TwoStepValueBody body)
    {
        if (Me() is not { } user)
        {
            return Unauthorized();
        }

        var device = string.IsNullOrEmpty(body.Id) ? User.GetClaim(DeviceClaim) : body.Id;
        if (string.IsNullOrEmpty(device))
        {
            return BadRequest();
        }

        if (body.On)
        {
            return _twoStep.AddPhone(user, device) ? NoContent() : NotFound();
        }

        return _twoStep.RemovePhone(user, device) ? NoContent() : Conflict();
    }

    /// <summary>Sends a test request to one of the person's phones.</summary>
    /// <param name="body">Device id.</param>
    /// <returns>The number to tap.</returns>
    [HttpPost("Seedy/Me/TwoStep/Phones/Test")]
    [Authorize]
    public ActionResult<TwoStepPhoneStartDto> TestPhone([FromBody] TwoStepValueBody body)
    {
        if (Me() is not { } user)
        {
            return Unauthorized();
        }

        var from = TwoStep.LabelOf(User.GetClientName(), User.GetDeviceName());
        var r = string.IsNullOrEmpty(body.Id) ? null : _twoStep.Test(user, body.Id, from, HttpContext.GetNormalizedRemoteIP().ToString());
        if (r is null)
        {
            return NotFound();
        }

        return new TwoStepPhoneStartDto { Number = r.Number, Phones = _twoStep.Phones(user.Id).Where(p => p.DeviceId == body.Id).Select(p => p.Name).ToList(), ExpiresAt = r.Expires };
    }

    /// <summary>The person's recovery codes, used ones marked.</summary>
    /// <returns>Codes.</returns>
    [HttpGet("Seedy/Me/TwoStep/Codes")]
    [Authorize]
    public ActionResult<TwoStepCodesDto> Codes()
    {
        if (Me() is not { } user)
        {
            return Unauthorized();
        }

        return new TwoStepCodesDto { Codes = _twoStep.RecoveryCodes(user.Id).Select(c => new TwoStepCodeDto { Code = c.Code, Used = c.UsedAt is not null }).ToList() };
    }

    /// <summary>Ten new recovery codes; the old ones stop working.</summary>
    /// <returns>Codes.</returns>
    [HttpPost("Seedy/Me/TwoStep/Codes")]
    [Authorize]
    public ActionResult<TwoStepCodesDto> NewCodes()
    {
        if (Me() is not { } user)
        {
            return Unauthorized();
        }

        var codes = _twoStep.NewRecoveryCodes(user);
        return codes is null ? Conflict() : new TwoStepCodesDto { Codes = codes.Select(c => new TwoStepCodeDto { Code = c }).ToList() };
    }

    /// <summary>When to ask for the second step: new browsers, or every sign-in.</summary>
    /// <param name="body">Mode.</param>
    /// <returns>No content.</returns>
    [HttpPost("Seedy/Me/TwoStep/Mode")]
    [Authorize]
    public ActionResult SetMode([FromBody] TwoStepValueBody body)
    {
        if (Me() is not { } user)
        {
            return Unauthorized();
        }

        return _twoStep.SetMode(user, body.Mode ?? "new") ? NoContent() : Conflict();
    }

    /// <summary>Forgets trusted browsers: one, or all.</summary>
    /// <param name="id">One browser's id, or none for all.</param>
    /// <returns>No content.</returns>
    [HttpDelete("Seedy/Me/TwoStep/Trusted")]
    [Authorize]
    public ActionResult ForgetTrusted([FromQuery] string? id)
    {
        if (Me() is not { } user)
        {
            return Unauthorized();
        }

        _twoStep.ForgetTrusted(user.Id, id);
        return NoContent();
    }

    /// <summary>Trusts this browser for 30 days, the way the sign-in's tick box does (after turning two-step on here).</summary>
    /// <returns>The token to send back as X-Seedy-Trust.</returns>
    [HttpPost("Seedy/Me/TwoStep/Trusted")]
    [Authorize]
    public ActionResult<TwoStepResultDto> TrustThis()
    {
        if (Me() is not { } user)
        {
            return Unauthorized();
        }

        var device = User.GetClaim(DeviceClaim);
        if (string.IsNullOrEmpty(device) || _twoStep.Row(user.Id) is not { Mode: "new" })
        {
            return Conflict();
        }

        return new TwoStepResultDto { TrustToken = _twoStep.Trust(user.Id, device, TwoStep.LabelOf(User.GetClientName(), User.GetDeviceName())) };
    }

    // ── Admins ──

    /// <summary>Which profiles have two-step on, and whether admins are asked to keep it on.</summary>
    /// <returns>State.</returns>
    [HttpGet("Seedy/Admin/TwoStep")]
    [Authorize(Policy = Policies.RequiresElevation)]
    public ActionResult<TwoStepAdminStateDto> AdminList() => new TwoStepAdminStateDto
    {
        ForAdmins = Plugin.Required.Configuration.TwoStepForAdmins,
        Users = _users.GetUsers().Select(u => new TwoStepAdminDto { UserId = u.Id.ToString("N"), On = _twoStep.IsOn(u.Id), Since = _twoStep.Row(u.Id)?.OnSince }).ToList()
    };

    /// <summary>Asks admin profiles to keep two-step on (they can't turn it off), or stops asking.</summary>
    /// <param name="body">on.</param>
    /// <returns>No content.</returns>
    [HttpPost("Seedy/Admin/TwoStep/ForAdmins")]
    [Authorize(Policy = Policies.RequiresElevation)]
    public ActionResult SetForAdmins([FromBody] TwoStepValueBody body)
    {
        var plugin = Plugin.Required;
        plugin.Configuration.TwoStepForAdmins = body.On;
        plugin.SaveConfiguration();
        return NoContent();
    }

    /// <summary>Turns two-step off for a profile that lost its phone and codes.</summary>
    /// <param name="userId">Profile.</param>
    /// <returns>No content.</returns>
    [HttpDelete("Seedy/Admin/TwoStep/{userId}")]
    [Authorize(Policy = Policies.RequiresElevation)]
    public ActionResult AdminTurnOff([FromRoute] Guid userId)
    {
        var user = _users.GetUserById(userId);
        if (user is null)
        {
            return NotFound();
        }

        _twoStep.Disable(user, Me());
        return NoContent();
    }

    private static DateTime? Utc(DateTime d) => d.Year < 2000 ? null : DateTime.SpecifyKind(d, DateTimeKind.Utc);

    private User? Me() => User.GetUser(_users);

    private async Task<string?> DeviceAsking() => (await _auth.GetAuthorizationInfo(Request).ConfigureAwait(false)).DeviceId;

    private TwoStepRequestDto ToDto(TwoStepRequest r, User user) => new()
    {
        Id = r.Id,
        Device = r.Label,
        Ip = r.Ip,
        Network = r.Network,
        Server = _host.FriendlyName,
        UserName = user.Username,
        Options = r.Options,
        CreatedAt = r.Created,
        ExpiresAt = r.Expires,
        Test = r.Test,
        State = r.State
    };

    private ActionResult<TwoStepResultDto> Reply(TwoStepResult r)
    {
        var dto = new TwoStepResultDto
        {
            State = r.Verdict.ToString().ToLowerInvariant(),
            Auth = r.Auth,
            TrustToken = r.TrustToken,
            TriesLeft = r.Verdict == TwoStepVerdict.Wrong ? r.TriesLeft : null,
            RetryAfter = r.Verdict == TwoStepVerdict.Wait ? r.RetryAfter : null,
            RecoveryLeft = r.RecoveryLeft,
            AnsweredOn = r.AnsweredOn
        };
        return r.Verdict switch
        {
            TwoStepVerdict.Ok or TwoStepVerdict.Pending => dto,
            TwoStepVerdict.Wrong => BadRequest(dto),
            TwoStepVerdict.Wait => StatusCode(StatusCodes.Status429TooManyRequests, dto),
            TwoStepVerdict.Denied => StatusCode(StatusCodes.Status403Forbidden, dto),
            _ => NotFound(dto)
        };
    }
}
