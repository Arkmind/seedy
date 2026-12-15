using System;
using System.Collections.Generic;
using System.Linq;
using Microsoft.Data.Sqlite;

namespace Jellyfin.Plugin.Seedy.Data;

/// <summary>A profile's two-step settings. Its authenticator apps are <see cref="AuthAppRow"/>s.</summary>
/// <param name="UserId">User id ("N").</param>
/// <param name="OnSince">When two-step was turned on (UTC).</param>
/// <param name="Mode">"new" (trusted browsers skip it) or "always".</param>
public sealed record TwoStepRow(string UserId, DateTime OnSince, string Mode);

/// <summary>One authenticator app (Bitwarden, Google Authenticator…): its own secret, so each can go on its own.</summary>
/// <param name="Id">Row id.</param>
/// <param name="Name">What the profile called it, or empty ("Authenticator app").</param>
/// <param name="Secret">Shared secret (base32).</param>
/// <param name="AddedAt">When it was added (UTC).</param>
/// <param name="LastStep">The last 30-second step a code from it was accepted for, so a code works once.</param>
/// <param name="LastUsedAt">When a code from it last signed in (UTC).</param>
public sealed record AuthAppRow(string Id, string Name, string Secret, DateTime AddedAt, long LastStep, DateTime? LastUsedAt);

/// <summary>One recovery code.</summary>
/// <param name="Index">1 to 10, as shown.</param>
/// <param name="Code">The code ("7KQ2-M9XD").</param>
/// <param name="UsedAt">When it was used (UTC), or null.</param>
public sealed record RecoveryCodeRow(int Index, string Code, DateTime? UsedAt);

/// <summary>A phone that approves the profile's sign-ins: a Seedy app signed in as the profile.</summary>
/// <param name="DeviceId">Jellyfin device id.</param>
/// <param name="Name">Device name when added.</param>
/// <param name="App">App name when added.</param>
/// <param name="AddedAt">When it was added (UTC).</param>
/// <param name="LastUsedAt">When it last answered a request (UTC).</param>
public sealed record ApproverRow(string DeviceId, string Name, string App, DateTime AddedAt, DateTime? LastUsedAt);

/// <summary>A browser that skips the second step for a while.</summary>
/// <param name="Id">Row id.</param>
/// <param name="Hash">SHA-256 of the browser's trust token (hex).</param>
/// <param name="Label">"Chrome on Windows".</param>
/// <param name="DeviceId">The device it was given to.</param>
/// <param name="CreatedAt">When (UTC).</param>
/// <param name="LastUsedAt">Last sign-in it skipped the step for (UTC).</param>
/// <param name="ExpiresAt">When it stops (UTC).</param>
public sealed record TrustRow(string Id, string Hash, string Label, string DeviceId, DateTime CreatedAt, DateTime? LastUsedAt, DateTime ExpiresAt);

/// <summary>One sign-in that went through (or was stopped at) the second step.</summary>
/// <param name="At">When (UTC).</param>
/// <param name="Label">"Chrome on Windows".</param>
/// <param name="Ip">Address, or null.</param>
/// <param name="Network">"home" or "away", or null.</param>
/// <param name="Outcome">phone, app, recovery, denied, wrong.</param>
/// <param name="Via">The phone's name for phone and denied, the app's name (when it has one) for app.</param>
public sealed record SignInLogRow(DateTime At, string Label, string? Ip, string? Network, string Outcome, string? Via);

/// <summary>Two-step verification: settings, recovery codes, approving phones, trusted browsers and the sign-in log.</summary>
public sealed partial class SeedyDatabase
{
    private const int SignInLogKeep = 50;

