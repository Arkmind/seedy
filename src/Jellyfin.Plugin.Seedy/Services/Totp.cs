using System;
using System.Globalization;
using System.Security.Cryptography;
using System.Text;

namespace Jellyfin.Plugin.Seedy.Services;

/// <summary>
/// Authenticator-app codes (RFC 6238: HMAC-SHA1, 30-second steps, 6 digits), the form every app reads from a QR code.
/// </summary>
public static class Totp
{
    private const string Alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567";
    private const int StepSeconds = 30;

    /// <summary>A new shared secret: 160 random bits, base32.</summary>
    /// <returns>Secret.</returns>
    public static string NewSecret() => ToBase32(RandomNumberGenerator.GetBytes(20));

    /// <summary>The 30-second step a moment falls in.</summary>
    /// <param name="utc">Moment.</param>
    /// <returns>Step.</returns>
    public static long StepOf(DateTime utc) => new DateTimeOffset(DateTime.SpecifyKind(utc, DateTimeKind.Utc)).ToUnixTimeSeconds() / StepSeconds;

    /// <summary>The code an app shows during a step.</summary>
    /// <param name="secret">Base32 secret.</param>
    /// <param name="step">Step.</param>
    /// <returns>Six digits.</returns>
    public static string Code(string secret, long step)
    {
        var counter = new byte[8];
        for (var i = 7; i >= 0; i--)
        {
            counter[i] = (byte)(step & 0xff);
            step >>= 8;
        }

        var hash = HMACSHA1.HashData(FromBase32(secret), counter);
        var offset = hash[^1] & 0x0f;
        var value = ((hash[offset] & 0x7f) << 24) | (hash[offset + 1] << 16) | (hash[offset + 2] << 8) | hash[offset + 3];
        return (value % 1_000_000).ToString("D6", CultureInfo.InvariantCulture);
    }

    /// <summary>
    /// The step a typed code belongs to, allowing one step either side for clocks that drift, and never a step at or
    /// before <paramref name="after"/> (a code works once).
    /// </summary>
    /// <param name="secret">Base32 secret.</param>
    /// <param name="code">What the person typed (spaces and dashes ignored).</param>
    /// <param name="now">Now.</param>
    /// <param name="after">The last step already used.</param>
    /// <returns>The step, or null when the code doesn't match.</returns>
    public static long? Match(string secret, string code, DateTime now, long after)
    {
        var digits = Digits(code);
        if (digits.Length != 6)
        {
            return null;
        }

        var current = StepOf(now);
        for (var step = current - 1; step <= current + 1; step++)
        {
            if (step > after && CryptographicOperations.FixedTimeEquals(Encoding.ASCII.GetBytes(Code(secret, step)), Encoding.ASCII.GetBytes(digits)))
            {
                return step;
            }
        }

        return null;
    }

    /// <summary>The otpauth:// address an authenticator app reads from the QR code.</summary>
    /// <param name="issuer">"Seedy · Arky's server".</param>
    /// <param name="account">The profile's name.</param>
    /// <param name="secret">Base32 secret.</param>
    /// <returns>Address.</returns>
    public static string Uri(string issuer, string account, string secret)
        => $"otpauth://totp/{System.Uri.EscapeDataString(issuer)}:{System.Uri.EscapeDataString(account)}?secret={secret}&issuer={System.Uri.EscapeDataString(issuer)}&algorithm=SHA1&digits=6&period={StepSeconds}";

    /// <summary>Just the digits of what was typed.</summary>
    /// <param name="code">Typed code.</param>
    /// <returns>Digits.</returns>
    public static string Digits(string? code)
    {
        var sb = new StringBuilder();
        foreach (var ch in code ?? string.Empty)
        {
            if (ch is >= '0' and <= '9')
            {
                sb.Append(ch);
            }
        }

        return sb.ToString();
    }

    private static string ToBase32(byte[] data)
    {
        var sb = new StringBuilder((data.Length * 8 + 4) / 5);
        int buffer = 0, bits = 0;
        foreach (var b in data)
        {
            buffer = (buffer << 8) | b;
            bits += 8;
            while (bits >= 5)
            {
                sb.Append(Alphabet[(buffer >> (bits - 5)) & 31]);
                bits -= 5;
            }
        }

        if (bits > 0)
        {
            sb.Append(Alphabet[(buffer << (5 - bits)) & 31]);
        }

        return sb.ToString();
    }

    private static byte[] FromBase32(string text)
    {
        var clean = text.Replace(" ", string.Empty, StringComparison.Ordinal).TrimEnd('=').ToUpperInvariant();
        var bytes = new byte[clean.Length * 5 / 8];
        int buffer = 0, bits = 0, n = 0;
        foreach (var ch in clean)
        {
            var v = Alphabet.IndexOf(ch, StringComparison.Ordinal);
            if (v < 0)
            {
                continue;
            }

            buffer = (buffer << 5) | v;
            bits += 5;
            if (bits >= 8)
            {
                bytes[n++] = (byte)((buffer >> (bits - 8)) & 0xff);
                bits -= 8;
            }
        }

        return n == bytes.Length ? bytes : bytes[..n];
    }
}
