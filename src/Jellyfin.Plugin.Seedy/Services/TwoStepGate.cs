using System;
using System.Threading.Tasks;
using Jellyfin.Plugin.Seedy.Api;
using MediaBrowser.Common.Extensions;
using MediaBrowser.Controller.Authentication;
using MediaBrowser.Controller.Events;
using MediaBrowser.Controller.Events.Authentication;
using MediaBrowser.Controller.Library;
using MediaBrowser.Controller.Net;
using MediaBrowser.Controller.Session;
using Microsoft.AspNetCore.Http;
using Microsoft.AspNetCore.Mvc;
using Microsoft.AspNetCore.Mvc.Controllers;
using Microsoft.AspNetCore.Mvc.Filters;

namespace Jellyfin.Plugin.Seedy.Services;

/// <summary>
/// Jellyfin's password sign-in, for a profile with two-step on: the password is checked here (once, so failures count
/// toward the lockout as usual), and a right one gets a challenge instead of a session (401 with a "twoStep" body and
/// the X-Seedy-Two-Step header). Other apps see a failed sign-in and can use Quick Connect. A trusted browser goes
/// straight through to Jellyfin.
/// </summary>
public sealed class TwoStepGate : IAsyncActionFilter
{
    private const string Users = "Jellyfin.Api.Controllers.UserController";

    private readonly TwoStep _twoStep;
    private readonly IUserManager _users;
    private readonly IAuthorizationContext _auth;
    private readonly IEventManager _events;

    /// <summary>
    /// Initializes a new instance of the <see cref="TwoStepGate"/> class.
    /// </summary>
    /// <param name="twoStep">Two-step verification.</param>
    /// <param name="users">User manager.</param>
    /// <param name="auth">Authorization context.</param>
    /// <param name="events">Event manager.</param>
    public TwoStepGate(TwoStep twoStep, IUserManager users, IAuthorizationContext auth, IEventManager events)
    {
        _twoStep = twoStep;
        _users = users;
        _auth = auth;
        _events = events;
    }

    /// <inheritdoc />
    public async Task OnActionExecutionAsync(ActionExecutingContext context, ActionExecutionDelegate next)
    {
        if (context.ActionDescriptor is not ControllerActionDescriptor action
            || !string.Equals(action.ControllerTypeInfo.FullName, Users, StringComparison.Ordinal)
            || (action.ActionName != "AuthenticateUserByName" && action.ActionName != "AuthenticateUser"))
        {
            await next().ConfigureAwait(false);
            return;
        }

        string? name;
        string? password;
        if (action.ActionName == "AuthenticateUserByName")
        {
            var body = context.ActionArguments.TryGetValue("request", out var r) ? r : null;
            name = body?.GetType().GetProperty("Username")?.GetValue(body) as string;
            password = body?.GetType().GetProperty("Pw")?.GetValue(body) as string;
        }
        else
        {
            name = context.ActionArguments.TryGetValue("userId", out var id) && id is Guid userId ? _users.GetUserById(userId)?.Username : null;
            password = context.ActionArguments.TryGetValue("pw", out var pw) ? pw as string : null;
        }

        var user = string.IsNullOrWhiteSpace(name) ? null : _users.GetUserByName(name);
        if (user is null || !_twoStep.IsOn(user.Id))
        {
            await next().ConfigureAwait(false);
            return;
        }

        var http = context.HttpContext;
        var info = await _auth.GetAuthorizationInfo(http.Request).ConfigureAwait(false);
        if (_twoStep.Trusted(user.Id, info.DeviceId, http.Request.Headers[TwoStep.TrustHeader]))
        {
            await next().ConfigureAwait(false);
            return;
        }

        var ip = http.GetNormalizedRemoteIP().ToString();
        // Throws for a disabled profile, remote access it doesn't have, or outside its schedule, as Jellyfin would.
        var checkedUser = await _users.AuthenticateUser(name!, password ?? string.Empty, ip, true).ConfigureAwait(false);
        if (checkedUser is null)
        {
            await _events.PublishAsync(new AuthenticationRequestEventArgs(new AuthenticationRequest
            {
                Username = name,
                App = info.Client,
                AppVersion = info.Version,
                DeviceId = info.DeviceId,
                DeviceName = info.Device,
                RemoteEndPoint = ip
            })).ConfigureAwait(false);
            throw new AuthenticationException("Invalid username or password entered.");
        }

        if (string.IsNullOrEmpty(info.DeviceId) || string.IsNullOrEmpty(info.Client))
        {
            throw new AuthenticationException("Two-step verification needs an app that says which device it is.");
        }

        var challenge = _twoStep.Start(checkedUser, info.Client, info.Version ?? "0", info.DeviceId, info.Device ?? info.Client, ip);
        http.Response.Headers["X-Seedy-Two-Step"] = "1";
        context.Result = new ObjectResult(new TwoStepRequiredDto { TwoStep = TwoStepController.Describe(_twoStep, checkedUser, challenge) })
        {
            StatusCode = StatusCodes.Status401Unauthorized
        };
    }
}
