using System;
using System.Collections.Generic;
using System.Text.Json.Serialization;
using MediaBrowser.Controller.Authentication;

namespace Jellyfin.Plugin.Seedy.Api;

/// <summary>The body of a password sign-in that needs the second step.</summary>
public sealed class TwoStepRequiredDto
{
    [JsonPropertyName("twoStep")] public TwoStepChallengeDto TwoStep { get; set; } = new();
}

/// <summary>A sign-in waiting for its second step, and the ways to give it.</summary>
public sealed class TwoStepChallengeDto
{
    [JsonPropertyName("challenge")] public string Challenge { get; set; } = string.Empty;

    [JsonPropertyName("userId")] public string UserId { get; set; } = string.Empty;

    [JsonPropertyName("userName")] public string UserName { get; set; } = string.Empty;

    /// <summary>Gets or sets the profile picture's tag, for the card's face.</summary>
    [JsonPropertyName("imageTag")] public string? ImageTag { get; set; }

    /// <summary>Gets or sets a value indicating whether an authenticator app is set up.</summary>
    [JsonPropertyName("app")] public bool App { get; set; }

    /// <summary>Gets or sets the phones a request would go to ("Pixel 9").</summary>
    [JsonPropertyName("phones")] public List<string> Phones { get; set; } = new();

    [JsonPropertyName("recoveryLeft")] public int RecoveryLeft { get; set; }

    /// <summary>Gets or sets a value indicating whether the browser can be trusted for 30 days (the profile asks on new browsers only).</summary>
    [JsonPropertyName("canTrust")] public bool CanTrust { get; set; }

    /// <summary>Gets or sets what authenticator apps file the codes under: "Seedy · Arky's server".</summary>
    [JsonPropertyName("issuer")] public string Issuer { get; set; } = string.Empty;

    [JsonPropertyName("expiresAt")] public DateTime ExpiresAt { get; set; }
}

/// <summary>A code (or recovery code) for a challenge.</summary>
public sealed class TwoStepCodeBody
{
    [JsonPropertyName("challenge")] public string? Challenge { get; set; }

    [JsonPropertyName("code")] public string? Code { get; set; }

    [JsonPropertyName("trust")] public bool Trust { get; set; }
}

/// <summary>A challenge, for the phone request.</summary>
public sealed class TwoStepChallengeBody
{
    [JsonPropertyName("challenge")] public string? Challenge { get; set; }

    [JsonPropertyName("trust")] public bool Trust { get; set; }
}

/// <summary>How a second step went.</summary>
public sealed class TwoStepResultDto
{
    /// <summary>Gets or sets ok, wrong, wait, expired, denied or pending.</summary>
    [JsonPropertyName("state")] public string State { get; set; } = "ok";

    /// <summary>Gets or sets Jellyfin's sign-in result (PascalCase, as /Users/AuthenticateByName returns it).</summary>
    [JsonPropertyName("auth")] public AuthenticationResult? Auth { get; set; }

    /// <summary>Gets or sets the token a trusted browser sends back as X-Seedy-Trust.</summary>
    [JsonPropertyName("trustToken")] public string? TrustToken { get; set; }

    [JsonPropertyName("triesLeft")] public int? TriesLeft { get; set; }

    [JsonPropertyName("retryAfter")] public int? RetryAfter { get; set; }

    [JsonPropertyName("recoveryLeft")] public int? RecoveryLeft { get; set; }

    [JsonPropertyName("answeredOn")] public string? AnsweredOn { get; set; }
}

/// <summary>A request sent to the phones: the number the browser shows.</summary>
public sealed class TwoStepPhoneStartDto
{
    [JsonPropertyName("number")] public int Number { get; set; }

    [JsonPropertyName("phones")] public List<string> Phones { get; set; } = new();

    [JsonPropertyName("expiresAt")] public DateTime ExpiresAt { get; set; }
}

/// <summary>A sign-in request, as the phone shows it.</summary>
public sealed class TwoStepRequestDto
{
    [JsonPropertyName("id")] public string Id { get; set; } = string.Empty;

    /// <summary>Gets or sets what's signing in ("Chrome on Windows").</summary>
    [JsonPropertyName("device")] public string Device { get; set; } = string.Empty;

    [JsonPropertyName("ip")] public string? Ip { get; set; }

    /// <summary>Gets or sets "home" or "away".</summary>
    [JsonPropertyName("network")] public string? Network { get; set; }

