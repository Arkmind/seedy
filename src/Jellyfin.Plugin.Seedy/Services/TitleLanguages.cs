using System;
using System.Collections.Concurrent;
using System.Collections.Generic;
using System.Globalization;
using System.Linq;
using System.Text;
using System.Text.RegularExpressions;
using System.Threading;
using Jellyfin.Plugin.Seedy.Data;

namespace Jellyfin.Plugin.Seedy.Services;

/// <summary>
/// Titles in each person's language. Jellyfin keeps one language per library (its metadata language), so Seedy keeps
/// the movies', shows', seasons', episodes' and collections' names and descriptions in its other languages (from TMDB,
/// see <see cref="TitleLanguagesFetch"/>). The apps say which language they show in the <see cref="Header"/> header;
/// <see cref="TitleLanguageFilter"/> swaps the text in what Jellyfin and Seedy answer them, and
/// <see cref="TitleSearchProvider"/> finds titles by their name in any of the languages.
/// </summary>
public sealed partial class TitleLanguages
{
    /// <summary>The header Seedy's apps send with the language they show ("en", "fr").</summary>
    public const string Header = "X-Seedy-Language";

    /// <summary>Gets Seedy's languages: the ones its apps can show.</summary>
    public static IReadOnlyList<string> Languages { get; } = ["en", "fr"];

    private static readonly AsyncLocal<string?> _current = new();

    private readonly SeedyDatabase _db;
    private readonly Lazy<ConcurrentDictionary<(Guid Id, string Lang), Entry>> _texts;

    /// <summary>
    /// Initializes a new instance of the <see cref="TitleLanguages"/> class.
    /// </summary>
    /// <param name="db">Database.</param>
    public TitleLanguages(SeedyDatabase db)
    {
        _db = db;
        _texts = new(Load, LazyThreadSafetyMode.ExecutionAndPublication);
    }

    /// <summary>Gets or sets the language the current request's app shows (from <see cref="Header"/>), or null.</summary>
    public static string? Current
    {
        get => _current.Value;
        set => _current.Value = value;
    }

    /// <summary>Gets the language to ask Seerr for: the app's, else English.</summary>
    public static string SeerrLanguage => Current ?? "en";

    private ConcurrentDictionary<(Guid Id, string Lang), Entry> Texts => _texts.Value;

    /// <summary>Reads a language from a header value or a stored metadata language ("fr", "fr-FR", "FR"…).</summary>
    /// <param name="value">Value.</param>
    /// <returns>One of <see cref="Languages"/>, or null.</returns>
    public static string? LanguageOf(string? value)
    {
        if (string.IsNullOrWhiteSpace(value) || value.Trim().Length < 2)
        {
            return null;
        }

        var code = value.Trim()[..2].ToLowerInvariant();
        return Languages.Contains(code) ? code : null;
    }

    /// <summary>The country TMDB is asked for with a language, for its regional variant (fr-FR, not fr-CA).</summary>
    /// <param name="lang">Language.</param>
    /// <returns>ISO 3166-1 code.</returns>
    public static string CountryOf(string lang) => lang == "fr" ? "FR" : "US";

    /// <summary>Gets an item's text in a language, when it differs from its library's.</summary>
    /// <param name="id">Item id.</param>
    /// <param name="lang">Language.</param>
    /// <returns>The text, or null.</returns>
    public TitleText? Get(Guid id, string lang) => Texts.TryGetValue((id, lang), out var e) ? e.Text : null;

    /// <summary>Gets an item's name in a language, when Seedy has one.</summary>
    /// <param name="id">Item id.</param>
    /// <param name="lang">Language.</param>
    /// <returns>Name, or null.</returns>
    public string? NameOf(Guid id, string lang) => Get(id, lang)?.Name is { Length: > 0 } n ? n : null;

    /// <summary>Gets every text Seedy keeps.</summary>
    /// <returns>Texts.</returns>
    public IReadOnlyList<TitleText> All() => Texts.Values.Select(e => e.Text).ToList();

    /// <summary>Gets whether Seedy keeps any text yet.</summary>
    public bool IsEmpty => Texts.IsEmpty;

    /// <summary>Saves texts.</summary>
    /// <param name="texts">Texts.</param>
    public void Save(IReadOnlyCollection<TitleText> texts)
    {
        _db.SaveTitleTexts(texts);
        foreach (var t in texts)
        {
            if (Guid.TryParse(t.ItemId, out var id))
            {
                Texts[(id, t.Lang)] = new Entry(t, Fold(t.Name));
            }
        }
    }

    /// <summary>Forgets texts.</summary>
    /// <param name="keys">Item and language; a null language forgets all of the item's.</param>
    public void Remove(IReadOnlyCollection<(Guid Id, string? Lang)> keys)
    {
        if (keys.Count == 0)
        {
            return;
        }

        _db.DeleteTitleTexts(keys.Select(k => (k.Id.ToString("N", CultureInfo.InvariantCulture), k.Lang)).ToList());
        foreach (var (id, lang) in keys)
        {
            foreach (var l in lang is null ? Languages : [lang])
            {
                Texts.TryRemove((id, l), out _);
            }
        }
    }

