using System;
using System.Collections.Concurrent;
using System.Collections.Generic;
using System.Linq;
using System.Security;
using System.Security.Cryptography;
using System.Text;
using System.Threading;
using System.Threading.Tasks;
using Jellyfin.Data;
using Jellyfin.Data.Queries;
using Jellyfin.Database.Implementations.Entities;
using Jellyfin.Database.Implementations.Enums;
using Jellyfin.Plugin.Seedy.Data;
using MediaBrowser.Common.Net;
using MediaBrowser.Controller;
using MediaBrowser.Controller.Authentication;
using MediaBrowser.Controller.Configuration;
using MediaBrowser.Controller.Devices;
using MediaBrowser.Controller.Library;
using MediaBrowser.Controller.Session;
using MediaBrowser.Model.Activity;
using Microsoft.Extensions.Logging;

namespace Jellyfin.Plugin.Seedy.Services;

/*
 * Two-step verification. After the password, a profile that turned it on proves it's them a second way: a code from an
 * authenticator app, a tap on a phone signed in to Seedy, or one of ten recovery codes. TwoStepGate stops Jellyfin's
 * password sign-in for those profiles and hands out a challenge instead; this class answers the challenge and only then
 * asks Jellyfin for the session (ISessionManager.AuthenticateDirect, as Quick Connect does), for the same device.
 *
 * Challenges and phone requests live in memory: a restart just means signing in again. A browser can be trusted for 30
 * days (a token it sends back as X-Seedy-Trust); Quick Connect still works, since only a signed-in device approves it.
 */

/// <summary>What a second step came to.</summary>
public enum TwoStepVerdict
{
    /// <summary>Signed in.</summary>
    Ok,

    /// <summary>The code didn't match.</summary>
    Wrong,

    /// <summary>Too many wrong codes: wait.</summary>
    Wait,

    /// <summary>The challenge is gone (expired, used, or the server restarted).</summary>
    Expired,

    /// <summary>Someone said no on the phone.</summary>
    Denied,

    /// <summary>The phone hasn't answered yet.</summary>
    Pending
}

/// <summary>A second step's result.</summary>
/// <param name="Verdict">What happened.</param>
/// <param name="TriesLeft">Wrong codes left before a wait.</param>
/// <param name="RetryAfter">Seconds to wait.</param>
/// <param name="Auth">The session, when signed in.</param>
/// <param name="TrustToken">The browser's trust token, when it asked to be trusted.</param>
/// <param name="RecoveryLeft">Unused recovery codes, after using one.</param>
/// <param name="AnsweredOn">The phone that answered.</param>
public sealed record TwoStepResult(TwoStepVerdict Verdict, int TriesLeft = 0, int RetryAfter = 0, AuthenticationResult? Auth = null, string? TrustToken = null, int? RecoveryLeft = null, string? AnsweredOn = null);

/// <summary>A sign-in waiting for its second step.</summary>
public sealed class TwoStepChallenge
{
    /// <summary>Gets the challenge id.</summary>
    public required string Id { get; init; }

    /// <summary>Gets the profile.</summary>
    public required Guid UserId { get; init; }

    /// <summary>Gets the device signing in.</summary>
    public required string DeviceId { get; init; }

    /// <summary>Gets the device's name ("Chrome on Windows").</summary>
    public required string DeviceName { get; init; }

    /// <summary>Gets the app ("Seedy").</summary>
    public required string Client { get; init; }

    /// <summary>Gets the app's version.</summary>
    public required string Version { get; init; }

    /// <summary>Gets the address it signs in from.</summary>
    public required string Ip { get; init; }

    /// <summary>Gets "home" or "away".</summary>
    public string? Network { get; init; }

    /// <summary>Gets when it stops working.</summary>
    public required DateTime Expires { get; init; }

    /// <summary>Gets or sets the phone request it's waiting on.</summary>
    public string? RequestId { get; set; }

    /// <summary>Gets or sets a value indicating whether someone said no on the phone.</summary>
    public bool Stopped { get; set; }

    /// <summary>Gets what the person sees: "Chrome on Windows", or the app after another app's device.</summary>
    public string Label => TwoStep.LabelOf(Client, DeviceName);
}

/// <summary>A request on the profile's phones: tap the number the browser shows.</summary>
public sealed class TwoStepRequest
{
    /// <summary>Gets the request id.</summary>
    public required string Id { get; init; }

    /// <summary>Gets the profile.</summary>
    public required Guid UserId { get; init; }

    /// <summary>Gets the challenge it answers, or null for a test.</summary>
    public string? ChallengeId { get; init; }

    /// <summary>Gets the number the browser shows.</summary>
    public required int Number { get; init; }

    /// <summary>Gets the three numbers the phone offers, the right one among them.</summary>
    public required int[] Options { get; init; }

    /// <summary>Gets the phones it went to (device ids).</summary>
    public required string[] Phones { get; init; }

    /// <summary>Gets what's signing in ("Chrome on Windows").</summary>
    public required string Label { get; init; }

    /// <summary>Gets the address.</summary>
    public string? Ip { get; init; }

    /// <summary>Gets "home" or "away".</summary>
    public string? Network { get; init; }

    /// <summary>Gets when it was sent.</summary>
    public required DateTime Created { get; init; }

    /// <summary>Gets when the phone can no longer answer.</summary>
    public required DateTime Expires { get; init; }

    /// <summary>Gets a value indicating whether this is a test from Settings.</summary>
    public bool Test { get; init; }

    /// <summary>Gets or sets pending, approved or denied.</summary>
    public string State { get; set; } = "pending";

    /// <summary>Gets or sets the phone that answered.</summary>
    public string? AnsweredOn { get; set; }
}

