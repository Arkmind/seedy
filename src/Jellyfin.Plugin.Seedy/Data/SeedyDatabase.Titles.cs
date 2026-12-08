using System;
using System.Collections.Generic;
using Microsoft.Data.Sqlite;

namespace Jellyfin.Plugin.Seedy.Data;

/// <summary>A title's name and description in another language than its library's, from TMDB.</summary>
/// <param name="ItemId">Item id ("N").</param>
/// <param name="Lang">Language ("en", "fr").</param>
/// <param name="Kind">Item kind (Movie, Series, Season, Episode, BoxSet).</param>
/// <param name="Name">Name, or null when TMDB has none in that language.</param>
/// <param name="Overview">Description, or null.</param>
/// <param name="Tagline">Tagline, or null.</param>
/// <param name="FetchedAt">When it was asked for (UTC).</param>
public sealed record TitleText(string ItemId, string Lang, string Kind, string? Name, string? Overview, string? Tagline, DateTime FetchedAt);

/// <summary>Titles in the other languages: Jellyfin keeps one language per library.</summary>
public sealed partial class SeedyDatabase
{
    private static void MigrateTitles(SqliteConnection c)
    {
        using var cmd = c.CreateCommand();
        cmd.CommandText = """
            CREATE TABLE IF NOT EXISTS title_texts (
                item_id TEXT NOT NULL,
                lang TEXT NOT NULL,
                kind TEXT NOT NULL,
                name TEXT,
                overview TEXT,
                tagline TEXT,
                fetched_at INTEGER NOT NULL,
                PRIMARY KEY (item_id, lang)
            );
            """;
        cmd.ExecuteNonQuery();
    }

    /// <summary>Gets every title text.</summary>
    /// <returns>Texts.</returns>
    public List<TitleText> TitleTexts()
    {
        using var c = Open();
        using var cmd = c.CreateCommand();
        cmd.CommandText = "SELECT item_id, lang, kind, name, overview, tagline, fetched_at FROM title_texts";
        return ReadAll(cmd, r => new TitleText(r.GetString(0), r.GetString(1), r.GetString(2), StrOrNull(r, 3), StrOrNull(r, 4), StrOrNull(r, 5), FromMs(r.GetInt64(6))));
    }

    /// <summary>Saves title texts, replacing earlier ones for the same item and language.</summary>
    /// <param name="texts">Texts.</param>
    public void SaveTitleTexts(IReadOnlyCollection<TitleText> texts)
    {
        if (texts.Count == 0)
        {
            return;
        }

        Write(c =>
        {
            using var tx = c.BeginTransaction();
            using var cmd = c.CreateCommand();
            cmd.Transaction = tx;
            cmd.CommandText = """
                INSERT INTO title_texts (item_id, lang, kind, name, overview, tagline, fetched_at) VALUES ($id, $lang, $kind, $name, $overview, $tagline, $at)
                ON CONFLICT (item_id, lang) DO UPDATE SET kind = excluded.kind, name = excluded.name, overview = excluded.overview,
                    tagline = excluded.tagline, fetched_at = excluded.fetched_at;
                """;
            foreach (var t in texts)
            {
                cmd.Parameters.Clear();
                Bind(cmd, "$id", t.ItemId);
                Bind(cmd, "$lang", t.Lang);
                Bind(cmd, "$kind", t.Kind);
                Bind(cmd, "$name", t.Name);
                Bind(cmd, "$overview", t.Overview);
                Bind(cmd, "$tagline", t.Tagline);
                Bind(cmd, "$at", Ms(t.FetchedAt));
                cmd.ExecuteNonQuery();
            }

            tx.Commit();
        });
    }

    /// <summary>Forgets title texts.</summary>
    /// <param name="keys">Item id ("N") and language; a null language forgets every language of the item.</param>
    public void DeleteTitleTexts(IReadOnlyCollection<(string ItemId, string? Lang)> keys)
    {
        if (keys.Count == 0)
        {
            return;
        }

        Write(c =>
        {
            using var tx = c.BeginTransaction();
            using var cmd = c.CreateCommand();
            cmd.Transaction = tx;
            cmd.CommandText = "DELETE FROM title_texts WHERE item_id = $id AND ($lang IS NULL OR lang = $lang)";
            foreach (var (id, lang) in keys)
            {
                cmd.Parameters.Clear();
                Bind(cmd, "$id", id);
                Bind(cmd, "$lang", lang);
                cmd.ExecuteNonQuery();
            }

            tx.Commit();
        });
    }
}
