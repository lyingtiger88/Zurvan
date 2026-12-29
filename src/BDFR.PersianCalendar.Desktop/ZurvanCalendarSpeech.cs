using Windows.Media.Core;
using Windows.Media.Playback;
using Windows.Media.SpeechSynthesis;

namespace BDFR.PersianCalendar.Desktop;

/// <summary>
/// Calendar speech adapter. Uses an installed Persian Windows speech voice and
/// keeps playback local; it never sends calendar text to a remote service.
/// </summary>
internal sealed class ZurvanCalendarSpeech : IDisposable
{
    private readonly SpeechSynthesizer _synthesizer = new();
    private readonly MediaPlayer _player = new();
    private bool _disposed;

    public bool IsPersianVoiceAvailable =>
        SpeechSynthesizer.AllVoices.Any(v =>
            v.Language.StartsWith("fa", StringComparison.OrdinalIgnoreCase));

    public async Task SpeakAsync(string text)
    {
        if (_disposed || string.IsNullOrWhiteSpace(text)) return;
        var voice = SpeechSynthesizer.AllVoices
            .Where(v => v.Language.StartsWith("fa", StringComparison.OrdinalIgnoreCase))
            .OrderByDescending(v => v.Language.Equals("fa-IR", StringComparison.OrdinalIgnoreCase))
            .FirstOrDefault();
        if (voice is null)
            throw new InvalidOperationException("صدای فارسی در تنظیمات گفتار ویندوز نصب نیست.");

        _synthesizer.Voice = voice;
        _player.Pause();
        using var stream = await _synthesizer.SynthesizeTextToStreamAsync(text);
        _player.Source = MediaSource.CreateFromStream(stream, stream.ContentType);
        _player.Play();
    }

    public void Stop() => _player.Pause();

    public void Dispose()
    {
        if (_disposed) return;
        _disposed = true;
        _player.Dispose();
        _synthesizer.Dispose();
    }
}
