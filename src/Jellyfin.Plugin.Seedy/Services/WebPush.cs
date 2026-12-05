using System;
using System.Buffers.Binary;
using System.Collections.Concurrent;
using System.Collections.Generic;
using System.Net;
using System.Net.Http;
using System.Net.Http.Headers;
using System.Security.Cryptography;
using System.Text;
using System.Text.Json;
using System.Threading;
using System.Threading.Tasks;
using Jellyfin.Plugin.Seedy.Data;
using Microsoft.Extensions.Logging;

namespace Jellyfin.Plugin.Seedy.Services;

/// <summary>What a push service did with a message.</summary>
public enum PushResult
{
    /// <summary>It took it.</summary>
    Sent,

    /// <summary>The browser dropped the subscription: stop sending there.</summary>
    Gone,

    /// <summary>It didn't take it this time.</summary>
    Failed
}

/// <summary>
/// Web Push (RFC 8030), with the message encrypted for the browser (RFC 8291, aes128gcm) and signed by Seedy (VAPID,
/// RFC 8292), so browsers show Seedy's notifications while no Seedy tab is open. Seedy's signing key is made on first
/// use and kept in its database; browsers subscribe with its public half.
/// </summary>
public sealed class WebPush : IDisposable
{
    private const string KeyName = "vapid";

    // Push services ask who sends; no address is known for the server's admin, so it's the project's page.
    private const string Subject = "https://github.com/Arkmind/seedy";

    // The push services of Chrome and the Chromium browsers, Firefox, Safari and Edge. Anything else is refused, so a
    // subscription can't make the server post to an address of someone's choosing.
    private static readonly string[] Services = ["fcm.googleapis.com", "android.googleapis.com", "push.services.mozilla.com", "push.apple.com", "notify.windows.com"];

    private static readonly byte[] KeyInfo = Encoding.ASCII.GetBytes("WebPush: info\0");
    private static readonly byte[] CekInfo = Encoding.ASCII.GetBytes("Content-Encoding: aes128gcm\0");
    private static readonly byte[] NonceInfo = Encoding.ASCII.GetBytes("Content-Encoding: nonce\0");

    private readonly SeedyDatabase _db;
    private readonly IHttpClientFactory _http;
    private readonly ILogger<WebPush> _logger;
    private readonly Lazy<ECDsa> _key;
    private readonly ConcurrentDictionary<string, (string Jwt, DateTime Until)> _jwts = new(StringComparer.Ordinal);

    /// <summary>
    /// Initializes a new instance of the <see cref="WebPush"/> class.
    /// </summary>
    /// <param name="db">Database (keeps the signing key).</param>
    /// <param name="http">HTTP clients.</param>
    /// <param name="logger">Logger.</param>
    public WebPush(SeedyDatabase db, IHttpClientFactory http, ILogger<WebPush> logger)
    {
        _db = db;
        _http = http;
        _logger = logger;
        _key = new Lazy<ECDsa>(LoadKey, LazyThreadSafetyMode.ExecutionAndPublication);
    }

    /// <summary>Gets Seedy's public key, which browsers subscribe with (base64url, uncompressed P-256 point).</summary>
    public string PublicKey => B64(PointOf(_key.Value.ExportParameters(false)));

    /// <summary>Gets whether an address belongs to a push service Seedy sends to.</summary>
    /// <param name="endpoint">The subscription's address.</param>
    /// <returns>True for an https address of a known push service.</returns>
    public static bool IsPushService(string? endpoint)
    {
        if (!Uri.TryCreate(endpoint, UriKind.Absolute, out var uri) || uri.Scheme != Uri.UriSchemeHttps || !uri.IsDefaultPort)
        {
            return false;
        }

        var host = uri.IdnHost;
        return Array.Exists(Services, s => host.Equals(s, StringComparison.OrdinalIgnoreCase) || host.EndsWith("." + s, StringComparison.OrdinalIgnoreCase));
    }

    /// <summary>Gets whether a browser's keys look right: a 65-byte P-256 point and a 16-byte secret.</summary>
    /// <param name="p256dh">Public key (base64url).</param>
    /// <param name="auth">Auth secret (base64url).</param>
    /// <returns>True when both decode to the right sizes.</returns>
    public static bool AreKeys(string? p256dh, string? auth)
        => TryB64(p256dh) is { Length: 65 } p && p[0] == 4 && TryB64(auth) is { Length: 16 };