/// <summary>What removing an authenticator app did.</summary>
public enum AppRemoval
{
    /// <summary>It's gone.</summary>
    Removed,

    /// <summary>Kept: it was the last way to prove it's you (no other app, no phone).</summary>
    LastWayIn,

    /// <summary>The profile has no such app.</summary>
    NotFound
}

/// <summary>Turning two-step on, or adding an app: the new secret until a code from it comes back.</summary>
public sealed class TwoStepSetup
{
    /// <summary>Gets the setup id.</summary>
    public required string Id { get; init; }

    /// <summary>Gets the profile.</summary>
    public required Guid UserId { get; init; }

    /// <summary>Gets the new secret (base32).</summary>
    public required string Secret { get; init; }

    /// <summary>Gets a value indicating whether only the apps change (two-step is already on).</summary>
    public bool AppOnly { get; init; }

    /// <summary>Gets a value indicating whether the new app takes the place of every other one (Seedy 1.1.0's Replace).</summary>
    public bool ReplaceAll { get; init; }

    /// <summary>Gets or sets what the profile calls the new app ("Bitwarden"), or empty.</summary>
    public string Name { get; set; } = string.Empty;

    /// <summary>Gets when it's dropped.</summary>
    public required DateTime Expires { get; init; }

    /// <summary>Gets or sets the step of the code that confirmed it, or null before.</summary>
    public long? Step { get; set; }

    /// <summary>Gets or sets the recovery codes it will save.</summary>
    public List<string>? Codes { get; set; }
}

/// <summary>Two-step verification for every profile.</summary>
public sealed class TwoStep
{
    /// <summary>The header a trusted browser sends its token in.</summary>
    public const string TrustHeader = "X-Seedy-Trust";

    /// <summary>Recovery codes per profile.</summary>
    public const int CodeCount = 10;

    private const int Tries = 5;
    private const string CodeAlphabet = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
    private const string ModeNew = "new";
    private const int MaxApps = 10;
    private const int NameMax = 40;

    private static readonly TimeSpan ChallengeFor = TimeSpan.FromMinutes(10);
    private static readonly TimeSpan RequestFor = TimeSpan.FromSeconds(60);
    private static readonly TimeSpan TrustFor = TimeSpan.FromDays(30);
    private static readonly TimeSpan SetupFor = TimeSpan.FromMinutes(30);
    private static readonly TimeSpan TryWindow = TimeSpan.FromMinutes(15);
    private static readonly TimeSpan WaitAfter = TimeSpan.FromMinutes(5);

    /// <summary>The apps that can approve sign-ins.</summary>
    private static readonly HashSet<string> PhoneApps = new(StringComparer.Ordinal) { "Seedy for Android", "Seedy for iOS" };

    private readonly SeedyDatabase _db;
    private readonly IUserManager _users;
    private readonly ISessionManager _sessions;
    private readonly IDeviceManager _devices;
    private readonly INetworkManager _network;
    private readonly IActivityManager _activity;
    private readonly IServerApplicationHost _host;
    private readonly IServerConfigurationManager _config;
    private readonly ILogger<TwoStep> _logger;

    private readonly ConcurrentDictionary<string, TwoStepChallenge> _challenges = new(StringComparer.Ordinal);
    private readonly ConcurrentDictionary<string, TwoStepRequest> _requests = new(StringComparer.Ordinal);
    private readonly ConcurrentDictionary<string, TwoStepSetup> _setups = new(StringComparer.Ordinal);
    private readonly ConcurrentDictionary<Guid, List<DateTime>> _failures = new();
    private readonly object _codeLock = new();
    private readonly object _rowsLock = new();
    private Dictionary<string, TwoStepRow>? _rows;
    private TaskCompletionSource _changed = new(TaskCreationOptions.RunContinuationsAsynchronously);

    /// <summary>
    /// Initializes a new instance of the <see cref="TwoStep"/> class.
    /// </summary>
    /// <param name="db">Seedy database.</param>
    /// <param name="users">User manager.</param>
    /// <param name="sessions">Session manager.</param>
    /// <param name="devices">Device manager.</param>
    /// <param name="network">Network manager.</param>
    /// <param name="activity">Activity log.</param>
    /// <param name="host">Server host.</param>
    /// <param name="config">Server configuration.</param>
    /// <param name="logger">Logger.</param>
    public TwoStep(SeedyDatabase db, IUserManager users, ISessionManager sessions, IDeviceManager devices, INetworkManager network, IActivityManager activity, IServerApplicationHost host, IServerConfigurationManager config, ILogger<TwoStep> logger)
    {
        _db = db;
        _users = users;
        _sessions = sessions;
        _devices = devices;
        _network = network;
        _activity = activity;
        _host = host;
        _config = config;
        _logger = logger;
    }

    /// <summary>Gets the name authenticator apps file the codes under: "Seedy · Arky's server".</summary>
    public string Issuer => "Seedy · " + (string.IsNullOrWhiteSpace(_host.FriendlyName) ? "Jellyfin" : _host.FriendlyName.Trim());

    /// <summary>"Chrome on Windows" for Seedy on the web, "Pixel 9 · Seedy for Android" for an app.</summary>
    /// <param name="client">App.</param>
    /// <param name="device">Device name.</param>
    /// <returns>Label.</returns>
    public static string LabelOf(string? client, string? device)
    {
        var d = string.IsNullOrWhiteSpace(device) ? client ?? string.Empty : device.Trim();
        return string.IsNullOrWhiteSpace(client) || client == "Seedy" || d == client ? d : d + " · " + client;
    }

    /// <summary>Gets whether the admin asks admins to keep two-step on, and this profile is an admin.</summary>
    /// <param name="user">Profile.</param>
    /// <returns>True when required.</returns>
    public static bool RequiredFor(User user) => Plugin.Instance?.Configuration.TwoStepForAdmins == true && user.IsAdministrator();

