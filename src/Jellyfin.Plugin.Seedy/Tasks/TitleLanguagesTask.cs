using System;
using System.Collections.Generic;
using System.Threading;
using System.Threading.Tasks;
using Jellyfin.Plugin.Seedy.Services;
using MediaBrowser.Model.Tasks;

namespace Jellyfin.Plugin.Seedy.Tasks;

/// <summary>Looks up the library's titles in Seedy's other languages, so each person sees them in theirs.</summary>
public sealed class TitleLanguagesTask : IScheduledTask
{
    private readonly TitleLanguagesFetch _fetch;

    /// <summary>
    /// Initializes a new instance of the <see cref="TitleLanguagesTask"/> class.
    /// </summary>
    /// <param name="fetch">The lookup.</param>
    public TitleLanguagesTask(TitleLanguagesFetch fetch)
    {
        _fetch = fetch;
    }

    /// <inheritdoc />
    public string Name => "Seedy: titles in other languages";

    /// <inheritdoc />
    public string Key => "SeedyTitleLanguages";

    /// <inheritdoc />
    public string Description => "Gets the names and descriptions of movies, shows and episodes from TMDB in Seedy's other languages, so each profile sees them in its own. Only what's new or missing is looked up.";

    /// <inheritdoc />
    public string Category => "Seedy";

    /// <inheritdoc />
    public Task ExecuteAsync(IProgress<double> progress, CancellationToken cancellationToken) => _fetch.RunAsync(progress, cancellationToken);

    /// <inheritdoc />
    public IEnumerable<TaskTriggerInfo> GetDefaultTriggers()
    {
        yield return new TaskTriggerInfo { Type = TaskTriggerInfoType.StartupTrigger };
        yield return new TaskTriggerInfo { Type = TaskTriggerInfoType.DailyTrigger, TimeOfDayTicks = new TimeSpan(3, 30, 0).Ticks };
    }
}