    private static void MigrateTwoStep(SqliteConnection c)
    {
        using var cmd = c.CreateCommand();
        cmd.CommandText = """
            CREATE TABLE IF NOT EXISTS two_step (
                user_id TEXT PRIMARY KEY,
                secret TEXT,
                app_added_at INTEGER,
                on_since INTEGER NOT NULL,
                mode TEXT NOT NULL DEFAULT 'new',
                last_step INTEGER NOT NULL DEFAULT 0
            );
            CREATE TABLE IF NOT EXISTS two_step_codes (
                user_id TEXT NOT NULL,
                idx INTEGER NOT NULL,
                code TEXT NOT NULL,
                used_at INTEGER,
                PRIMARY KEY (user_id, idx)
            );
            CREATE TABLE IF NOT EXISTS two_step_phones (
                user_id TEXT NOT NULL,
                device_id TEXT NOT NULL,
                name TEXT NOT NULL,
                app TEXT NOT NULL,
                added_at INTEGER NOT NULL,
                last_used_at INTEGER,
                PRIMARY KEY (user_id, device_id)
            );
            CREATE TABLE IF NOT EXISTS two_step_trust (
                id TEXT PRIMARY KEY,
                user_id TEXT NOT NULL,
                hash TEXT NOT NULL,
                label TEXT NOT NULL,
                device_id TEXT NOT NULL,
                created_at INTEGER NOT NULL,
                last_used_at INTEGER,
                expires_at INTEGER NOT NULL
            );
            CREATE INDEX IF NOT EXISTS ix_two_step_trust_user ON two_step_trust(user_id);
            CREATE TABLE IF NOT EXISTS two_step_log (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                user_id TEXT NOT NULL,
                at INTEGER NOT NULL,
                label TEXT NOT NULL,
                ip TEXT,
                network TEXT,
                outcome TEXT NOT NULL,
                via TEXT
            );
            CREATE INDEX IF NOT EXISTS ix_two_step_log_user ON two_step_log(user_id, at);
            CREATE TABLE IF NOT EXISTS two_step_apps (
                id TEXT PRIMARY KEY,
                user_id TEXT NOT NULL,
                name TEXT NOT NULL DEFAULT '',
                secret TEXT NOT NULL,
                added_at INTEGER NOT NULL,
                last_step INTEGER NOT NULL DEFAULT 0,
                last_used_at INTEGER
            );
            CREATE INDEX IF NOT EXISTS ix_two_step_apps_user ON two_step_apps(user_id, added_at);
            """;
        cmd.ExecuteNonQuery();

        // 1.1.0 kept one app on the two_step row (secret, app_added_at, last_step): it becomes the first unnamed app.
        using var tx = c.BeginTransaction();
        using var move = c.CreateCommand();
        move.Transaction = tx;
        move.CommandText = """
            INSERT INTO two_step_apps (id, user_id, name, secret, added_at, last_step)
                SELECT lower(hex(randomblob(9))), user_id, '', secret, COALESCE(app_added_at, on_since), last_step
                FROM two_step WHERE secret IS NOT NULL;
            UPDATE two_step SET secret = NULL, app_added_at = NULL WHERE secret IS NOT NULL;
            """;
        move.ExecuteNonQuery();
        tx.Commit();
    }

    /// <summary>Every profile with two-step on, by user id ("N").</summary>
    /// <returns>Rows.</returns>
    public Dictionary<string, TwoStepRow> TwoStepAll()
    {
        using var c = Open();
        using var cmd = c.CreateCommand();
        cmd.CommandText = "SELECT user_id, on_since, mode FROM two_step";
        return ReadAll(cmd, ReadTwoStep).ToDictionary(r => r.UserId, StringComparer.Ordinal);
    }

    /// <summary>Saves a profile's two-step settings (turning it on when new).</summary>
    /// <param name="row">Settings.</param>
    public void SaveTwoStep(TwoStepRow row) => Write(c =>
    {
        using var cmd = c.CreateCommand();
        cmd.CommandText = """
            INSERT INTO two_step (user_id, on_since, mode) VALUES ($u, $o, $m)
            ON CONFLICT(user_id) DO UPDATE SET on_since = $o, mode = $m
            """;
        Bind(cmd, "$u", row.UserId);
        Bind(cmd, "$o", Ms(row.OnSince));
        Bind(cmd, "$m", row.Mode);
        cmd.ExecuteNonQuery();
    });

