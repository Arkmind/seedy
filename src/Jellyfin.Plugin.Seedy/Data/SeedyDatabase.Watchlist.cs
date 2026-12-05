using System;
using System.Collections.Generic;
using Microsoft.Data.Sqlite;

namespace Jellyfin.Plugin.Seedy.Data;

/// <summary>A title on a profile's watchlist: a library item, or a title from Requests that isn't on the server yet.</summary>
public sealed class WatchlistRecord
{
    /// <summary>Gets or sets the entry's key: the item id ("N"), or "movie:123" / "tv:123" for a title not in the library.</summary>
    public string Key { get; set; } = string.Empty;

    /// <summary>Gets or sets the library item ("N"), once the title is on the server.</summary>
    public string? ItemId { get; set; }

    /// <summary>Gets or sets the TMDB id, when known.</summary>
    public int? TmdbId { get; set; }

    /// <summary>Gets or sets "movie" or "tv".</summary>
    public string MediaType { get; set; } = "movie";

    /// <summary>Gets or sets the title, as it was when added (shown until the title reaches the library).</summary>
    public string Title { get; set; } = string.Empty;

    /// <summary>Gets or sets the year, as it was when added.</summary>
    public string? Year { get; set; }

    /// <summary>Gets or sets TMDB's poster path, for a title not in the library.</summary>
    public string? PosterPath { get; set; }

    /// <summary>Gets or sets when it was added (UTC).</summary>
    public DateTime AddedAt { get; set; }
}

/// <summary>Watchlists. Jellyfin has favorites but no list of what a person means to watch, so Seedy keeps one.</summary>
public sealed partial class SeedyDatabase
{
    private const string WatchlistColumns = "entry, item_id, tmdb_id, media_type, title, year, poster_path, added_at";

    private static void MigrateWatchlist(SqliteConnection c)
    {
        using var cmd = c.CreateCommand();
        cmd.CommandText = """
            CREATE TABLE IF NOT EXISTS watchlist (
                user_id TEXT NOT NULL,
                entry TEXT NOT NULL,
                item_id TEXT,
                tmdb_id INTEGER,
                media_type TEXT NOT NULL DEFAULT 'movie',
                title TEXT NOT NULL DEFAULT '',
                year TEXT,
                poster_path TEXT,
                added_at INTEGER NOT NULL,
                PRIMARY KEY (user_id, entry)
            );
            CREATE INDEX IF NOT EXISTS ix_watchlist_item ON watchlist(item_id);
            """;
        cmd.ExecuteNonQuery();
    }

    private static WatchlistRecord ReadWatchlist(SqliteDataReader r) => new()
    {
        Key = r.GetString(0),
        ItemId = StrOrNull(r, 1),
        TmdbId = IntOrNull(r, 2),
        MediaType = r.GetString(3),
        Title = r.GetString(4),
        Year = StrOrNull(r, 5),
        PosterPath = StrOrNull(r, 6),
        AddedAt = FromMs(r.GetInt64(7))
    };

    /// <summary>Gets a profile's watchlist, newest first.</summary>
    /// <param name="userId">User id ("N").</param>
    /// <returns>The entries.</returns>
    public List<WatchlistRecord> Watchlist(string userId)
    {
        using var c = Open();
        using var cmd = c.CreateCommand();
        cmd.CommandText = $"SELECT {WatchlistColumns} FROM watchlist WHERE user_id = $u ORDER BY added_at DESC";
        Bind(cmd, "$u", userId);
        return ReadAll(cmd, ReadWatchlist);
    }

