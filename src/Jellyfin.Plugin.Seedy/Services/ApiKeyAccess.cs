using System;
using System.Collections.Generic;
using System.Linq;
using System.Security.Claims;
using System.Text.RegularExpressions;
using System.Threading.Tasks;
using MediaBrowser.Model.Dto;
using Microsoft.AspNetCore.Authentication;
using Microsoft.AspNetCore.Builder;
using Microsoft.AspNetCore.Hosting;
using Microsoft.AspNetCore.Http;
using Microsoft.AspNetCore.Mvc;
using Microsoft.AspNetCore.Mvc.Controllers;
using Microsoft.AspNetCore.Mvc.Filters;
using Microsoft.Extensions.DependencyInjection;

namespace Jellyfin.Plugin.Seedy.Services;

/*
 * What a personal API key may reach: what a client app of a regular profile can, with the person's own libraries,
 * parental limits and permissions. Never the server's administration, even when the person is an administrator, and
 * never the account itself. Three pieces:
 *   - ApiKeyClaims: Jellyfin authorizes admin routes, and acting for other profiles, by the request's role claim; a key's
 *     request gets "User" instead of "Administrator". Seedy's own admin checks follow RequestKeyUser (UserContext.IsAdmin).
 *   - ApiKeyStartupFilter: marks the request as a key's from its first middleware on, and keeps keys off the websocket,
 *     where Jellyfin streams the activity log and everyone's sessions to administrators by their stored profile.
 *   - ApiKeyGuard: the account itself (password, profile, Quick Connect approvals, devices, keys) takes a real sign-in,
 *     and the one admin view Jellyfin decides by the stored profile over HTTP (GET /Sessions) lists the person's own.
 */

/// <summary>Downgrades a key's request from administrator to regular profile.</summary>
public sealed class ApiKeyClaims : IClaimsTransformation
{
    // Jellyfin's UserRoles; that assembly isn't a plugin package.
    private const string AdministratorRole = "Administrator";
    private const string UserRole = "User";

    private readonly ApiKeys _keys;

    /// <summary>
    /// Initializes a new instance of the <see cref="ApiKeyClaims"/> class.
    /// </summary>
    /// <param name="keys">API keys.</param>
    public ApiKeyClaims(ApiKeys keys) => _keys = keys;

    /// <inheritdoc />
    public Task<ClaimsPrincipal> TransformAsync(ClaimsPrincipal principal)
    {
        if (!principal.IsInRole(AdministratorRole) || !_keys.IsKeyRequest(principal))
        {
            return Task.FromResult(principal);
        }

        var identities = principal.Identities.Select(id =>
        {
            var claims = id.Claims.Select(c => c.Type == id.RoleClaimType && c.Value == AdministratorRole ? new Claim(c.Type, UserRole, c.ValueType, c.Issuer) : c);
            return new ClaimsIdentity(claims, id.AuthenticationType, id.NameClaimType, id.RoleClaimType);
        });
        return Task.FromResult(new ClaimsPrincipal(identities));
    }
}

/// <summary>Marks a key's request for the code behind it, and keeps keys off the websocket.</summary>
public sealed class ApiKeyStartupFilter : IStartupFilter
{
    // Token="…" inside Authorization / X-Emby-Authorization, as Jellyfin reads it.
    private static readonly Regex HeaderToken = new(@"(?:^|[\s,])Token\s*=\s*""?([^"",\s]+)", RegexOptions.IgnoreCase | RegexOptions.CultureInvariant | RegexOptions.Compiled);

    /// <inheritdoc />
    public Action<IApplicationBuilder> Configure(Action<IApplicationBuilder> next)
    {
        return app =>
        {
            var keys = app.ApplicationServices.GetRequiredService<ApiKeys>();
            app.Use((context, inner) => Mark(context, inner, keys));
            next(app);
        };
    }

    /// <summary>Every token a request carries, wherever Jellyfin may look for one.</summary>
    /// <param name="request">The request.</param>
    /// <returns>Tokens.</returns>
    public static IEnumerable<string> TokensOf(HttpRequest request)
    {
        foreach (var name in new[] { "Authorization", "X-Emby-Authorization" })
        {
            foreach (var value in request.Headers[name])
            {
                if (value is not null && HeaderToken.Match(value) is { Success: true } m)
                {
                    yield return Uri.UnescapeDataString(m.Groups[1].Value);
                }
            }
        }

        foreach (var name in new[] { "X-Emby-Token", "X-MediaBrowser-Token" })
        {
            foreach (var value in request.Headers[name])
            {
                if (!string.IsNullOrEmpty(value))
                {
                    yield return value;
                }
            }
        }

        foreach (var name in new[] { "ApiKey", "api_key" })
        {
            foreach (var value in request.Query[name])
            {
                if (!string.IsNullOrEmpty(value))
                {
                    yield return value;
                }
            }
        }
    }