    [JsonPropertyName("server")] public string Server { get; set; } = string.Empty;

    [JsonPropertyName("userName")] public string UserName { get; set; } = string.Empty;

    /// <summary>Gets or sets the three numbers to pick from.</summary>
    [JsonPropertyName("options")] public int[] Options { get; set; } = [];

    [JsonPropertyName("createdAt")] public DateTime CreatedAt { get; set; }

    [JsonPropertyName("expiresAt")] public DateTime ExpiresAt { get; set; }

    [JsonPropertyName("test")] public bool Test { get; set; }

    /// <summary>Gets or sets pending, approved or denied (after an answer).</summary>
    [JsonPropertyName("state")] public string State { get; set; } = "pending";
}

/// <summary>A phone's answer.</summary>
public sealed class TwoStepAnswerBody
{
    /// <summary>Gets or sets the number tapped, or null for "Not me".</summary>
    [JsonPropertyName("number")] public int? Number { get; set; }
}

/// <summary>Settings › Two-step verification.</summary>
public sealed class TwoStepStateDto
{
    [JsonPropertyName("on")] public bool On { get; set; }

    [JsonPropertyName("since")] public DateTime? Since { get; set; }

    /// <summary>Gets or sets "new" (new browsers) or "always" (every sign-in).</summary>
    [JsonPropertyName("mode")] public string Mode { get; set; } = "new";

    /// <summary>Gets or sets a value indicating whether the admin asks admins (this profile is one) to keep it on.</summary>
    [JsonPropertyName("required")] public bool Required { get; set; }

    /// <summary>Gets or sets when the first app was added (Seedy 1.1.0 reads it; newer clients read <see cref="Apps"/>).</summary>
    [JsonPropertyName("appAddedAt")] public DateTime? AppAddedAt { get; set; }

    [JsonPropertyName("hasApp")] public bool HasApp { get; set; }

    /// <summary>Gets or sets the authenticator apps, oldest first.</summary>
    [JsonPropertyName("apps")] public List<TwoStepAppDto> Apps { get; set; } = new();

    /// <summary>Gets or sets the phones that approve sign-ins.</summary>
    [JsonPropertyName("phones")] public List<TwoStepPhoneDto> Phones { get; set; } = new();

    /// <summary>Gets or sets every Seedy phone the profile is signed in on, approving or not.</summary>
    [JsonPropertyName("devices")] public List<TwoStepPhoneDto> Devices { get; set; } = new();

    [JsonPropertyName("recoveryLeft")] public int RecoveryLeft { get; set; }

    [JsonPropertyName("recoveryTotal")] public int RecoveryTotal { get; set; }

    [JsonPropertyName("trusted")] public List<TwoStepTrustedDto> Trusted { get; set; } = new();

    [JsonPropertyName("recent")] public List<TwoStepSignInDto> Recent { get; set; } = new();

    /// <summary>Gets or sets when the password last changed (from the activity log).</summary>
    [JsonPropertyName("passwordChangedAt")] public DateTime? PasswordChangedAt { get; set; }

    [JsonPropertyName("issuer")] public string Issuer { get; set; } = string.Empty;
}

/// <summary>A Seedy phone of the profile.</summary>
public sealed class TwoStepPhoneDto
{
    [JsonPropertyName("id")] public string Id { get; set; } = string.Empty;

    [JsonPropertyName("name")] public string Name { get; set; } = string.Empty;

    [JsonPropertyName("app")] public string App { get; set; } = string.Empty;

    /// <summary>Gets or sets when it last answered a request, else when it last used Seedy.</summary>
    [JsonPropertyName("lastUsedAt")] public DateTime? LastUsedAt { get; set; }

    /// <summary>Gets or sets a value indicating whether it approves sign-ins.</summary>
    [JsonPropertyName("approves")] public bool Approves { get; set; }

    /// <summary>Gets or sets a value indicating whether it's the device asking.</summary>
    [JsonPropertyName("current")] public bool Current { get; set; }
}

/// <summary>A trusted browser.</summary>
public sealed class TwoStepTrustedDto
{
    [JsonPropertyName("id")] public string Id { get; set; } = string.Empty;

    [JsonPropertyName("label")] public string Label { get; set; } = string.Empty;

    [JsonPropertyName("lastUsedAt")] public DateTime? LastUsedAt { get; set; }

    [JsonPropertyName("expiresAt")] public DateTime ExpiresAt { get; set; }

    [JsonPropertyName("current")] public bool Current { get; set; }
}

