using System;
using System.Collections.Generic;
using System.Linq;
using System.Security.Claims;
using System.Security.Cryptography;
using System.Threading;
using System.Threading.Tasks;
using Jellyfin.Data.Queries;
using Jellyfin.Database.Implementations.Entities;
using Jellyfin.Database.Implementations.Entities.Security;
using Jellyfin.Plugin.Seedy.Data;
using MediaBrowser.Controller.Devices;
using MediaBrowser.Controller.Session;
using Microsoft.Extensions.Hosting;
using Microsoft.Extensions.Logging;

namespace Jellyfin.Plugin.Seedy.Services;

/// <summary>A key as Settings › API keys lists it.</summary>
/// <param name="Row">What Seedy keeps of it.</param>
/// <param name="Last4">The key's last four characters.</param>
/// <param name="LastUsedAt">When it last reached the server (UTC, to a few minutes), or null if never.</param>
public sealed record ApiKeyInfo(ApiKeyRow Row, string Last4, DateTime? LastUsedAt);

/// <summary>
/// Personal API keys: tokens that act as one profile, for scripts and apps that can't sign in. Each key is a Jellyfin
/// access token on a device of its own, so it works wherever a signed-in token does (Authorization header, ApiKey query)
/// and only as far as the profile may go; ApiKeyAccess.cs then keeps it to what a client app of a regular profile can
/// reach, even for an administrator. Seedy keeps its name and expiry date, and signs the device out when it expires.
/// </summary>
public sealed class ApiKeys : IHostedService, IDisposable
{
    /// <summary>The device ids of key devices start with this, which keeps them out of Settings › Devices.</summary>
    public const string DevicePrefix = "seedy-api-key-";

    /// <summary>Most keys one profile can hold.</summary>
    public const int MaxPerProfile = 50;

    /// <summary>The app name key devices carry in Jellyfin's device list.</summary>
    private const string AppName = "Seedy API key";

    // Jellyfin writes a device's last activity at most every 3 minutes; starting older makes the first use count.
    private static readonly TimeSpan NeverUsedOffset = TimeSpan.FromMinutes(4);

    // The sweeper looks again at least this often, for keys that went away elsewhere.
    private static readonly TimeSpan LookAtLeastEvery = TimeSpan.FromHours(1);

    private readonly SeedyDatabase _db;
    private readonly IDeviceManager _devices;
    private readonly ISessionManager _sessions;
    private readonly ILogger<ApiKeys> _logger;
    private static readonly AsyncLocal<Guid> RequestKeyOwner = new();

    private readonly SemaphoreSlim _wake = new(0);
    private readonly object _tokensLock = new();
    private Dictionary<string, Guid>? _tokens;
    private CancellationTokenSource? _stop;
    private Task? _loop;

    /// <summary>
    /// Initializes a new instance of the <see cref="ApiKeys"/> class.
    /// </summary>
    /// <param name="db">Database.</param>
    /// <param name="devices">Device manager.</param>
    /// <param name="sessions">Session manager.</param>
    /// <param name="logger">Logger.</param>
    public ApiKeys(SeedyDatabase db, IDeviceManager devices, ISessionManager sessions, ILogger<ApiKeys> logger)
    {
        _db = db;
        _devices = devices;
        _sessions = sessions;
        _logger = logger;
    }

    /// <summary>Gets or sets the profile whose key the current request came with (empty when it came without one). Set
    /// for the whole request by ApiKeyAccess's middleware, so code far from the request can tell.</summary>
    public static Guid RequestKeyUser
    {
        get => RequestKeyOwner.Value;
        set => RequestKeyOwner.Value = value;
    }

    /// <summary>Gets the expiry choices Settings › API keys offers.</summary>
    public static IReadOnlyList<string> Lifetimes { get; } = ["30d", "1m", "6m", "1y", "never"];

    /// <summary>Gets whether a Jellyfin device holds one of these keys.</summary>
    /// <param name="deviceId">Device id.</param>
    /// <returns>True for key devices.</returns>
    public static bool IsKeyDevice(string? deviceId) => deviceId?.StartsWith(DevicePrefix, StringComparison.Ordinal) == true;