    /// <summary>The profile's settings, or null when two-step is off.</summary>
    /// <param name="userId">Profile.</param>
    /// <returns>Row.</returns>
    public TwoStepRow? Row(Guid userId)
    {
        lock (_rowsLock)
        {
            _rows ??= _db.TwoStepAll();
            return _rows.GetValueOrDefault(userId.ToString("N"));
        }
    }

    /// <summary>Gets whether a profile signs in with two steps.</summary>
    /// <param name="userId">Profile.</param>
    /// <returns>True when on.</returns>
    public bool IsOn(Guid userId) => Row(userId) is not null;

    /// <summary>Gets whether a browser's token lets it skip the second step.</summary>
    /// <param name="userId">Profile.</param>
    /// <param name="deviceId">The device signing in.</param>
    /// <param name="token">The token it sent.</param>
    /// <returns>True when trusted.</returns>
    public bool Trusted(Guid userId, string? deviceId, string? token)
    {
        if (string.IsNullOrEmpty(token) || string.IsNullOrEmpty(deviceId) || Row(userId) is not { Mode: ModeNew })
        {
            return false;
        }

        var hash = Hash(token);
        var match = _db.Trusts(userId.ToString("N")).FirstOrDefault(t => string.Equals(t.DeviceId, deviceId, StringComparison.Ordinal)
            && CryptographicOperations.FixedTimeEquals(Encoding.ASCII.GetBytes(t.Hash), Encoding.ASCII.GetBytes(hash)));
        if (match is null)
        {
            return false;
        }

        _db.TouchTrust(match.Id);
        return true;
    }

    /// <summary>Holds a sign-in whose password was right until the second step.</summary>
    /// <param name="user">Profile.</param>
    /// <param name="client">App.</param>
    /// <param name="version">App version.</param>
    /// <param name="deviceId">Device id.</param>
    /// <param name="deviceName">Device name.</param>
    /// <param name="ip">Address.</param>
    /// <returns>The challenge.</returns>
    public TwoStepChallenge Start(User user, string client, string version, string deviceId, string deviceName, string ip)
    {
        Prune();
        // A handful in flight per profile is plenty; the oldest go first.
        foreach (var old in _challenges.Values.Where(c => c.UserId == user.Id).OrderByDescending(c => c.Expires).Skip(9).ToList())
        {
            _challenges.TryRemove(old.Id, out _);
        }

        var challenge = new TwoStepChallenge
        {
            Id = RandomId(),
            UserId = user.Id,
            DeviceId = deviceId,
            DeviceName = deviceName,
            Client = client,
            Version = version,
            Ip = ip,
            Network = NetworkOf(ip),
            Expires = DateTime.UtcNow + ChallengeFor
        };
        _challenges[challenge.Id] = challenge;
        return challenge;
    }

    /// <summary>A challenge still waiting, asked for by the device it was made for.</summary>
    /// <param name="id">Challenge id.</param>
    /// <param name="deviceId">The asking device.</param>
    /// <returns>The challenge, or null.</returns>
    public TwoStepChallenge? Find(string? id, string? deviceId)
    {
        if (string.IsNullOrEmpty(id) || !_challenges.TryGetValue(id, out var c))
        {
            return null;
        }

        if (c.Expires < DateTime.UtcNow)
        {
            _challenges.TryRemove(id, out _);
            return null;
        }

        return string.Equals(c.DeviceId, deviceId, StringComparison.Ordinal) ? c : null;
    }

    /// <summary>The phones that can approve a profile's sign-ins right now (still signed in), with their current names.</summary>
    /// <param name="userId">Profile.</param>
    /// <returns>Phones.</returns>
    public List<ApproverRow> Phones(Guid userId)
    {
        var rows = _db.Approvers(userId.ToString("N"));
        if (rows.Count == 0)
        {
            return rows;
        }

        var devices = _devices.GetDevices(new DeviceQuery { UserId = userId }).Items.GroupBy(d => d.DeviceId, StringComparer.Ordinal).ToDictionary(g => g.Key, g => g.First(), StringComparer.Ordinal);
        return rows.Where(r => devices.ContainsKey(r.DeviceId))
            .Select(r => r with { Name = DeviceNameOf(devices[r.DeviceId]) ?? r.Name, App = devices[r.DeviceId].AppName ?? r.App })
            .ToList();
    }

    /// <summary>The profile's Seedy phone apps that could approve sign-ins.</summary>
    /// <param name="userId">Profile.</param>
    /// <returns>Device id, name and app.</returns>
    public List<(string Id, string Name, string App)> PhoneDevices(Guid userId)
        => _devices.GetDevices(new DeviceQuery { UserId = userId }).Items
            .Where(d => d.AppName is not null && PhoneApps.Contains(d.AppName))
            .GroupBy(d => d.DeviceId, StringComparer.Ordinal)
            .Select(g => g.OrderByDescending(d => d.DateLastActivity).First())
            .Select(d => (d.DeviceId, DeviceNameOf(d) ?? d.DeviceName, d.AppName!))
            .ToList();

    /// <summary>How many recovery codes are unused.</summary>
    /// <param name="userId">Profile.</param>
    /// <returns>Count.</returns>
    public int RecoveryLeft(Guid userId) => _db.RecoveryCodes(userId.ToString("N")).Count(c => c.UsedAt is null);

    /// <summary>The profile's recovery codes, in order.</summary>
    /// <param name="userId">Profile.</param>
    /// <returns>Codes.</returns>
    public List<RecoveryCodeRow> RecoveryCodes(Guid userId) => _db.RecoveryCodes(userId.ToString("N"));

