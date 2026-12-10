using System;
using System.Collections.Generic;
using System.Globalization;

namespace Jellyfin.Plugin.Seedy.Data;

/// <summary>Where a profile really is in its shows, from the play log (going back: a rewatch, a season slept through).</summary>
public sealed partial class SeedyDatabase
{
    // Plays of an episode over this long add up: an episode watched in several sittings.
    private static readonly TimeSpan Sittings = TimeSpan.FromDays(3);

    /// <summary>
    /// The episode of each show a user last watched through: a play that reached the end (or the credits), with the
    /// episode played for at least half its length over that play and the ones of the days before (several sittings,
    /// intro and credits skipped, sped up). Seeking to the end, or playing a bit of an episode for screenshots, doesn't
    /// count.
    /// </summary>
    /// <param name="userId">User id.</param>
    /// <param name="since">Only plays since then (UTC).</param>
    /// <param name="showId">Only this show ("N"), or every show.</param>
    /// <param name="limit">How many shows, the one watched last first.</param>
    /// <returns>Each show ("N") with that episode ("N") and when the play ended (UTC).</returns>
    public List<(string ShowId, string ItemId, DateTime At)> WatchedThrough(string userId, DateTime since, string? showId, int limit)
    {
        using var c = Open();
        using var cmd = c.CreateCommand();
        // SQLite fills the other columns from the row MAX() picks.
        cmd.CommandText = $"""
            SELECT f.title_id, f.item_id, MAX(f.started_at), COALESCE(f.stopped_at, f.started_at) FROM plays f
            WHERE f.user_id = $user AND f.item_type = 'Episode' AND f.title_id <> f.item_id AND f.started_at >= $since
              {(showId is null ? string.Empty : "AND f.title_id = $show")}
              AND f.runtime_ticks > 0 AND (f.finished = 1 OR f.position_ticks * 5 >= f.runtime_ticks * 4)
              AND (SELECT COALESCE(SUM(w.watched_ms), 0) FROM plays w
                   WHERE w.user_id = f.user_id AND w.item_id = f.item_id AND w.started_at BETWEEN f.started_at - $sittings AND f.started_at
                  ) * 20000 >= f.runtime_ticks
            GROUP BY f.title_id ORDER BY 3 DESC LIMIT $limit
            """;
        Bind(cmd, "$user", userId);
        Bind(cmd, "$since", Ms(since < DateTime.UnixEpoch ? DateTime.UnixEpoch : since));
        Bind(cmd, "$show", showId);
        Bind(cmd, "$sittings", (long)Sittings.TotalMilliseconds);
        Bind(cmd, "$limit", limit);
        var list = new List<(string, string, DateTime)>();
        using var r = cmd.ExecuteReader();
        while (r.Read())
        {
            list.Add((r.GetString(0), r.GetString(1), FromMs(r.GetInt64(3))));
        }

        return list;
    }

    /// <summary>How long a user played an item (paused and skipped time apart) in plays from a few days before a time on.</summary>
    /// <param name="userId">User id.</param>
    /// <param name="itemId">Item id ("N").</param>
    /// <param name="at">The time (UTC): the item's last played date.</param>
    /// <returns>The playing time.</returns>
    public TimeSpan PlayedAround(string userId, string itemId, DateTime at)
    {
        using var c = Open();
        using var cmd = c.CreateCommand();
        cmd.CommandText = "SELECT COALESCE(SUM(watched_ms), 0) FROM plays WHERE user_id = $user AND item_id = $item AND started_at >= $from";
        Bind(cmd, "$user", userId);
        Bind(cmd, "$item", itemId);
        Bind(cmd, "$from", Ms((at < DateTime.UnixEpoch + Sittings ? DateTime.UnixEpoch + Sittings : at) - Sittings));
        return TimeSpan.FromMilliseconds(Convert.ToInt64(cmd.ExecuteScalar(), CultureInfo.InvariantCulture));
    }
}