    /// <summary>A profile's authenticator apps, oldest first.</summary>
    /// <param name="userId">User id ("N").</param>
    /// <returns>Apps.</returns>
    public List<AuthAppRow> AuthApps(string userId)
    {
        using var c = Open();
        using var cmd = c.CreateCommand();
        cmd.CommandText = "SELECT id, name, secret, added_at, last_step, last_used_at FROM two_step_apps WHERE user_id = $u ORDER BY added_at, id";
        Bind(cmd, "$u", userId);
        return ReadAll(cmd, r => new AuthAppRow(r.GetString(0), r.GetString(1), r.GetString(2), FromMs(r.GetInt64(3)), r.GetInt64(4), DateOrNull(r, 5)));
    }

    /// <summary>Adds an authenticator app; with <paramref name="replaceAll"/>, the profile's other apps go.</summary>
    /// <param name="userId">User id ("N").</param>
    /// <param name="app">The app.</param>
    /// <param name="replaceAll">Remove the profile's other apps first.</param>
    public void AddAuthApp(string userId, AuthAppRow app, bool replaceAll = false) => Write(c =>
    {
        using var tx = c.BeginTransaction();
        if (replaceAll)
        {
            using var del = c.CreateCommand();
            del.Transaction = tx;
            del.CommandText = "DELETE FROM two_step_apps WHERE user_id = $u";
            Bind(del, "$u", userId);
            del.ExecuteNonQuery();
        }

        using var cmd = c.CreateCommand();
        cmd.Transaction = tx;
        cmd.CommandText = """
            INSERT INTO two_step_apps (id, user_id, name, secret, added_at, last_step, last_used_at) VALUES ($i, $u, $n, $s, $a, $l, $t)
            """;
        Bind(cmd, "$i", app.Id);
        Bind(cmd, "$u", userId);
        Bind(cmd, "$n", app.Name);
        Bind(cmd, "$s", app.Secret);
        Bind(cmd, "$a", Ms(app.AddedAt));
        Bind(cmd, "$l", app.LastStep);
        Bind(cmd, "$t", MsOrNull(app.LastUsedAt));
        cmd.ExecuteNonQuery();
        tx.Commit();
    });

    /// <summary>Removes one of a profile's authenticator apps, or all of them when <paramref name="id"/> is null.</summary>
    /// <param name="userId">User id ("N").</param>
    /// <param name="id">The app, or null for all.</param>
    /// <returns>How many went.</returns>
    public int RemoveAuthApp(string userId, string? id)
    {
        var n = 0;
        Write(c =>
        {
            using var cmd = c.CreateCommand();
            cmd.CommandText = id is null
                ? "DELETE FROM two_step_apps WHERE user_id = $u"
                : "DELETE FROM two_step_apps WHERE user_id = $u AND id = $i";
            Bind(cmd, "$u", userId);
            if (id is not null)
            {
                Bind(cmd, "$i", id);
            }

            n = cmd.ExecuteNonQuery();
        });
        return n;
    }

    /// <summary>Renames one of a profile's authenticator apps.</summary>
    /// <param name="userId">User id ("N").</param>
    /// <param name="id">The app.</param>
    /// <param name="name">New name (empty for "Authenticator app").</param>
    /// <returns>False when there's no such app.</returns>
    public bool RenameAuthApp(string userId, string id, string name)
    {
        var n = 0;
        Write(c =>
        {
            using var cmd = c.CreateCommand();
            cmd.CommandText = "UPDATE two_step_apps SET name = $n WHERE user_id = $u AND id = $i";
            Bind(cmd, "$u", userId);
            Bind(cmd, "$i", id);
            Bind(cmd, "$n", name);
            n = cmd.ExecuteNonQuery();
        });
        return n > 0;
    }