    /// <summary>The browsers that skip the second step.</summary>
    /// <param name="userId">Profile.</param>
    /// <returns>Browsers.</returns>
    public List<TrustRow> TrustedBrowsers(Guid userId) => _db.Trusts(userId.ToString("N"));

    /// <summary>Forgets trusted browsers: one, or all.</summary>
    /// <param name="userId">Profile.</param>
    /// <param name="id">One browser's id, or null.</param>
    public void ForgetTrusted(Guid userId, string? id) => _db.DeleteTrusts(userId.ToString("N"), id);

    /// <summary>The profile's latest sign-ins through the second step.</summary>
    /// <param name="userId">Profile.</param>
    /// <param name="limit">How many.</param>
    /// <returns>Sign-ins, newest first.</returns>
    public List<SignInLogRow> SignIns(Guid userId, int limit) => _db.SignInLog(userId.ToString("N"), limit);

    /// <summary>Checks a code from the authenticator app.</summary>
    /// <param name="challengeId">Challenge.</param>
    /// <param name="deviceId">Asking device.</param>
    /// <param name="code">Typed code.</param>
    /// <param name="trust">Trust this browser afterwards.</param>
    /// <returns>Result.</returns>
    public Task<TwoStepResult> VerifyCode(string? challengeId, string? deviceId, string? code, bool trust)
    {
        return Verify(challengeId, deviceId, trust, "app", c =>
        {
            lock (_codeLock)
            {
                var user = c.UserId.ToString("N");
                var now = DateTime.UtcNow;
                foreach (var app in _db.AuthApps(user))
                {
                    if (Totp.Match(app.Secret, code ?? string.Empty, now, app.LastStep) is { } step)
                    {
                        _db.UseAuthApp(user, app.Id, step, now);
                        return (true, app.Name.Length > 0 ? app.Name : null);
                    }
                }

                return (false, null);
            }
        });
    }

    /// <summary>Checks a recovery code; it works once.</summary>
    /// <param name="challengeId">Challenge.</param>
    /// <param name="deviceId">Asking device.</param>
    /// <param name="code">Typed code.</param>
    /// <param name="trust">Trust this browser afterwards.</param>
    /// <returns>Result.</returns>
    public Task<TwoStepResult> VerifyRecovery(string? challengeId, string? deviceId, string? code, bool trust)
    {
        var typed = CleanCode(code);
        return Verify(challengeId, deviceId, trust, "recovery", c =>
        {
            var user = c.UserId.ToString("N");
            var match = _db.RecoveryCodes(user).FirstOrDefault(r => r.UsedAt is null
                && CryptographicOperations.FixedTimeEquals(Encoding.ASCII.GetBytes(CleanCode(r.Code)), Encoding.ASCII.GetBytes(typed)));
            return (match is not null && _db.UseRecoveryCode(user, match.Index), null);
        });
    }

    /// <summary>Sends (or sends again) a request to the profile's phones for a challenge.</summary>
    /// <param name="challengeId">Challenge.</param>
    /// <param name="deviceId">Asking device.</param>
    /// <returns>The request and the phones' names, or null when the challenge is gone or there's no phone.</returns>
    public (TwoStepRequest Request, List<string> Phones)? StartPhone(string? challengeId, string? deviceId)
    {
        var c = Find(challengeId, deviceId);
        if (c is null || c.Stopped)
        {
            return null;
        }

        var phones = Phones(c.UserId);
        if (phones.Count == 0)
        {
            return null;
        }

        if (c.RequestId is not null)
        {
            _requests.TryRemove(c.RequestId, out _);
        }

        var request = NewRequest(c.UserId, c.Id, phones.Select(p => p.DeviceId).ToArray(), c.Label, c.Ip, c.Network, test: false);
        c.RequestId = request.Id;
        return (request, phones.Select(p => p.Name).ToList());
    }

    /// <summary>Where a phone request stands; signs in once a phone approved it.</summary>
    /// <param name="challengeId">Challenge.</param>
    /// <param name="deviceId">Asking device.</param>
    /// <param name="trust">Trust this browser afterwards.</param>
    /// <returns>Result.</returns>
    public async Task<TwoStepResult> PhoneState(string? challengeId, string? deviceId, bool trust)
    {
        var c = Find(challengeId, deviceId);
        if (c is null)
        {
            return new TwoStepResult(TwoStepVerdict.Expired);
        }

        if (c.RequestId is null || !_requests.TryGetValue(c.RequestId, out var r))
        {
            return new TwoStepResult(c.Stopped ? TwoStepVerdict.Denied : TwoStepVerdict.Expired);
        }

        switch (r.State)
        {
            case "approved":
                _requests.TryRemove(r.Id, out _);
                return await Finish(c, "phone", r.AnsweredOn, trust).ConfigureAwait(false);
            case "denied":
                return new TwoStepResult(TwoStepVerdict.Denied, AnsweredOn: r.AnsweredOn);
            default:
                return r.Expires < DateTime.UtcNow ? new TwoStepResult(TwoStepVerdict.Expired) : new TwoStepResult(TwoStepVerdict.Pending);
        }
    }

    /// <summary>Sends a test request to one of the profile's phones.</summary>
    /// <param name="user">Profile.</param>
    /// <param name="phoneId">Phone device id.</param>
    /// <param name="fromLabel">The device asking ("Chrome on Windows").</param>
    /// <param name="ip">Its address.</param>
    /// <returns>The request, or null when it isn't one of the profile's phones.</returns>
    public TwoStepRequest? Test(User user, string phoneId, string fromLabel, string? ip)
    {
        if (!Phones(user.Id).Any(p => p.DeviceId == phoneId))
        {
            return null;
        }

        return NewRequest(user.Id, null, [phoneId], fromLabel, ip, ip is null ? null : NetworkOf(ip), test: true);
    }