    /// <summary>Sends a message to a browser.</summary>
    /// <param name="s">Where to.</param>
    /// <param name="message">What, as JSON (the service worker reads it).</param>
    /// <param name="topic">Messages with the same topic replace each other while they wait for the browser.</param>
    /// <param name="ct">Cancellation.</param>
    /// <returns>What the push service did.</returns>
    public async Task<PushResult> SendAsync(PushSubscription s, object message, string? topic, CancellationToken ct)
    {
        if (!IsPushService(s.Endpoint))
        {
            return PushResult.Gone;
        }

        byte[] body;
        try
        {
            body = Encrypt(JsonSerializer.SerializeToUtf8Bytes(message), FromB64(s.P256dh), FromB64(s.Auth));
        }
        catch (Exception ex) when (ex is CryptographicException or FormatException or ArgumentException)
        {
            _logger.LogInformation("Dropping a browser subscription with unusable keys: {Message}", ex.Message);
            return PushResult.Gone;
        }

        var endpoint = new Uri(s.Endpoint);
        using var request = new HttpRequestMessage(HttpMethod.Post, endpoint) { Content = new ByteArrayContent(body) };
        request.Content.Headers.ContentType = new MediaTypeHeaderValue("application/octet-stream");
        request.Content.Headers.ContentEncoding.Add("aes128gcm");
        // A day: a laptop opened the next morning still hears about it.
        request.Headers.Add("TTL", "86400");
        request.Headers.Add("Urgency", "normal");
        if (!string.IsNullOrEmpty(topic))
        {
            request.Headers.Add("Topic", topic);
        }

        request.Headers.TryAddWithoutValidation("Authorization", $"vapid t={Jwt(endpoint.GetLeftPart(UriPartial.Authority))}, k={PublicKey}");
        try
        {
            var client = _http.CreateClient("Seedy");
            client.Timeout = TimeSpan.FromSeconds(15);
            using var response = await client.SendAsync(request, ct).ConfigureAwait(false);
            if (response.IsSuccessStatusCode)
            {
                return PushResult.Sent;
            }

            if (response.StatusCode is HttpStatusCode.NotFound or HttpStatusCode.Gone)
            {
                return PushResult.Gone;
            }

            var text = await response.Content.ReadAsStringAsync(ct).ConfigureAwait(false);
            _logger.LogWarning("{Host} refused a Seedy notification: {Status} {Text}", endpoint.Host, (int)response.StatusCode, text.Length > 200 ? text[..200] : text);
            return PushResult.Failed;
        }
        catch (Exception ex) when (ex is HttpRequestException or TaskCanceledException && !ct.IsCancellationRequested)
        {
            _logger.LogInformation("Couldn't reach {Host} for a Seedy notification: {Message}", endpoint.Host, ex.Message);
            return PushResult.Failed;
        }
    }

    /// <summary>
    /// Encrypts a message for a browser (RFC 8291): one aes128gcm record, its header carrying the salt and the sender's
    /// one-time public key.
    /// </summary>
    /// <param name="payload">The message.</param>
    /// <param name="uaPublic">The browser's public key (65 bytes).</param>
    /// <param name="authSecret">The browser's auth secret (16 bytes).</param>
    /// <param name="sender">The one-time key (a fresh one when null; set by tests).</param>
    /// <param name="salt">The salt (random when null; set by tests).</param>
    /// <returns>The body to post.</returns>
    public static byte[] Encrypt(byte[] payload, byte[] uaPublic, byte[] authSecret, ECDiffieHellman? sender = null, byte[]? salt = null)
    {
        if (uaPublic.Length != 65 || uaPublic[0] != 4 || authSecret.Length != 16)
        {
            throw new ArgumentException("The browser's keys have the wrong size.");
        }

        using var fresh = sender is null ? ECDiffieHellman.Create(ECCurve.NamedCurves.nistP256) : null;
        var key = sender ?? fresh!;
        var asPublic = PointOf(key.ExportParameters(false));
        using var ua = ECDiffieHellman.Create(new ECParameters
        {
            Curve = ECCurve.NamedCurves.nistP256,
            Q = new ECPoint { X = uaPublic[1..33], Y = uaPublic[33..65] }
        });
        var shared = key.DeriveRawSecretAgreement(ua.PublicKey);

        var prkKey = HKDF.Extract(HashAlgorithmName.SHA256, shared, authSecret);
        var ikm = HKDF.Expand(HashAlgorithmName.SHA256, prkKey, 32, [.. KeyInfo, .. uaPublic, .. asPublic]);
        salt ??= RandomNumberGenerator.GetBytes(16);
        var prk = HKDF.Extract(HashAlgorithmName.SHA256, ikm, salt);
        var cek = HKDF.Expand(HashAlgorithmName.SHA256, prk, 16, CekInfo);
        var nonce = HKDF.Expand(HashAlgorithmName.SHA256, prk, 12, NonceInfo);

        // The message, then the last-record delimiter.
        var plain = new byte[payload.Length + 1];
        payload.CopyTo(plain, 0);
        plain[^1] = 2;
        var cipher = new byte[plain.Length];
        var tag = new byte[16];
        using (var aes = new AesGcm(cek, 16))
        {
            aes.Encrypt(nonce, plain, cipher, tag);
        }

        // salt (16) | record size (4) | key id length (1) | key id = the sender's public key (65) | record.
        var body = new byte[86 + cipher.Length + tag.Length];
        salt.CopyTo(body, 0);
        BinaryPrimitives.WriteUInt32BigEndian(body.AsSpan(16), 4096);
        body[20] = 65;
        asPublic.CopyTo(body, 21);
        cipher.CopyTo(body, 86);
        tag.CopyTo(body, 86 + cipher.Length);
        return body;
    }