    /// <summary>Notes that a code from an app signed in: that step can't be used again.</summary>
    /// <param name="userId">User id ("N").</param>
    /// <param name="id">The app.</param>
    /// <param name="step">The code's 30-second step.</param>
    /// <param name="at">When (UTC).</param>
    public void UseAuthApp(string userId, string id, long step, DateTime at) => Write(c =>
    {
        using var cmd = c.CreateCommand();
        cmd.CommandText = "UPDATE two_step_apps SET last_step = $l, last_used_at = $t WHERE user_id = $u AND id = $i";
        Bind(cmd, "$u", userId);
        Bind(cmd, "$i", id);
        Bind(cmd, "$l", step);
        Bind(cmd, "$t", Ms(at));
        cmd.ExecuteNonQuery();
    });

    /// <summary>Turns two-step off for a profile: its apps, codes, phones and trusted browsers go. The log stays.</summary>
    /// <param name="userId">User id ("N").</param>
    public void DeleteTwoStep(string userId) => Write(c =>
    {
        using var cmd = c.CreateCommand();
        cmd.CommandText = """
            DELETE FROM two_step WHERE user_id = $u;
            DELETE FROM two_step_apps WHERE user_id = $u;
            DELETE FROM two_step_codes WHERE user_id = $u;
            DELETE FROM two_step_phones WHERE user_id = $u;
            DELETE FROM two_step_trust WHERE user_id = $u;
            """;
        Bind(cmd, "$u", userId);
        cmd.ExecuteNonQuery();
    });

    /// <summary>A profile's recovery codes, in order.</summary>
    /// <param name="userId">User id ("N").</param>
    /// <returns>Codes.</returns>
    public List<RecoveryCodeRow> RecoveryCodes(string userId)
    {
        using var c = Open();
        using var cmd = c.CreateCommand();
        cmd.CommandText = "SELECT idx, code, used_at FROM two_step_codes WHERE user_id = $u ORDER BY idx";
        Bind(cmd, "$u", userId);
        return ReadAll(cmd, r => new RecoveryCodeRow(r.GetInt32(0), r.GetString(1), DateOrNull(r, 2)));
    }

    /// <summary>Replaces a profile's recovery codes with new, unused ones.</summary>
    /// <param name="userId">User id ("N").</param>
    /// <param name="codes">Codes, in order.</param>
    public void ReplaceRecoveryCodes(string userId, IReadOnlyList<string> codes) => Write(c =>
    {
        using var tx = c.BeginTransaction();
        using (var del = c.CreateCommand())
        {
            del.Transaction = tx;
            del.CommandText = "DELETE FROM two_step_codes WHERE user_id = $u";
            Bind(del, "$u", userId);
            del.ExecuteNonQuery();
        }

        for (var i = 0; i < codes.Count; i++)
        {
            using var ins = c.CreateCommand();
            ins.Transaction = tx;
            ins.CommandText = "INSERT INTO two_step_codes (user_id, idx, code) VALUES ($u, $i, $c)";
            Bind(ins, "$u", userId);
            Bind(ins, "$i", i + 1);
            Bind(ins, "$c", codes[i]);
            ins.ExecuteNonQuery();
        }

        tx.Commit();
    });

    /// <summary>Marks a recovery code used, unless it already was.</summary>
    /// <param name="userId">User id ("N").</param>
    /// <param name="index">Code number.</param>
    /// <returns>True when this call used it.</returns>
    public bool UseRecoveryCode(string userId, int index)
    {
        var used = false;
        Write(c =>
        {
            using var cmd = c.CreateCommand();
            cmd.CommandText = "UPDATE two_step_codes SET used_at = $t WHERE user_id = $u AND idx = $i AND used_at IS NULL";
            Bind(cmd, "$u", userId);
            Bind(cmd, "$i", index);
            Bind(cmd, "$t", Ms(DateTime.UtcNow));
            used = cmd.ExecuteNonQuery() == 1;
        });
        return used;
    }

