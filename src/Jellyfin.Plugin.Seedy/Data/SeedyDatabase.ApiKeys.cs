using System;
using System.Collections.Generic;
using Microsoft.Data.Sqlite;

namespace Jellyfin.Plugin.Seedy.Data;

/// <summary>One of a profile's API keys. The key itself is a Jellyfin access token on a device of the profile.</summary>
/// <param name="Id">Key id.</param>
/// <param name="UserId">User id ("N").</param>
/// <param name="Name">What the person named it after.</param>
/// <param name="DeviceId">The Jellyfin device holding its token.</param>
/// <param name="CreatedAt">When it was made (UTC).</param>
/// <param name="ExpiresAt">When it stops working (UTC), or null for never.</param>
public sealed record ApiKeyRow(string Id, string UserId, string Name, string DeviceId, DateTime CreatedAt, DateTime? ExpiresAt);

/// <summary>Profiles' API keys: names and expiry dates. Jellyfin holds the tokens.</summary>
public sealed partial class SeedyDatabase
{
    private static void MigrateApiKeys(SqliteConnection c)
    {
        using var cmd = c.CreateCommand();
        cmd.CommandText = """
            CREATE TABLE IF NOT EXISTS api_keys (
                id TEXT PRIMARY KEY,
                user_id TEXT NOT NULL,
                name TEXT NOT NULL,
                device_id TEXT NOT NULL,
                created_at INTEGER NOT NULL,
                expires_at INTEGER
            );
            CREATE INDEX IF NOT EXISTS ix_api_keys_user ON api_keys(user_id);
            """;
        cmd.ExecuteNonQuery();
    }

    /// <summary>Saves a new key.</summary>
    /// <param name="k">Key.</param>
    public void AddApiKey(ApiKeyRow k) => Write(c =>
    {
        using var cmd = c.CreateCommand();
        cmd.CommandText = "INSERT INTO api_keys (id, user_id, name, device_id, created_at, expires_at) VALUES ($id, $u, $n, $d, $c, $e)";
        Bind(cmd, "$id", k.Id);
        Bind(cmd, "$u", k.UserId);
        Bind(cmd, "$n", k.Name);
        Bind(cmd, "$d", k.DeviceId);
        Bind(cmd, "$c", Ms(k.CreatedAt));
        Bind(cmd, "$e", MsOrNull(k.ExpiresAt));
        cmd.ExecuteNonQuery();
    });

    /// <summary>Gets keys, newest first.</summary>
    /// <param name="userId">A profile's ("N"), or null for every profile's.</param>
    /// <returns>Keys.</returns>
    public List<ApiKeyRow> ApiKeys(string? userId = null)
    {
        using var c = Open();
        using var cmd = c.CreateCommand();
        cmd.CommandText = "SELECT id, user_id, name, device_id, created_at, expires_at FROM api_keys"
            + (userId is null ? string.Empty : " WHERE user_id = $u")
            + " ORDER BY created_at DESC";
        if (userId is not null)
        {
            Bind(cmd, "$u", userId);
        }

        return ReadAll(cmd, r => new ApiKeyRow(r.GetString(0), r.GetString(1), r.GetString(2), r.GetString(3), FromMs(r.GetInt64(4)), DateOrNull(r, 5)));
    }

    /// <summary>Forgets a key.</summary>
    /// <param name="id">Key id.</param>
    public void DeleteApiKey(string id) => Write(c =>
    {
        using var cmd = c.CreateCommand();
        cmd.CommandText = "DELETE FROM api_keys WHERE id = $id";
        Bind(cmd, "$id", id);
        cmd.ExecuteNonQuery();
    });
}
