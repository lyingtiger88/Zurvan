namespace BDFR.PersianCalendar.Desktop;

public sealed partial class MainWindow
{
    private ZurvanCalendarSpeech? _calendarSpeech;
    private void BuildSettingsSpeech()
    {
        var group = SettingsGroup(
            "خواندن صوتی تقویم",
            "خواندن اطلاعات روز انتخاب‌شده با صدای فارسی نصب‌شده در ویندوز",
            "\uE8D2",
            "#FF288AF4");

        group.Children.Add(SettingsOptionRow(
            "خواندن خودکار روز انتخاب‌شده",
            "با انتخاب هر روز، تاریخ، مناسبت‌ها، رویدادها، کارها و یادداشت همان روز خوانده می‌شود.",
            SettingsToggle(_settings.CalendarSpeechEnabled, enabled =>
            {
                _settings.CalendarSpeechEnabled = enabled;
                _settingsService.Save(_settings);
                if (!enabled) _calendarSpeech?.Stop();
                StatusText.Text = enabled
                    ? "خواندن صوتی تقویم فعال شد."
                    : "خواندن صوتی تقویم غیرفعال شد.";
            }),
            "\\uE8D2"));

        group.Children.Add(SettingsHint(
            "این نسخه از صدای فارسی نصب‌شده روی ویندوز استفاده می‌کند. برای خواندن آفلاین، صدای فارسی باید در تنظیمات Windows نصب شده باشد. موتور عصبی Tiny-Ava هنوز در این نسخه به Windows متصل نشده است."));

        AddSettingsAction(
            group,
            "آزمایش صدای فارسی",
            "خواندن یک جمله نمونه با صدای نصب‌شده",
            "آزمایش",
            async () =>
            {
                try
                {
                    _calendarSpeech ??= new ZurvanCalendarSpeech();
                    await _calendarSpeech.SpeakAsync("سلام. زروان آماده خواندن اطلاعات تقویم است.");
                    StatusText.Text = "آزمایش گفتار شروع شد.";
                }
                catch (Exception ex)
                {
                    StatusText.Text = ex.Message;
                }
            },
            "\\uE8D2");

        _settingsContent!.Children.Add(SettingsCard(group));
    }
}