    /// <summary>The requests waiting on a phone.</summary>
    /// <param name="userId">Profile.</param>
    /// <param name="deviceId">The phone.</param>
    /// <returns>Requests, newest first.</returns>
    public List<TwoStepRequest> PendingFor(Guid userId, string? deviceId)
    {
        Prune();
        var now = DateTime.UtcNow;
        return _requests.Values
            .Where(r => r.UserId == userId && r.State == "pending" && r.Expires > now && deviceId is not null && r.Phones.Contains(deviceId, StringComparer.Ordinal))
            .OrderByDescending(r => r.Created)
            .ToList();
    }

    /// <summary>Waits for a request on a phone, up to <paramref name="timeout"/>.</summary>
    /// <param name="userId">Profile.</param>
    /// <param name="deviceId">The phone.</param>
    /// <param name="timeout">Longest wait.</param>
    /// <param name="cancel">Cancellation.</param>
    /// <returns>Requests (empty when none came).</returns>
    public async Task<List<TwoStepRequest>> WaitFor(Guid userId, string? deviceId, TimeSpan timeout, CancellationToken cancel)
    {
        var until = DateTime.UtcNow + timeout;
        while (true)
        {
            Task changed;
            lock (_rowsLock)
            {
                changed = _changed.Task;
            }

            var list = PendingFor(userId, deviceId);
            var left = until - DateTime.UtcNow;
            if (list.Count > 0 || left <= TimeSpan.Zero || cancel.IsCancellationRequested)
            {
                return list;
            }

            try
            {
                await Task.WhenAny(changed, Task.Delay(left, cancel)).ConfigureAwait(false);
            }
            catch (OperationCanceledException)
            {
                return [];
            }
        }
    }

    /// <summary>A phone's answer: the number it tapped, or null for "Not me".</summary>
    /// <param name="requestId">Request.</param>
    /// <param name="userId">Profile.</param>
    /// <param name="deviceId">The phone.</param>
    /// <param name="number">Tapped number, or null to refuse.</param>
    /// <returns>The request after the answer, or null when it isn't waiting on this phone any more.</returns>
    public TwoStepRequest? Answer(string requestId, Guid userId, string? deviceId, int? number)
    {
        if (!_requests.TryGetValue(requestId, out var r) || r.UserId != userId || deviceId is null || !r.Phones.Contains(deviceId, StringComparer.Ordinal))
        {
            return null;
        }

        var phone = Phones(userId).FirstOrDefault(p => p.DeviceId == deviceId);
        lock (r)
        {
            if (r.State != "pending" || r.Expires < DateTime.UtcNow)
            {
                return null;
            }

            r.AnsweredOn = phone?.Name ?? deviceId;
            r.State = number == r.Number ? "approved" : "denied";
        }

        if (phone is not null)
        {
            _db.TouchApprover(userId.ToString("N"), deviceId);
        }

        if (r.State == "denied" && !r.Test)
        {
            if (r.ChallengeId is not null && _challenges.TryGetValue(r.ChallengeId, out var c))
            {
                c.Stopped = true;
            }

            var user = _users.GetUserById(userId);
            _db.AddSignInLog(userId.ToString("N"), new SignInLogRow(DateTime.UtcNow, r.Label, r.Ip, r.Network, "denied", r.AnsweredOn));
            Log(
                "{user}'s sign-in from {device} was stopped on {phone}",
                "SeedyTwoStepStopped",
                userId,
                LogLevel.Warning,
                r.Ip,
                ("user", user?.Username ?? string.Empty),
                ("device", r.Label),
                ("phone", r.AnsweredOn ?? string.Empty));
        }

        Signal();
        return r;
    }

    /// <summary>Starts turning two-step on, or adding an app: a new secret to scan.</summary>
    /// <param name="user">Profile.</param>
    /// <param name="appOnly">Two-step is on; only an app is added.</param>
    /// <param name="replaceAll">The new app takes the place of the others (what Seedy 1.1.0 asks with appOnly alone).</param>
    /// <param name="name">What to call the app ("Bitwarden"), or null.</param>
    /// <returns>The setup.</returns>
    public TwoStepSetup BeginSetup(User user, bool appOnly, bool replaceAll = false, string? name = null)
    {
        Prune();
        foreach (var old in _setups.Values.Where(s => s.UserId == user.Id).ToList())
        {
            _setups.TryRemove(old.Id, out _);
        }

        var setup = new TwoStepSetup
        {
            Id = RandomId(),
            UserId = user.Id,
            Secret = Totp.NewSecret(),
            AppOnly = appOnly,
            ReplaceAll = appOnly && replaceAll,
            Name = CleanName(name),
            Expires = DateTime.UtcNow + SetupFor
        };
        _setups[setup.Id] = setup;
        return setup;
    }

    /// <summary>The otpauth:// address for a setup's secret.</summary>
    /// <param name="user">Profile.</param>
    /// <param name="setup">Setup.</param>
    /// <returns>Address.</returns>
    public string UriOf(User user, TwoStepSetup setup) => Totp.Uri(Issuer, user.Username, setup.Secret);

    /// <summary>Checks the first code from the new app; makes the recovery codes when turning two-step on.</summary>
    /// <param name="user">Profile.</param>
    /// <param name="setupId">Setup.</param>
    /// <param name="code">Typed code.</param>
    /// <param name="name">The app's name, when it's given only now (typed while scanning).</param>
    /// <returns>The setup once confirmed, or null when the code (or the setup) is wrong.</returns>
    public TwoStepSetup? ConfirmSetup(User user, string? setupId, string? code, string? name = null)
    {
        if (FindSetup(user, setupId) is not { } s || Totp.Match(s.Secret, code ?? string.Empty, DateTime.UtcNow, -1) is not { } step)
        {
            return null;
        }

        s.Step = step;
        if (name is not null)
        {
            s.Name = CleanName(name);
        }

        if (!s.AppOnly)
        {
            s.Codes ??= NewCodes();
        }

        return s;
    }