    /// <summary>Finds titles whose name in one of the languages matches a search, scored as Jellyfin scores its own
    /// matches (100 the whole name, 80 its start, 75 a word's start, 50 anywhere).</summary>
    /// <param name="term">What was typed.</param>
    /// <param name="kinds">Kinds to keep (empty = all).</param>
    /// <returns>Matching items, best score each.</returns>
    public Dictionary<Guid, (string Kind, float Score)> Search(string term, IReadOnlySet<string> kinds)
    {
        var q = Fold(term);
        var found = new Dictionary<Guid, (string Kind, float Score)>();
        if (q.Length == 0)
        {
            return found;
        }

        foreach (var ((id, _), e) in Texts)
        {
            if (e.Folded.Length == 0 || (kinds.Count > 0 && !kinds.Contains(e.Text.Kind)))
            {
                continue;
            }

            float score = e.Folded == q ? 100f
                : e.Folded.StartsWith(q, StringComparison.Ordinal) ? 80f
                : e.Folded.Contains(" " + q, StringComparison.Ordinal) ? 75f
                : e.Folded.Contains(q, StringComparison.Ordinal) ? 50f
                : 0f;
            if (score > 0 && (!found.TryGetValue(id, out var prev) || prev.Score < score))
            {
                found[id] = (e.Text.Kind, score);
            }
        }

        return found;
    }

    /// <summary>A season's generic name ("Season 2", "Saison 2", "Specials") in a language; null for a season with a
    /// name of its own.</summary>
    /// <param name="name">The name Jellyfin gave it.</param>
    /// <param name="lang">Language.</param>
    /// <returns>Name, or null.</returns>
    public static string? SeasonName(string? name, string lang)
    {
        if (string.IsNullOrWhiteSpace(name))
        {
            return null;
        }

        var m = GenericSeason().Match(name.Trim());
        if (m.Success)
        {
            var n = m.Groups[1].Value;
            return lang == "fr" ? "Saison " + n : "Season " + n;
        }

        return SpecialsSeason().IsMatch(name.Trim()) ? (lang == "fr" ? "Spéciaux" : "Specials") : null;
    }

    /// <summary>Gets whether an episode name is TMDB's stand-in for a missing translation ("Episode 4", "Épisode 4").</summary>
    /// <param name="name">Name.</param>
    /// <returns>True for a stand-in.</returns>
    public static bool IsStandInEpisodeName(string? name) => name is not null && StandInEpisode().IsMatch(name.Trim());

    /// <summary>Folds text for matching: no accents, lower case, words separated by single spaces.</summary>
    /// <param name="text">Text.</param>
    /// <returns>Folded text.</returns>
    public static string Fold(string? text)
    {
        if (string.IsNullOrWhiteSpace(text))
        {
            return string.Empty;
        }

        var sb = new StringBuilder(text.Length);
        var space = true;
        foreach (var ch in text.Normalize(NormalizationForm.FormD))
        {
            var cat = CharUnicodeInfo.GetUnicodeCategory(ch);
            if (cat == UnicodeCategory.NonSpacingMark)
            {
                continue;
            }

            if (char.IsLetterOrDigit(ch))
            {
                sb.Append(char.ToLowerInvariant(ch));
                space = false;
            }
            else if (!space)
            {
                sb.Append(' ');
                space = true;
            }
        }

        return sb.ToString().TrimEnd().Normalize(NormalizationForm.FormC);
    }

    private ConcurrentDictionary<(Guid Id, string Lang), Entry> Load()
    {
        var map = new ConcurrentDictionary<(Guid Id, string Lang), Entry>();
        foreach (var t in _db.TitleTexts())
        {
            if (Guid.TryParse(t.ItemId, out var id))
            {
                map[(id, t.Lang)] = new Entry(t, Fold(t.Name));
            }
        }

        return map;
    }

    [GeneratedRegex(@"^(?:Season|Saison|Staffel|Temporada|Stagione)\s+(\d+)$", RegexOptions.IgnoreCase | RegexOptions.CultureInvariant)]
    private static partial Regex GenericSeason();

    [GeneratedRegex(@"^(?:Specials|Spéciaux|Épisodes spéciaux)$", RegexOptions.IgnoreCase | RegexOptions.CultureInvariant)]
    private static partial Regex SpecialsSeason();

    [GeneratedRegex(@"^(?:Episode|Épisode|Episodio|Folge)\s*\d+$", RegexOptions.IgnoreCase | RegexOptions.CultureInvariant)]
    private static partial Regex StandInEpisode();

    private sealed record Entry(TitleText Text, string Folded);
}