    /// <summary>When a key made now with this lifetime stops working.</summary>
    /// <param name="lifetime">One of <see cref="Lifetimes"/>.</param>
    /// <param name="now">Now (UTC).</param>
    /// <param name="expiresAt">The date, or null for never.</param>
    /// <returns>False for an unknown lifetime.</returns>
    public static bool TryExpiry(string? lifetime, DateTime now, out DateTime? expiresAt)
    {
        expiresAt = lifetime switch
        {
            "30d" => now.AddDays(30),
            "1m" => now.AddMonths(1),
            "6m" => now.AddMonths(6),
            "1y" => now.AddYears(1),
            _ => null
        };
        return expiresAt is not null || lifetime == "never";
    }

    /// <summary>Gets whose key a token is.</summary>
    /// <param name="token">An access token.</param>
    /// <returns>The profile's id, or null when the token isn't a key.</returns>
    public Guid? OwnerOf(string? token)
    {
        if (string.IsNullOrEmpty(token))
        {
            return null;
        }

        lock (_tokensLock)
        {
            _tokens ??= ReadTokens();
            return _tokens.TryGetValue(token, out var owner) ? owner : null;
        }
    }

    /// <summary>Gets whether a request was authenticated with one of these keys rather than a sign-in.</summary>
    /// <param name="principal">The request user.</param>
    /// <returns>True when its token is a key.</returns>
    public bool IsKeyRequest(ClaimsPrincipal principal) => OwnerOf(principal.GetClaim("Jellyfin-Token")) is not null;

    /// <summary>Lists a profile's working keys, newest first; keys Jellyfin signed out (a password change does) go.</summary>
    /// <param name="userId">User id.</param>
    /// <returns>Keys.</returns>
    public List<ApiKeyInfo> List(Guid userId)
    {
        var devices = KeyDevices(userId);
        var list = new List<ApiKeyInfo>();
        foreach (var row in _db.ApiKeys(userId.ToString("N")))
        {
            if (!devices.TryGetValue(row.DeviceId, out var d))
            {
                _db.DeleteApiKey(row.Id);
                continue;
            }

            list.Add(Info(row, d));
        }

        return list;
    }

    /// <summary>Makes a key for a profile.</summary>
    /// <param name="user">The profile.</param>
    /// <param name="name">What it's for.</param>
    /// <param name="expiresAt">When it stops working (UTC), or null for never.</param>
    /// <returns>The key and its token, which is never given out again.</returns>
    public async Task<(ApiKeyInfo Key, string Token)> Create(User user, string name, DateTime? expiresAt)
    {
        var id = RandomNumberGenerator.GetHexString(16, lowercase: true);
        var device = new Device(user.Id, AppName, Plugin.Instance?.VersionString ?? "0.1.0", name, DevicePrefix + id)
        {
            // The same shape as the tokens Jellyfin hands out at sign-in, so every client takes it.
            AccessToken = RandomNumberGenerator.GetHexString(32, lowercase: true)
        };
        device.DateLastActivity = device.DateCreated - NeverUsedOffset;
        device = await _devices.CreateDevice(device).ConfigureAwait(false);
        lock (_tokensLock)
        {
            _tokens ??= ReadTokens();
            _tokens[device.AccessToken] = user.Id;
        }

        var row = new ApiKeyRow(id, user.Id.ToString("N"), name, device.DeviceId, Utc(device.DateCreated), expiresAt);
        try
        {
            _db.AddApiKey(row);
        }
        catch
        {
            // A token Seedy doesn't list could never be revoked or expire.
            await _sessions.Logout(device).ConfigureAwait(false);
            throw;
        }

        _logger.LogInformation("{User} made API key {Name}, expiring {Expiry}", user.Username, name, expiresAt?.ToString("u") ?? "never");
        if (expiresAt is not null)
        {
            _wake.Release();
        }

        return (Info(row, device), device.AccessToken);
    }

    /// <summary>Revokes one of a profile's keys: it stops working at once.</summary>
    /// <param name="userId">User id.</param>
    /// <param name="id">Key id.</param>
    /// <returns>False when the profile has no such key.</returns>
    public async Task<bool> Revoke(Guid userId, string id)
    {
        var row = _db.ApiKeys(userId.ToString("N")).FirstOrDefault(k => string.Equals(k.Id, id, StringComparison.Ordinal));
        if (row is null)
        {
            return false;
        }

        await End(row).ConfigureAwait(false);
        return true;
    }