    /// <summary>Turns two-step on, from a confirmed setup.</summary>
    /// <param name="user">Profile.</param>
    /// <param name="setupId">Setup.</param>
    /// <param name="phones">Phones (device ids) that will approve sign-ins.</param>
    /// <returns>False when the setup isn't confirmed.</returns>
    public bool Enable(User user, string? setupId, IEnumerable<string> phones)
    {
        if (FindSetup(user, setupId) is not { AppOnly: false, Step: { } step, Codes: { } codes } s)
        {
            return false;
        }

        var id = user.Id.ToString("N");
        var now = DateTime.UtcNow;
        _db.ReplaceRecoveryCodes(id, codes);
        var mine = PhoneDevices(user.Id).ToDictionary(p => p.Id, StringComparer.Ordinal);
        foreach (var p in phones.Distinct(StringComparer.Ordinal))
        {
            if (mine.TryGetValue(p, out var d))
            {
                _db.AddApprover(id, new ApproverRow(d.Id, d.Name, d.App, now, null));
            }
        }

        // Phones ticked before (from the phone itself) but not now stop approving.
        var keep = phones.ToHashSet(StringComparer.Ordinal);
        foreach (var old in _db.Approvers(id).Where(a => !keep.Contains(a.DeviceId)))
        {
            _db.RemoveApprover(id, old.DeviceId);
        }

        Save(new TwoStepRow(id, now, ModeNew));
        _db.AddAuthApp(id, new AuthAppRow(RandomId(), s.Name, s.Secret, now, step, null), replaceAll: true);
        _setups.TryRemove(s.Id, out _);
        Log("{user} turned on two-step verification", "SeedyTwoStepOn", user.Id, LogLevel.Information, null, ("user", user.Username));
        return true;
    }

    /// <summary>A profile's authenticator apps, oldest first.</summary>
    /// <param name="userId">Profile.</param>
    /// <returns>Apps.</returns>
    public List<AuthAppRow> Apps(Guid userId) => _db.AuthApps(userId.ToString("N"));

    /// <summary>Gets whether the profile can add another authenticator app.</summary>
    /// <param name="userId">Profile.</param>
    /// <returns>False at the limit.</returns>
    public bool CanAddApp(Guid userId) => Apps(userId).Count < MaxApps;

    /// <summary>Adds a confirmed new app (or, from Seedy 1.1.0's Replace, puts it in place of the others).</summary>
    /// <param name="user">Profile.</param>
    /// <param name="setupId">Setup.</param>
    /// <returns>False when the setup isn't confirmed, two-step is off, or there are as many apps as allowed.</returns>
    public bool AddApp(User user, string? setupId)
    {
        if (FindSetup(user, setupId) is not { AppOnly: true, Step: { } step } s || !IsOn(user.Id) || (!s.ReplaceAll && !CanAddApp(user.Id)))
        {
            return false;
        }

        _db.AddAuthApp(user.Id.ToString("N"), new AuthAppRow(RandomId(), s.Name, s.Secret, DateTime.UtcNow, step, null), s.ReplaceAll);
        _setups.TryRemove(s.Id, out _);
        return true;
    }

    /// <summary>Removes one authenticator app, or all of them when <paramref name="appId"/> is null (Seedy 1.1.0's Remove).</summary>
    /// <param name="user">Profile.</param>
    /// <param name="appId">The app, or null.</param>
    /// <returns>What happened.</returns>
    public AppRemoval RemoveApp(User user, string? appId)
    {
        var apps = Apps(user.Id);
        var left = appId is null ? [] : apps.Where(a => a.Id != appId).ToList();
        if (appId is not null && left.Count == apps.Count)
        {
            return AppRemoval.NotFound;
        }

        if (IsOn(user.Id) && left.Count == 0 && Phones(user.Id).Count == 0)
        {
            return AppRemoval.LastWayIn;
        }

        _db.RemoveAuthApp(user.Id.ToString("N"), appId);
        return AppRemoval.Removed;
    }

    /// <summary>Renames one of the profile's authenticator apps.</summary>
    /// <param name="user">Profile.</param>
    /// <param name="appId">The app.</param>
    /// <param name="name">New name; empty for "Authenticator app".</param>
    /// <returns>False when there's no such app.</returns>
    public bool RenameApp(User user, string appId, string? name) => _db.RenameAuthApp(user.Id.ToString("N"), appId, CleanName(name));

    /// <summary>Lets one of the profile's Seedy phones approve sign-ins.</summary>
    /// <param name="user">Profile.</param>
    /// <param name="deviceId">The phone.</param>
    /// <returns>False when it isn't one of the profile's Seedy phones.</returns>
    public bool AddPhone(User user, string deviceId)
    {
        var d = PhoneDevices(user.Id).FirstOrDefault(p => p.Id == deviceId);
        if (d.Id is null)
        {
            return false;
        }

        _db.AddApprover(user.Id.ToString("N"), new ApproverRow(d.Id, d.Name, d.App, DateTime.UtcNow, null));
        return true;
    }

    /// <summary>Stops a phone approving sign-ins; with two-step on, the app or another phone has to stay.</summary>
    /// <param name="user">Profile.</param>
    /// <param name="deviceId">The phone.</param>
    /// <returns>False when it was the last way in.</returns>
    public bool RemovePhone(User user, string deviceId)
    {
        if (IsOn(user.Id) && Apps(user.Id).Count == 0 && Phones(user.Id).All(p => p.DeviceId == deviceId))
        {
            return false;
        }

        _db.RemoveApprover(user.Id.ToString("N"), deviceId);
        return true;
    }