    /// <summary>The phones that approve a profile's sign-ins.</summary>
    /// <param name="userId">User id ("N").</param>
    /// <returns>Phones, oldest first.</returns>
    public List<ApproverRow> Approvers(string userId)
    {
        using var c = Open();
        using var cmd = c.CreateCommand();
        cmd.CommandText = "SELECT device_id, name, app, added_at, last_used_at FROM two_step_phones WHERE user_id = $u ORDER BY added_at";
        Bind(cmd, "$u", userId);
        return ReadAll(cmd, r => new ApproverRow(r.GetString(0), r.GetString(1), r.GetString(2), FromMs(r.GetInt64(3)), DateOrNull(r, 4)));
    }

    /// <summary>Adds (or keeps) a phone that approves a profile's sign-ins.</summary>
    /// <param name="userId">User id ("N").</param>
    /// <param name="row">Phone.</param>
    public void AddApprover(string userId, ApproverRow row) => Write(c =>
    {
        using var cmd = c.CreateCommand();
        cmd.CommandText = """
            INSERT INTO two_step_phones (user_id, device_id, name, app, added_at) VALUES ($u, $d, $n, $a, $t)
            ON CONFLICT(user_id, device_id) DO UPDATE SET name = $n, app = $a
            """;
        Bind(cmd, "$u", userId);
        Bind(cmd, "$d", row.DeviceId);
        Bind(cmd, "$n", row.Name);
        Bind(cmd, "$a", row.App);
        Bind(cmd, "$t", Ms(row.AddedAt));
        cmd.ExecuteNonQuery();
    });

    /// <summary>Stops a phone approving a profile's sign-ins.</summary>
    /// <param name="userId">User id ("N").</param>
    /// <param name="deviceId">Device id.</param>
    public void RemoveApprover(string userId, string deviceId) => Write(c =>
    {
        using var cmd = c.CreateCommand();
        cmd.CommandText = "DELETE FROM two_step_phones WHERE user_id = $u AND device_id = $d";
        Bind(cmd, "$u", userId);
        Bind(cmd, "$d", deviceId);
        cmd.ExecuteNonQuery();
    });

    /// <summary>Notes that a phone just answered a request.</summary>
    /// <param name="userId">User id ("N").</param>
    /// <param name="deviceId">Device id.</param>
    public void TouchApprover(string userId, string deviceId) => Write(c =>
    {
        using var cmd = c.CreateCommand();
        cmd.CommandText = "UPDATE two_step_phones SET last_used_at = $t WHERE user_id = $u AND device_id = $d";
        Bind(cmd, "$u", userId);
        Bind(cmd, "$d", deviceId);
        Bind(cmd, "$t", Ms(DateTime.UtcNow));
        cmd.ExecuteNonQuery();
    });

    /// <summary>A profile's trusted browsers that haven't expired, most recently used first.</summary>
    /// <param name="userId">User id ("N").</param>
    /// <returns>Browsers.</returns>
    public List<TrustRow> Trusts(string userId)
    {
        using var c = Open();
        using var cmd = c.CreateCommand();
        cmd.CommandText = "SELECT id, hash, label, device_id, created_at, last_used_at, expires_at FROM two_step_trust WHERE user_id = $u AND expires_at > $now";
        Bind(cmd, "$u", userId);
        Bind(cmd, "$now", Ms(DateTime.UtcNow));
        return ReadAll(cmd, r => new TrustRow(r.GetString(0), r.GetString(1), r.GetString(2), r.GetString(3), FromMs(r.GetInt64(4)), DateOrNull(r, 5), FromMs(r.GetInt64(6))))
            .OrderByDescending(t => t.LastUsedAt ?? t.CreatedAt)
            .ToList();
    }