    /// <summary>Adds a title to a profile's watchlist. A library item replaces the entry its TMDB title had, keeping
    /// when it was added.</summary>
    /// <param name="userId">User id ("N").</param>
    /// <param name="entry">The entry.</param>
    /// <returns>True when it wasn't on the list yet.</returns>
    public bool AddToWatchlist(string userId, WatchlistRecord entry)
    {
        var added = false;
        Write(c =>
        {
            using var tx = c.BeginTransaction();
            var addedAt = Ms(entry.AddedAt);
            if (entry.ItemId is not null && entry.TmdbId is not null)
            {
                // Saved from Requests before it arrived: it becomes the library item, still where it was in the list.
                using var old = c.CreateCommand();
                old.Transaction = tx;
                old.CommandText = "DELETE FROM watchlist WHERE user_id = $u AND entry = $e RETURNING added_at";
                Bind(old, "$u", userId);
                Bind(old, "$e", TitleKey(entry.MediaType, entry.TmdbId.Value));
                if (old.ExecuteScalar() is long was)
                {
                    addedAt = Math.Min(addedAt, was);
                }
            }

            using var cmd = c.CreateCommand();
            cmd.Transaction = tx;
            cmd.CommandText = $"""
                INSERT INTO watchlist ({WatchlistColumns}, user_id) VALUES ($e, $i, $t, $m, $title, $y, $p, $at, $u)
                ON CONFLICT (user_id, entry) DO NOTHING;
                """;
            Bind(cmd, "$u", userId);
            Bind(cmd, "$e", entry.Key);
            Bind(cmd, "$i", entry.ItemId);
            Bind(cmd, "$t", entry.TmdbId);
            Bind(cmd, "$m", entry.MediaType);
            Bind(cmd, "$title", entry.Title);
            Bind(cmd, "$y", entry.Year);
            Bind(cmd, "$p", entry.PosterPath);
            Bind(cmd, "$at", addedAt);
            added = cmd.ExecuteNonQuery() > 0;
            tx.Commit();
        });
        return added;
    }

    /// <summary>Takes entries off a profile's watchlist.</summary>
    /// <param name="userId">User id ("N").</param>
    /// <param name="keys">Entry keys: item ids ("N") or "movie:123" / "tv:123".</param>
    /// <returns>How many were removed.</returns>
    public int RemoveFromWatchlist(string userId, IReadOnlyList<string> keys)
    {
        var removed = 0;
        if (keys.Count == 0)
        {
            return 0;
        }

        Write(c =>
        {
            using var cmd = c.CreateCommand();
            var names = Names("$k", keys.Count);
            cmd.CommandText = $"DELETE FROM watchlist WHERE user_id = $u AND (entry IN ({names}) OR item_id IN ({names}))";
            Bind(cmd, "$u", userId);
            BindList(cmd, "$k", keys);
            removed = cmd.ExecuteNonQuery();
        });
        return removed;
    }

    /// <summary>Points a title saved from Requests at the library item it became.</summary>
    /// <param name="userId">User id ("N").</param>
    /// <param name="key">The title's entry ("movie:123").</param>
    /// <param name="itemId">The library item ("N").</param>
    public void ResolveWatchlist(string userId, string key, string itemId) => Write(c =>
    {
        using var cmd = c.CreateCommand();
        // The item's own entry, if one was added meanwhile, wins.
        cmd.CommandText = """
            UPDATE OR IGNORE watchlist SET entry = $i, item_id = $i WHERE user_id = $u AND entry = $e;
            DELETE FROM watchlist WHERE user_id = $u AND entry = $e;
            """;
        Bind(cmd, "$u", userId);
        Bind(cmd, "$e", key);
        Bind(cmd, "$i", itemId);
        cmd.ExecuteNonQuery();
    });

    /// <summary>Gets the profiles whose watchlist holds an item.</summary>
    /// <param name="itemId">Item id ("N").</param>
    /// <returns>User ids ("N").</returns>
    public List<string> WatchlistedBy(string itemId)
    {
        using var c = Open();
        using var cmd = c.CreateCommand();
        cmd.CommandText = "SELECT user_id FROM watchlist WHERE item_id = $i";
        Bind(cmd, "$i", itemId);
        return ReadAll(cmd, r => r.GetString(0));
    }

    /// <summary>The entry key of a title that isn't in the library.</summary>
    /// <param name="mediaType">movie or tv.</param>
    /// <param name="tmdbId">TMDB id.</param>
    /// <returns>"movie:123" or "tv:123".</returns>
    public static string TitleKey(string mediaType, int tmdbId)
        => (mediaType == "tv" ? "tv:" : "movie:") + tmdbId.ToString(System.Globalization.CultureInfo.InvariantCulture);
}