    /// <summary>Ten new recovery codes; the old ones stop working.</summary>
    /// <param name="user">Profile.</param>
    /// <returns>Codes, or null when two-step is off.</returns>
    public List<string>? NewRecoveryCodes(User user)
    {
        if (!IsOn(user.Id))
        {
            return null;
        }

        var codes = NewCodes();
        _db.ReplaceRecoveryCodes(user.Id.ToString("N"), codes);
        return codes;
    }

    /// <summary>Sets when to ask: "new" browsers only, or "always".</summary>
    /// <param name="user">Profile.</param>
    /// <param name="mode">Mode.</param>
    /// <returns>False when two-step is off.</returns>
    public bool SetMode(User user, string mode)
    {
        if (Row(user.Id) is not { } row)
        {
            return false;
        }

        Save(row with { Mode = mode == "always" ? "always" : ModeNew });
        return true;
    }

    /// <summary>Turns two-step off.</summary>
    /// <param name="user">Profile.</param>
    /// <param name="by">The admin who did it, or null for the person.</param>
    public void Disable(User user, User? by)
    {
        var id = user.Id.ToString("N");
        _db.DeleteTwoStep(id);
        lock (_rowsLock)
        {
            _rows = null;
        }

        foreach (var c in _challenges.Values.Where(c => c.UserId == user.Id).ToList())
        {
            _challenges.TryRemove(c.Id, out _);
        }

        if (by is null || by.Id == user.Id)
        {
            Log("{user} turned off two-step verification", "SeedyTwoStepOff", user.Id, LogLevel.Information, null, ("user", user.Username));
        }
        else
        {
            Log("{admin} turned off two-step verification for {user}", "SeedyTwoStepOff", user.Id, LogLevel.Warning, null, ("admin", by.Username), ("user", user.Username));
        }
    }

    /// <summary>Trusts the browser asking, as if it had passed the second step.</summary>
    /// <param name="userId">Profile.</param>
    /// <param name="deviceId">Device id.</param>
    /// <param name="label">"Chrome on Windows".</param>
    /// <returns>The token to keep.</returns>
    public string Trust(Guid userId, string deviceId, string label)
    {
        var token = RandomId(32);
        var now = DateTime.UtcNow;
        _db.AddTrust(userId.ToString("N"), new TrustRow(RandomId(12), Hash(token), label, deviceId, now, now, now + TrustFor));
        return token;
    }

    /// <summary>Gets "home" or "away" for an address.</summary>
    /// <param name="ip">Address.</param>
    /// <returns>Network.</returns>
    public string? NetworkOf(string? ip) => string.IsNullOrEmpty(ip) ? null : _network.IsInLocalNetwork(ip) ? "home" : "away";

    private static string? DeviceNameOf(Jellyfin.Database.Implementations.Entities.Security.Device d) => string.IsNullOrWhiteSpace(d.DeviceName) ? null : d.DeviceName;

    private static string RandomId(int bytes = 24) => Convert.ToBase64String(RandomNumberGenerator.GetBytes(bytes)).TrimEnd('=').Replace('+', '-').Replace('/', '_');

    private static string Hash(string token) => Convert.ToHexString(SHA256.HashData(Encoding.UTF8.GetBytes(token)));

    private static string CleanCode(string? code)
        => new string((code ?? string.Empty).Where(char.IsLetterOrDigit).Select(char.ToUpperInvariant).ToArray());

    private static List<string> NewCodes()
    {
        var list = new List<string>(CodeCount);
        while (list.Count < CodeCount)
        {
            var chars = new char[9];
            for (var i = 0; i < 9; i++)
            {
                chars[i] = i == 4 ? '-' : CodeAlphabet[RandomNumberGenerator.GetInt32(CodeAlphabet.Length)];
            }

            var code = new string(chars);
            if (!list.Contains(code, StringComparer.Ordinal))
            {
                list.Add(code);
            }
        }

        return list;
    }

    private TwoStepSetup? FindSetup(User user, string? id)
        => id is not null && _setups.TryGetValue(id, out var s) && s.UserId == user.Id && s.Expires > DateTime.UtcNow ? s : null;

    private TwoStepRequest NewRequest(Guid userId, string? challengeId, string[] phones, string label, string? ip, string? network, bool test)
    {
        var number = RandomNumberGenerator.GetInt32(10, 100);
        var options = new HashSet<int> { number };
        while (options.Count < 3)
        {
            options.Add(RandomNumberGenerator.GetInt32(10, 100));
        }

        var now = DateTime.UtcNow;
        var request = new TwoStepRequest
        {
            Id = RandomId(),
            UserId = userId,
            ChallengeId = challengeId,
            Number = number,
            Options = options.Order().ToArray(),
            Phones = phones,
            Label = label,
            Ip = ip,
            Network = network,
            Created = now,
            Expires = now + RequestFor,
            Test = test
        };
        _requests[request.Id] = request;
        Signal();
        return request;
    }

    private async Task<TwoStepResult> Verify(string? challengeId, string? deviceId, bool trust, string outcome, Func<TwoStepChallenge, (bool Ok, string? Via)> check)
    {
        var c = Find(challengeId, deviceId);
        if (c is null)
        {
            return new TwoStepResult(TwoStepVerdict.Expired);
        }

        if (c.Stopped)
        {
            return new TwoStepResult(TwoStepVerdict.Denied);
        }

        if (Waiting(c.UserId) is { } wait)
        {
            return new TwoStepResult(TwoStepVerdict.Wait, RetryAfter: wait);
        }

        var (ok, via) = check(c);
        if (!ok)
        {
            return Fail(c);
        }

        var result = await Finish(c, outcome, via, trust).ConfigureAwait(false);
        return outcome == "recovery" ? result with { RecoveryLeft = RecoveryLeft(c.UserId) } : result;
    }

