using System;
using System.Collections;
using System.Collections.Concurrent;
using System.Collections.Generic;
using System.Linq;
using System.Reflection;
using System.Threading.Tasks;
using Jellyfin.Data.Enums;
using MediaBrowser.Model.Dto;
using MediaBrowser.Model.Querying;
using MediaBrowser.Model.Session;
using Microsoft.AspNetCore.Http;
using Microsoft.AspNetCore.Mvc;
using Microsoft.AspNetCore.Mvc.Filters;

namespace Jellyfin.Plugin.Seedy.Services;

/// <summary>A Seedy answer that carries titles' names as text (the play log's, a row's "Because you watched …").</summary>
public interface IHasTitleNames
{
    /// <summary>Puts the names in the app's language.</summary>
    /// <param name="nameOf">An item's name in that language, or null to keep the one there.</param>
    void UseNames(Func<Guid, string?> nameOf);
}

/// <summary>
/// Shows titles in the language of the app asking (see <see cref="TitleLanguages"/>): swaps the names, descriptions
/// and taglines in the items Jellyfin and Seedy answer with, for the requests that carry the
/// <see cref="TitleLanguages.Header"/> header. Other apps get the library's text as before. Also tells Seerr calls
/// which language to ask for.
/// </summary>
public sealed class TitleLanguageFilter : IAsyncActionFilter, IAsyncResultFilter
{
    private static readonly Assembly Seedy = typeof(TitleLanguageFilter).Assembly;
    private static readonly ConcurrentDictionary<Type, PropertyInfo[]> Walkable = new();

    private readonly TitleLanguages _texts;

    /// <summary>
    /// Initializes a new instance of the <see cref="TitleLanguageFilter"/> class.
    /// </summary>
    /// <param name="texts">Title texts.</param>
    public TitleLanguageFilter(TitleLanguages texts)
    {
        _texts = texts;
    }

    /// <inheritdoc />
    public Task OnActionExecutionAsync(ActionExecutingContext context, ActionExecutionDelegate next)
    {
        TitleLanguages.Current = TitleLanguages.LanguageOf(context.HttpContext.Request.Headers[TitleLanguages.Header]);
        return next();
    }

    /// <inheritdoc />
    public Task OnResultExecutionAsync(ResultExecutingContext context, ResultExecutionDelegate next)
    {
        var headers = context.HttpContext.Request.Headers;
        if (headers.ContainsKey(TitleLanguages.Header))
        {
            context.HttpContext.Response.Headers.Append("Vary", TitleLanguages.Header);
            if (context.Result is ObjectResult { Value: { } value } && TitleLanguages.LanguageOf(headers[TitleLanguages.Header]) is { } lang)
            {
                Walk(value, lang, 0);
            }
        }

        return next();
    }

    private void Walk(object? value, string lang, int depth)
    {
        switch (value)
        {
            case null or string:
                return;
            case BaseItemDto dto:
                Translate(dto, lang);
                return;
            case QueryResult<BaseItemDto> page:
                foreach (var d in page.Items)
                {
                    Translate(d, lang);
                }

                return;
            case SessionInfoDto session:
                if (session.NowPlayingItem is { } playing)
                {
                    Translate(playing, lang);
                }

                return;
        }

        if (depth > 6 || value.GetType().IsValueType)
        {
            return;
        }

        if (value is IHasTitleNames names)
        {
            names.UseNames(id => _texts.NameOf(id, lang));
        }

        if (value is IEnumerable list and not IDictionary)
        {
            foreach (var x in list)
            {
                Walk(x, lang, depth + 1);
            }

            return;
        }

        // Seedy's own answers: the items and names they hold.
        var type = value.GetType();
        if (type.Assembly != Seedy)
        {
            return;
        }

        foreach (var p in Walkable.GetOrAdd(type, PropertiesToWalk))
        {
            Walk(p.GetValue(value), lang, depth + 1);
        }
    }

    private static PropertyInfo[] PropertiesToWalk(Type type) => type.GetProperties(BindingFlags.Public | BindingFlags.Instance)
        .Where(p => p.CanRead && p.GetIndexParameters().Length == 0 && !p.PropertyType.IsValueType && p.PropertyType != typeof(string)
            && !typeof(IDictionary).IsAssignableFrom(p.PropertyType))
        .ToArray();

    private void Translate(BaseItemDto dto, string lang)
    {
        var text = _texts.Get(dto.Id, lang);
        if (text?.Name is { Length: > 0 } name)
        {
            dto.Name = name;
        }
        else if (dto.Type == BaseItemKind.Season && TitleLanguages.SeasonName(dto.Name, lang) is { } season)
        {
            dto.Name = season;
        }

        if (text?.Overview is { Length: > 0 } overview && dto.Overview is not null)
        {
            dto.Overview = overview;
        }

        if (text?.Tagline is { Length: > 0 } tagline && dto.Taglines is { Length: > 0 })
        {
            dto.Taglines = [tagline];
        }

        if (dto.SeriesName is not null && dto.SeriesId is { } seriesId && _texts.NameOf(seriesId, lang) is { } series)
        {
            dto.SeriesName = series;
        }

        if (dto.SeasonName is not null)
        {
            dto.SeasonName = (dto.SeasonId is { } seasonId ? _texts.NameOf(seasonId, lang) : null)
                ?? TitleLanguages.SeasonName(dto.SeasonName, lang)
                ?? dto.SeasonName;
        }
    }
}
