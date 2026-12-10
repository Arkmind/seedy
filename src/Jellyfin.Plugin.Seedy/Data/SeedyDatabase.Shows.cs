using System;
using System.Collections.Generic;

namespace Jellyfin.Plugin.Seedy.Data;

/// <summary>Where a profile is in its shows, from the play log (Next up's shows being watched again).</summary>
public sealed partial class SeedyDatabase
{
    // No episode runs this long, even with a pause: a play that started earlier didn't end at the time looked for.
    private static readonly TimeSpan LongestPlay = TimeSpan.FromHours(6);

    /// <summary>Shows a user played an episode of since a date, the one played last first.</summary>
    /// <param name="userId">User id.</param>
    /// <param name="since">Start of the period (UTC).</param>
    /// <param name="limit">How many shows.</param>
    /// <returns>Series ids ("N").</returns>
    public List<string> RecentShows(string userId, DateTime since, int limit)
    {
        using var c = Open();
        using var cmd = c.CreateCommand();
        cmd.CommandText = """
            SELECT title_id FROM plays
            WHERE user_id = $user AND item_type = 'Episode' AND started_at >= $since AND title_id <> item_id
            GROUP BY title_id ORDER BY MAX(started_at) DESC LIMIT $limit
            """;
        Bind(cmd, "$user", userId);
        Bind(cmd, "$since", Ms(since < DateTime.UnixEpoch ? DateTime.UnixEpoch : since));
        Bind(cmd, "$limit", limit);
        var list = new List<string>();
        using var r = cmd.ExecuteReader();
        while (r.Read())
        {
            list.Add(r.GetString(0));
        }

        return list;
    }

    /// <summary>
    /// Whether a user watched an item (to the end, or past its middle) in a play that ended at a time, Jellyfin's last
    /// played date for it: a play that started in the hours before. Marking a title watched sets that date with no play
    /// behind it, and opening an episode for a moment doesn't count.
    /// </summary>
    /// <param name="userId">User id.</param>
    /// <param name="itemId">Item id ("N").</param>
    /// <param name="at">The time (UTC).</param>
    /// <returns>Whether such a play is in the log.</returns>
    public bool WatchedAt(string userId, string itemId, DateTime at)
    {
        using var c = Open();
        using var cmd = c.CreateCommand();
        cmd.CommandText = """
            SELECT 1 FROM plays
            WHERE user_id = $user AND item_id = $item AND started_at BETWEEN $from AND $to
              AND (finished = 1 OR (runtime_ticks > 0 AND position_ticks * 2 >= runtime_ticks))
            LIMIT 1
            """;
        Bind(cmd, "$user", userId);
        Bind(cmd, "$item", itemId);
        Bind(cmd, "$from", Ms(at - LongestPlay));
        Bind(cmd, "$to", Ms(at + TimeSpan.FromMinutes(1)));
        return cmd.ExecuteScalar() is not null;
    }
}