    private static async Task Mark(HttpContext context, Func<Task> next, ApiKeys keys)
    {
        var owner = TokensOf(context.Request).Select(keys.OwnerOf).FirstOrDefault(o => o is not null);
        if (owner is null)
        {
            await next().ConfigureAwait(false);
            return;
        }

        // Jellyfin's websocket middleware comes later, so the request isn't marked as one yet: read the handshake.
        if (HttpMethods.IsConnect(context.Request.Method)
            || context.Request.Headers.Upgrade.Any(u => u?.Contains("websocket", StringComparison.OrdinalIgnoreCase) == true))
        {
            context.Response.StatusCode = StatusCodes.Status403Forbidden;
            await context.Response.WriteAsync("API keys can't open the websocket. Sign in to use it.").ConfigureAwait(false);
            return;
        }

        ApiKeys.RequestKeyUser = owner.Value;
        await next().ConfigureAwait(false);
    }
}

/// <summary>Keeps keys away from the account itself (changing it takes a real sign-in) and from everyone's sessions.</summary>
public sealed class ApiKeyGuard : IAsyncAuthorizationFilter, IAsyncResultFilter
{
    private const string JellyfinSessions = "Jellyfin.Api.Controllers.SessionController";

    /// <summary>Actions a key can't call, by controller.</summary>
    private static readonly Dictionary<string, HashSet<string>?> Blocked = new(StringComparer.Ordinal)
    {
        ["Jellyfin.Api.Controllers.UserController"] = new(StringComparer.Ordinal) { "UpdateUserPassword", "UpdateUserPasswordLegacy", "UpdateUser", "UpdateUserLegacy" },
        ["Jellyfin.Api.Controllers.QuickConnectController"] = new(StringComparer.Ordinal) { "AuthorizeQuickConnect" },
        // Writes plays to another profile's history; Jellyfin allows it to administrators by their stored profile.
        [JellyfinSessions] = new(StringComparer.Ordinal) { "AddUserToSession", "RemoveUserFromSession" },
        // Null: every action.
        [typeof(Api.MyDevicesController).FullName!] = null,
        [typeof(Api.MyApiKeysController).FullName!] = null,
        [typeof(Api.TwoStepController).FullName!] = null
    };

    private readonly ApiKeys _keys;

    /// <summary>
    /// Initializes a new instance of the <see cref="ApiKeyGuard"/> class.
    /// </summary>
    /// <param name="keys">API keys.</param>
    public ApiKeyGuard(ApiKeys keys) => _keys = keys;

    /// <inheritdoc />
    public Task OnAuthorizationAsync(AuthorizationFilterContext context)
    {
        if (context.ActionDescriptor is ControllerActionDescriptor action
            && Blocked.TryGetValue(action.ControllerTypeInfo.FullName ?? string.Empty, out var actions)
            && (actions is null || actions.Contains(action.ActionName))
            && _keys.IsKeyRequest(context.HttpContext.User))
        {
            context.Result = new ObjectResult("API keys can't change your account. Sign in to Seedy to do that.") { StatusCode = StatusCodes.Status403Forbidden };
        }

        return Task.CompletedTask;
    }

    /// <inheritdoc />
    public async Task OnResultExecutionAsync(ResultExecutingContext context, ResultExecutionDelegate next)
    {
        // Jellyfin shows administrators everyone's sessions by their stored profile; a key sees the person's own, as a
        // regular profile does (and sessions nobody is signed in on).
        if (context.ActionDescriptor is ControllerActionDescriptor { ActionName: "GetSessions" } action
            && string.Equals(action.ControllerTypeInfo.FullName, JellyfinSessions, StringComparison.Ordinal)
            && context.Result is ObjectResult { Value: IEnumerable<SessionInfoDto> list } result
            && _keys.OwnerOf(context.HttpContext.User.GetClaim("Jellyfin-Token")) is { } owner)
        {
            result.Value = list.Where(s => s.UserId.Equals(Guid.Empty) || s.UserId.Equals(owner) || (s.AdditionalUsers?.Any(u => u.UserId.Equals(owner)) ?? false)).ToList();
        }

        await next().ConfigureAwait(false);
    }
}