    /// <inheritdoc />
    public void Dispose()
    {
        if (_key.IsValueCreated)
        {
            _key.Value.Dispose();
        }
    }

    private ECDsa LoadKey()
    {
        var stored = _db.Key(KeyName);
        if (stored is null)
        {
            using var made = ECDsa.Create(ECCurve.NamedCurves.nistP256);
            // Two first uses at once keep whichever was stored first.
            stored = _db.KeepKey(KeyName, Convert.ToBase64String(made.ExportPkcs8PrivateKey()));
        }

        var key = ECDsa.Create();
        key.ImportPkcs8PrivateKey(Convert.FromBase64String(stored), out _);
        return key;
    }

    // A signed token for one push service (its origin), good for 12 hours and reused for 11.
    private string Jwt(string audience)
    {
        if (_jwts.TryGetValue(audience, out var hit) && hit.Until > DateTime.UtcNow)
        {
            return hit.Jwt;
        }

        var header = B64(Encoding.UTF8.GetBytes("{\"typ\":\"JWT\",\"alg\":\"ES256\"}"));
        var claims = B64(JsonSerializer.SerializeToUtf8Bytes(new Dictionary<string, object>
        {
            ["aud"] = audience,
            ["exp"] = DateTimeOffset.UtcNow.AddHours(12).ToUnixTimeSeconds(),
            ["sub"] = Subject
        }));
        var signed = header + "." + claims;
        // .NET signs ECDSA as r‖s (IEEE P1363), which is what JWT's ES256 wants.
        var jwt = signed + "." + B64(_key.Value.SignData(Encoding.ASCII.GetBytes(signed), HashAlgorithmName.SHA256));
        _jwts[audience] = (jwt, DateTime.UtcNow.AddHours(11));
        return jwt;
    }

    private static byte[] PointOf(ECParameters p) => [4, .. p.Q.X!, .. p.Q.Y!];

    /// <summary>Base64url without padding.</summary>
    /// <param name="bytes">Bytes.</param>
    /// <returns>Text.</returns>
    public static string B64(byte[] bytes) => Convert.ToBase64String(bytes).TrimEnd('=').Replace('+', '-').Replace('/', '_');

    private static byte[] FromB64(string text)
    {
        var s = text.Trim().Replace('-', '+').Replace('_', '/');
        return Convert.FromBase64String(s.PadRight(s.Length + ((4 - (s.Length % 4)) % 4), '='));
    }

    private static byte[]? TryB64(string? text)
    {
        if (string.IsNullOrWhiteSpace(text))
        {
            return null;
        }

        try
        {
            return FromB64(text);
        }
        catch (FormatException)
        {
            return null;
        }
    }

    /// <summary>A short topic for a message ("same request, same topic"): push services allow 32 base64url characters.</summary>
    /// <param name="key">What the message is about.</param>
    /// <returns>The topic.</returns>
    public static string TopicOf(string key) => B64(SHA256.HashData(Encoding.UTF8.GetBytes(key)))[..32];
}