    /// <summary>Trusts a browser; it replaces what the same device was given before.</summary>
    /// <param name="userId">User id ("N").</param>
    /// <param name="row">Browser.</param>
    public void AddTrust(string userId, TrustRow row) => Write(c =>
    {
        using var cmd = c.CreateCommand();
        cmd.CommandText = """
            DELETE FROM two_step_trust WHERE (user_id = $u AND device_id = $d) OR expires_at <= $now;
            INSERT INTO two_step_trust (id, user_id, hash, label, device_id, created_at, expires_at) VALUES ($id, $u, $h, $l, $d, $c, $e);
            """;
        Bind(cmd, "$id", row.Id);
        Bind(cmd, "$u", userId);
        Bind(cmd, "$h", row.Hash);
        Bind(cmd, "$l", row.Label);
        Bind(cmd, "$d", row.DeviceId);
        Bind(cmd, "$c", Ms(row.CreatedAt));
        Bind(cmd, "$e", Ms(row.ExpiresAt));
        Bind(cmd, "$now", Ms(DateTime.UtcNow));
        cmd.ExecuteNonQuery();
    });

    /// <summary>Notes that a trusted browser skipped the step.</summary>
    /// <param name="id">Row id.</param>
    public void TouchTrust(string id) => Write(c =>
    {
        using var cmd = c.CreateCommand();
        cmd.CommandText = "UPDATE two_step_trust SET last_used_at = $t WHERE id = $id";
        Bind(cmd, "$id", id);
        Bind(cmd, "$t", Ms(DateTime.UtcNow));
        cmd.ExecuteNonQuery();
    });

    /// <summary>Forgets a profile's trusted browsers: all of them, or one.</summary>
    /// <param name="userId">User id ("N").</param>
    /// <param name="id">One browser's row id, or null for all.</param>
    public void DeleteTrusts(string userId, string? id = null) => Write(c =>
    {
        using var cmd = c.CreateCommand();
        cmd.CommandText = "DELETE FROM two_step_trust WHERE user_id = $u" + (id is null ? string.Empty : " AND id = $id");
        Bind(cmd, "$u", userId);
        if (id is not null)
        {
            Bind(cmd, "$id", id);
        }

        cmd.ExecuteNonQuery();
    });

    /// <summary>Adds a line to a profile's sign-in log, keeping the latest few.</summary>
    /// <param name="userId">User id ("N").</param>
    /// <param name="row">Line.</param>
    public void AddSignInLog(string userId, SignInLogRow row) => Write(c =>
    {
        using var cmd = c.CreateCommand();
        cmd.CommandText = """
            INSERT INTO two_step_log (user_id, at, label, ip, network, outcome, via) VALUES ($u, $at, $l, $ip, $n, $o, $v);
            DELETE FROM two_step_log WHERE user_id = $u AND id NOT IN (SELECT id FROM two_step_log WHERE user_id = $u ORDER BY at DESC LIMIT $keep);
            """;
        Bind(cmd, "$u", userId);
        Bind(cmd, "$at", Ms(row.At));
        Bind(cmd, "$l", row.Label);
        Bind(cmd, "$ip", row.Ip);
        Bind(cmd, "$n", row.Network);
        Bind(cmd, "$o", row.Outcome);
        Bind(cmd, "$v", row.Via);
        Bind(cmd, "$keep", SignInLogKeep);
        cmd.ExecuteNonQuery();
    });

    /// <summary>A profile's latest sign-ins through the second step, newest first.</summary>
    /// <param name="userId">User id ("N").</param>
    /// <param name="limit">How many.</param>
    /// <returns>Lines.</returns>
    public List<SignInLogRow> SignInLog(string userId, int limit)
    {
        using var c = Open();
        using var cmd = c.CreateCommand();
        cmd.CommandText = "SELECT at, label, ip, network, outcome, via FROM two_step_log WHERE user_id = $u ORDER BY at DESC LIMIT $n";
        Bind(cmd, "$u", userId);
        Bind(cmd, "$n", limit);
        return ReadAll(cmd, r => new SignInLogRow(FromMs(r.GetInt64(0)), r.GetString(1), StrOrNull(r, 2), StrOrNull(r, 3), r.GetString(4), StrOrNull(r, 5)));
    }

    private static TwoStepRow ReadTwoStep(SqliteDataReader r)
        => new(r.GetString(0), FromMs(r.GetInt64(1)), r.GetString(2));
}
