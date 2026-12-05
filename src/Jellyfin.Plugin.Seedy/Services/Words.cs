using System;
using System.Collections.Generic;
using System.Globalization;
using System.Linq;
using System.Text.Json;
using System.Text.RegularExpressions;

namespace Jellyfin.Plugin.Seedy.Services;

/// <summary>
/// The web app's words, for what the server writes to people itself (browser notifications). English is the key, as in
/// the web app's t(); French comes from its dictionaries (web/src/i18n/fr), which its build also writes to
/// i18n/fr.json next to the app (web/vite/words.ts).
/// </summary>
public static partial class Words
{
    private static readonly Lazy<Dictionary<string, string>> French = new(Load);

    /// <summary>Gets the language Seedy writes in for a stored preference ("fr-FR" → fr, anything else → en).</summary>
    /// <param name="lang">Preference.</param>
    /// <returns>en or fr.</returns>
    public static string Lang(string? lang) => lang?.StartsWith("fr", StringComparison.OrdinalIgnoreCase) == true ? "fr" : "en";

    /// <summary>Translates English text and fills its {placeholders}.</summary>
    /// <param name="lang">en or fr.</param>
    /// <param name="text">English text.</param>
    /// <param name="vars">Placeholder values.</param>
    /// <returns>The text in that language.</returns>
    public static string T(string lang, string text, params (string Key, object Value)[] vars)
    {
        var s = lang == "fr" && French.Value.TryGetValue(text, out var fr) ? fr : text;
        if (vars.Length == 0)
        {
            return s;
        }

        var map = vars.ToDictionary(v => v.Key, v => Convert.ToString(v.Value, CultureInfo.InvariantCulture) ?? string.Empty, StringComparer.Ordinal);
        return Placeholder().Replace(s, m => map.TryGetValue(m.Groups[1].Value, out var v) ? v : m.Value);
    }

    /// <summary>Plural forms, as the web app's tn(): French treats 0 and 1 as singular.</summary>
    /// <param name="lang">en or fr.</param>
    /// <param name="n">Count.</param>
    /// <param name="one">English singular ("{n} album").</param>
    /// <param name="other">English plural ("{n} albums").</param>
    /// <returns>The text in that language.</returns>
    public static string Tn(string lang, int n, string one, string other)
        => T(lang, n == 1 || (n == 0 && lang == "fr") ? one : other, ("n", n));

    private static Dictionary<string, string> Load()
    {
        using var stream = typeof(Words).Assembly.GetManifestResourceStream("Seedy.Web/i18n/fr.json");
        if (stream is null)
        {
            return new Dictionary<string, string>(StringComparer.Ordinal);
        }

        return JsonSerializer.Deserialize<Dictionary<string, string>>(stream) ?? new Dictionary<string, string>(StringComparer.Ordinal);
    }

    [GeneratedRegex(@"\{(\w+)\}")]
    private static partial Regex Placeholder();
}
