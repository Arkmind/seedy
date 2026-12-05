using System;
using System.Collections.Generic;
using Microsoft.Data.Sqlite;

namespace Jellyfin.Plugin.Seedy.Data;

/// <summary>A browser that gets a profile's request notifications (Web Push).</summary>
/// <param name="Endpoint">The browser's push service address for Seedy.</param>
/// <param name="UserId">User id ("N").</param>
/// <param name="DeviceId">The Jellyfin device it signed in as: signing that device out stops the notifications.</param>
/// <param name="P256dh">The browser's public key (base64url).</param>
/// <param name="Auth">The browser's auth secret (base64url).</param>
/// <param name="Lang">The language the app showed there (en, fr).</param>
public sealed record PushSubscription(string Endpoint, string UserId, string DeviceId, string P256dh, string Auth, string Lang);

/// <summary>Browsers that get request notifications, what each profile's requests were at the last look, and Seedy's
/// own push keys.</summary>
public sealed partial class SeedyDatabase
{
    private static void MigratePush(SqliteConnection c)
    {
        using var cmd = c.CreateCommand();
        cmd.CommandText = """
            CREATE TABLE IF NOT EXISTS push_subscriptions (
                endpoint TEXT NOT NULL,
                user_id TEXT NOT NULL,
                device_id TEXT NOT NULL,
                p256dh TEXT NOT NULL,
                auth TEXT NOT NULL,
                lang TEXT NOT NULL DEFAULT 'en',
                updated_at INTEGER NOT NULL,
                PRIMARY KEY (endpoint, user_id)
            );
            CREATE TABLE IF NOT EXISTS request_watch (
                user_id TEXT PRIMARY KEY,
                seen TEXT NOT NULL,
                updated_at INTEGER NOT NULL
            );
            CREATE TABLE IF NOT EXISTS seedy_keys (
                name TEXT PRIMARY KEY,
                value TEXT NOT NULL
            );
            """;
        cmd.ExecuteNonQuery();
    }

    /// <summary>Adds a browser for a profile, or refreshes it (new keys, language or device). A device is one browser,
    /// so the subscription it had before (its data was cleared, or the subscription renewed) goes.</summary>
    /// <param name="s">The subscription.</param>
    public void SavePushSubscription(PushSubscription s) => Write(c =>
    {
        using var cmd = c.CreateCommand();
        cmd.CommandText = """
            DELETE FROM push_subscriptions WHERE user_id = $u AND device_id = $d AND endpoint <> $e;
            INSERT INTO push_subscriptions (endpoint, user_id, device_id, p256dh, auth, lang, updated_at)
            VALUES ($e, $u, $d, $p, $a, $l, $at)
            ON CONFLICT (endpoint, user_id) DO UPDATE SET device_id = excluded.device_id, p256dh = excluded.p256dh,
                auth = excluded.auth, lang = excluded.lang, updated_at = excluded.updated_at;
            """;
        Bind(cmd, "$e", s.Endpoint);
        Bind(cmd, "$u", s.UserId);
        Bind(cmd, "$d", s.DeviceId);
        Bind(cmd, "$p", s.P256dh);
        Bind(cmd, "$a", s.Auth);
        Bind(cmd, "$l", s.Lang);
        Bind(cmd, "$at", Ms(DateTime.UtcNow));
        cmd.ExecuteNonQuery();
    });

    /// <summary>Gets the browsers that get notifications, all profiles or one.</summary>
    /// <param name="userId">User id ("N"), or null for every profile.</param>
    /// <returns>Subscriptions.</returns>
    public List<PushSubscription> PushSubscriptions(string? userId = null)
    {
        using var c = Open();
        using var cmd = c.CreateCommand();
        cmd.CommandText = "SELECT endpoint, user_id, device_id, p256dh, auth, lang FROM push_subscriptions"
            + (userId is null ? string.Empty : " WHERE user_id = $u");
        if (userId is not null)
        {
            Bind(cmd, "$u", userId);
        }

        return ReadAll(cmd, r => new PushSubscription(r.GetString(0), r.GetString(1), r.GetString(2), r.GetString(3), r.GetString(4), r.GetString(5)));
    }

    /// <summary>Stops notifications to a browser: for one profile, or for all when the browser dropped it.</summary>
    /// <param name="endpoint">The browser's push address.</param>
    /// <param name="userId">User id ("N"), or null for every profile.</param>
    public void RemovePushSubscription(string endpoint, string? userId) => Write(c =>
    {
        using var cmd = c.CreateCommand();
        cmd.CommandText = "DELETE FROM push_subscriptions WHERE endpoint = $e" + (userId is null ? string.Empty : " AND user_id = $u");
        Bind(cmd, "$e", endpoint);
        if (userId is not null)
        {
            Bind(cmd, "$u", userId);
        }

        cmd.ExecuteNonQuery();
    });

    /// <summary>Gets where a profile's requests were at the last look ("seerr:12=Ready;media:ab=Waiting").</summary>
    /// <param name="userId">User id ("N").</param>
    /// <returns>The encoded stages, or null when there was no look yet.</returns>
    public string? RequestWatch(string userId)
    {
        using var c = Open();
        using var cmd = c.CreateCommand();
        cmd.CommandText = "SELECT seen FROM request_watch WHERE user_id = $u";
        Bind(cmd, "$u", userId);
        return cmd.ExecuteScalar() as string;
    }

    /// <summary>Keeps where a profile's requests are now, or forgets them (null) so the next look starts quiet.</summary>
    /// <param name="userId">User id ("N").</param>
    /// <param name="seen">The encoded stages, or null.</param>
    public void SaveRequestWatch(string userId, string? seen) => Write(c =>
    {
        using var cmd = c.CreateCommand();
        cmd.CommandText = seen is null
            ? "DELETE FROM request_watch WHERE user_id = $u"
            : """
              INSERT INTO request_watch (user_id, seen, updated_at) VALUES ($u, $s, $at)
              ON CONFLICT (user_id) DO UPDATE SET seen = excluded.seen, updated_at = excluded.updated_at;
              """;
        Bind(cmd, "$u", userId);
        if (seen is not null)
        {
            Bind(cmd, "$s", seen);
            Bind(cmd, "$at", Ms(DateTime.UtcNow));
        }

        cmd.ExecuteNonQuery();
    });

    /// <summary>Gets one of Seedy's own keys (the push signing key).</summary>
    /// <param name="name">Key name.</param>
    /// <returns>Its value, or null.</returns>
    public string? Key(string name)
    {
        using var c = Open();
        using var cmd = c.CreateCommand();
        cmd.CommandText = "SELECT value FROM seedy_keys WHERE name = $n";
        Bind(cmd, "$n", name);
        return cmd.ExecuteScalar() as string;
    }

    /// <summary>Keeps one of Seedy's own keys, unless one is there already.</summary>
    /// <param name="name">Key name.</param>
    /// <param name="value">Its value.</param>
    /// <returns>The value kept: this one, or the one that was there first.</returns>
    public string KeepKey(string name, string value)
    {
        Write(c =>
        {
            using var cmd = c.CreateCommand();
            cmd.CommandText = "INSERT OR IGNORE INTO seedy_keys (name, value) VALUES ($n, $v)";
            Bind(cmd, "$n", name);
            Bind(cmd, "$v", value);
            cmd.ExecuteNonQuery();
        });
        return Key(name) ?? value;
    }
}