/// <summary>A sign-in through the second step.</summary>
public sealed class TwoStepSignInDto
{
    [JsonPropertyName("at")] public DateTime At { get; set; }

    [JsonPropertyName("device")] public string Device { get; set; } = string.Empty;

    [JsonPropertyName("ip")] public string? Ip { get; set; }

    [JsonPropertyName("network")] public string? Network { get; set; }

    /// <summary>Gets or sets phone, app, recovery, denied or wrong.</summary>
    [JsonPropertyName("outcome")] public string Outcome { get; set; } = string.Empty;

    /// <summary>Gets or sets the phone, for phone and denied.</summary>
    [JsonPropertyName("via")] public string? Via { get; set; }
}

/// <summary>A new authenticator secret to scan.</summary>
public sealed class TwoStepSetupDto
{
    [JsonPropertyName("id")] public string Id { get; set; } = string.Empty;

    /// <summary>Gets or sets the secret, for typing in by hand.</summary>
    [JsonPropertyName("secret")] public string Secret { get; set; } = string.Empty;

    /// <summary>Gets or sets the otpauth:// address the QR code holds.</summary>
    [JsonPropertyName("uri")] public string Uri { get; set; } = string.Empty;

    [JsonPropertyName("issuer")] public string Issuer { get; set; } = string.Empty;
}

/// <summary>A setup step's body.</summary>
public sealed class TwoStepSetupBody
{
    [JsonPropertyName("id")] public string? Id { get; set; }

    [JsonPropertyName("code")] public string? Code { get; set; }

    /// <summary>Gets or sets the phones (device ids) that approve sign-ins.</summary>
    [JsonPropertyName("phones")] public List<string>? Phones { get; set; }

    /// <summary>Gets or sets a value indicating whether two-step is on and only an app changes.</summary>
    [JsonPropertyName("appOnly")] public bool AppOnly { get; set; }

    /// <summary>Gets or sets a value indicating whether the new app joins the others. Without it, appOnly replaces them all
    /// (Seedy 1.1.0, which had one app).</summary>
    [JsonPropertyName("add")] public bool Add { get; set; }

    /// <summary>Gets or sets what to call the new app ("Bitwarden").</summary>
    [JsonPropertyName("name")] public string? Name { get; set; }
}

/// <summary>One authenticator app.</summary>
public sealed class TwoStepAppDto
{
    [JsonPropertyName("id")] public string Id { get; set; } = string.Empty;

    /// <summary>Gets or sets its name, or empty ("Authenticator app").</summary>
    [JsonPropertyName("name")] public string Name { get; set; } = string.Empty;

    [JsonPropertyName("addedAt")] public DateTime AddedAt { get; set; }

    [JsonPropertyName("lastUsedAt")] public DateTime? LastUsedAt { get; set; }
}

/// <summary>A new name.</summary>
public sealed class TwoStepNameBody
{
    [JsonPropertyName("name")] public string? Name { get; set; }
}

/// <summary>Recovery codes, in order.</summary>
public sealed class TwoStepCodesDto
{
    [JsonPropertyName("codes")] public List<TwoStepCodeDto> Codes { get; set; } = new();
}

/// <summary>One recovery code.</summary>
public sealed class TwoStepCodeDto
{
    [JsonPropertyName("code")] public string Code { get; set; } = string.Empty;

    [JsonPropertyName("used")] public bool Used { get; set; }
}

/// <summary>A value to set.</summary>
public sealed class TwoStepValueBody
{
    [JsonPropertyName("mode")] public string? Mode { get; set; }

    [JsonPropertyName("id")] public string? Id { get; set; }

    [JsonPropertyName("on")] public bool On { get; set; }
}

/// <summary>Two-step across the server (admin pages).</summary>
public sealed class TwoStepAdminStateDto
{
    /// <summary>Gets or sets a value indicating whether admins are asked to keep it on.</summary>
    [JsonPropertyName("forAdmins")] public bool ForAdmins { get; set; }

    [JsonPropertyName("users")] public List<TwoStepAdminDto> Users { get; set; } = new();
}

/// <summary>Whether a profile has two-step on (admin pages).</summary>
public sealed class TwoStepAdminDto
{
    [JsonPropertyName("userId")] public string UserId { get; set; } = string.Empty;

    [JsonPropertyName("on")] public bool On { get; set; }

    [JsonPropertyName("since")] public DateTime? Since { get; set; }
}