    /// <inheritdoc />
    public Task StartAsync(CancellationToken cancellationToken)
    {
        _stop = new CancellationTokenSource();
        _loop = Task.Run(() => Run(_stop.Token), CancellationToken.None);
        return Task.CompletedTask;
    }

    /// <inheritdoc />
    public async Task StopAsync(CancellationToken cancellationToken)
    {
        if (_stop is null || _loop is null)
        {
            return;
        }

        await _stop.CancelAsync().ConfigureAwait(false);
        try
        {
            await _loop.WaitAsync(cancellationToken).ConfigureAwait(false);
        }
        catch (OperationCanceledException)
        {
        }
    }

    /// <inheritdoc />
    public void Dispose()
    {
        _stop?.Dispose();
        _wake.Dispose();
    }

    private static DateTime Utc(DateTime d) => d.Kind == DateTimeKind.Utc ? d : DateTime.SpecifyKind(d, DateTimeKind.Utc);

    private static ApiKeyInfo Info(ApiKeyRow row, Device d)
        => new(row, d.AccessToken.Length >= 4 ? d.AccessToken[^4..] : d.AccessToken, d.DateLastActivity > d.DateCreated ? Utc(d.DateLastActivity) : null);

    // Every key's token, from Jellyfin's devices (kept in memory there).
    private Dictionary<string, Guid> ReadTokens()
        => KeyDevices(null).Values.GroupBy(d => d.AccessToken, StringComparer.Ordinal).ToDictionary(g => g.Key, g => g.First().UserId, StringComparer.Ordinal);

    private Dictionary<string, Device> KeyDevices(Guid? userId)
        => _devices.GetDevices(new DeviceQuery { UserId = userId }).Items
            .Where(d => IsKeyDevice(d.DeviceId))
            .GroupBy(d => d.DeviceId, StringComparer.Ordinal)
            .ToDictionary(g => g.Key, g => g.First(), StringComparer.Ordinal);

    // Signs out each expired key the moment it expires, and forgets keys whose device went away.
    private async Task Run(CancellationToken stop)
    {
        while (!stop.IsCancellationRequested)
        {
            var wait = LookAtLeastEvery;
            try
            {
                var next = await Sweep().ConfigureAwait(false);
                if (next is { } at)
                {
                    var until = at - DateTime.UtcNow;
                    wait = until < TimeSpan.FromSeconds(1) ? TimeSpan.FromSeconds(1) : until < wait ? until : wait;
                }
            }
            catch (Exception ex) when (ex is not OperationCanceledException)
            {
                _logger.LogWarning(ex, "Couldn't check API keys");
            }

            try
            {
                await _wake.WaitAsync(wait, stop).ConfigureAwait(false);
            }
            catch (OperationCanceledException)
            {
                return;
            }
        }
    }

    // Returns when the next key expires.
    private async Task<DateTime?> Sweep()
    {
        var now = DateTime.UtcNow;
        var devices = KeyDevices(null);
        lock (_tokensLock)
        {
            // Jellyfin signs keys out too (a password change does); their tokens stop counting here.
            _tokens = ReadTokens();
        }

        DateTime? next = null;
        foreach (var row in _db.ApiKeys())
        {
            if (!devices.ContainsKey(row.DeviceId))
            {
                _db.DeleteApiKey(row.Id);
            }
            else if (row.ExpiresAt is { } at && at <= now)
            {
                _logger.LogInformation("API key {Name} expired", row.Name);
                await End(row).ConfigureAwait(false);
            }
            else if (row.ExpiresAt is { } later && (next is null || later < next))
            {
                next = later;
            }
        }

        return next;
    }

    private async Task End(ApiKeyRow row)
    {
        foreach (var d in _devices.GetDevices(new DeviceQuery { DeviceId = row.DeviceId }).Items.ToList())
        {
            await _sessions.Logout(d).ConfigureAwait(false);
            lock (_tokensLock)
            {
                _tokens?.Remove(d.AccessToken);
            }
        }

        _db.DeleteApiKey(row.Id);
    }
}