    // "Bitwarden": trimmed, one line, at most NameMax characters.
    private static string CleanName(string? name)
    {
        var clean = string.Join(' ', (name ?? string.Empty).Split((char[]?)null, StringSplitOptions.RemoveEmptyEntries));
        return clean.Length > NameMax ? clean[..NameMax].TrimEnd() : clean;
    }

    // Signs the challenge's device in: the session Jellyfin would have made from the password.
    private async Task<TwoStepResult> Finish(TwoStepChallenge c, string outcome, string? via, bool trust)
    {
        if (!_challenges.TryRemove(c.Id, out _))
        {
            return new TwoStepResult(TwoStepVerdict.Expired);
        }

        var user = _users.GetUserById(c.UserId) ?? throw new SecurityException("This profile no longer exists.");
        // AuthenticateDirect skips what the password check looks at; minutes may have passed since.
        if (user.HasPermission(PermissionKind.IsDisabled))
        {
            throw new SecurityException($"The {user.Username} account is currently disabled. Please consult with your administrator.");
        }

        if (!user.HasPermission(PermissionKind.EnableRemoteAccess) && !_network.IsInLocalNetwork(c.Ip))
        {
            throw new SecurityException("Forbidden.");
        }

        if (!user.IsParentalScheduleAllowed())
        {
            throw new SecurityException("User is not allowed access at this time.");
        }

        var auth = await _sessions.AuthenticateDirect(new AuthenticationRequest
        {
            UserId = user.Id,
            Username = user.Username,
            App = c.Client,
            AppVersion = c.Version,
            DeviceId = c.DeviceId,
            DeviceName = c.DeviceName,
            RemoteEndPoint = c.Ip
        }).ConfigureAwait(false);

        _failures.TryRemove(c.UserId, out _);
        _db.AddSignInLog(c.UserId.ToString("N"), new SignInLogRow(DateTime.UtcNow, c.Label, c.Ip, c.Network, outcome, via));
        var token = trust && Row(c.UserId) is { Mode: ModeNew } ? Trust(c.UserId, c.DeviceId, c.Label) : null;
        return new TwoStepResult(TwoStepVerdict.Ok, Auth: auth, TrustToken: token);
    }

    // Counts a wrong code; the fifth in a quarter of an hour means a short wait.
    private TwoStepResult Fail(TwoStepChallenge c)
    {
        var list = _failures.GetOrAdd(c.UserId, _ => []);
        int count;
        lock (list)
        {
            var now = DateTime.UtcNow;
            list.RemoveAll(t => now - t > TryWindow);
            list.Add(now);
            count = list.Count;
        }

        if (count < Tries)
        {
            return new TwoStepResult(TwoStepVerdict.Wrong, TriesLeft: Tries - count);
        }

        var user = _users.GetUserById(c.UserId);
        _db.AddSignInLog(c.UserId.ToString("N"), new SignInLogRow(DateTime.UtcNow, c.Label, c.Ip, c.Network, "wrong", null));
        Log("{user} typed wrong two-step codes {n} times from {device}", "SeedyTwoStepWrongCodes", c.UserId, LogLevel.Warning, c.Ip, ("user", user?.Username ?? string.Empty), ("n", Tries), ("device", c.Label));
        return new TwoStepResult(TwoStepVerdict.Wait, RetryAfter: (int)WaitAfter.TotalSeconds);
    }

    // Seconds still to wait after too many wrong codes, or null.
    private int? Waiting(Guid userId)
    {
        if (!_failures.TryGetValue(userId, out var list))
        {
            return null;
        }

        lock (list)
        {
            var now = DateTime.UtcNow;
            list.RemoveAll(t => now - t > TryWindow);
            if (list.Count < Tries)
            {
                return null;
            }

            var left = list.Max() + WaitAfter - now;
            if (left > TimeSpan.Zero)
            {
                return (int)Math.Ceiling(left.TotalSeconds);
            }

            list.Clear();
            return null;
        }
    }

    private void Save(TwoStepRow row)
    {
        _db.SaveTwoStep(row);
        lock (_rowsLock)
        {
            _rows = null;
        }
    }

    private void Signal()
    {
        lock (_rowsLock)
        {
            var old = _changed;
            _changed = new TaskCompletionSource(TaskCreationOptions.RunContinuationsAsynchronously);
            old.TrySetResult();
        }
    }

    private void Prune()
    {
        var now = DateTime.UtcNow;
        foreach (var c in _challenges.Values.Where(c => c.Expires < now).ToList())
        {
            _challenges.TryRemove(c.Id, out _);
        }

        // Answered and expired requests stay a little, so the browser can still read how it ended.
        foreach (var r in _requests.Values.Where(r => r.Expires + ChallengeFor < now).ToList())
        {
            _requests.TryRemove(r.Id, out _);
        }

        foreach (var s in _setups.Values.Where(s => s.Expires < now).ToList())
        {
            _setups.TryRemove(s.Id, out _);
        }
    }

    // An activity log line, in the server's language.
    private void Log(string text, string type, Guid userId, LogLevel severity, string? ip, params (string Key, object Value)[] vars)
    {
        var lang = Words.Lang(_config.Configuration.UICulture);
        var entry = new ActivityLog(Words.T(lang, text, vars), type, userId)
        {
            LogSeverity = severity,
            ShortOverview = ip is null ? null : Words.T(lang, "IP address: {ip}", ("ip", ip))
        };
        _ = Task.Run(async () =>
        {
            try
            {
                await _activity.CreateAsync(entry).ConfigureAwait(false);
            }
            catch (Exception ex)
            {
                _logger.LogWarning(ex, "Couldn't write two-step activity");
            }
        });
    }
}
