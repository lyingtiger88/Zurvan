# Zurvan Android

Status: **active implementation**.

The Android client uses Kotlin + Jetpack Compose + Material 3 and is tracked against `platform/feature-parity.json`.

## Implemented modules

- Real Persian month calendar with Gregorian and Hijri equivalents
- Configurable first / second / third calendar priority
- Jump to date with separate year / month / day fields
- Three-calendar date converter
- Day details
- Public/private daily notes
- Events and tasks with local persistence
- Personal annual occasions
- Reminders with repeat count / repeat interval
- Native Android notifications with private-content redaction
- Adaptive navigation:
  - phones: bottom navigation
  - tablets / wide screens: side Navigation Rail
- Configurable Navigation Rail side
- Configurable corner radius
- Zurvan Desk account UI
- Zurvan Desk sign-up / login / logout
- 24-word recovery phrase flow
- Client-side encrypted file upload / download / rename / delete
- Android Keystore-protected local secrets
- Companion protocol UI and cryptographic foundation

## Zurvan Desk UX rule

The Android user does **not** configure S3, Arvan Object Storage, buckets, regions, access keys, or secret keys.

The app only exposes:

- Create account
- Sign in
- Sign out
- Recovery phrase entry when needed
- My files
- Upload
- Download
- Rename
- Delete
- Refresh

The Android client talks to the Zurvan Desk Account API. The API owns the Arvan Object Storage credentials and stores only client-encrypted payloads.

## Development API

Debug builds default to:

```text
http://10.0.2.2:5088
```

This is only for the Android emulator talking to a locally running Zurvan Desk API.

For a deployed build, pass:

```text
-PZURVAN_DESK_API_BASE_URL=https://your-desk-api.example
```

The endpoint is compiled into BuildConfig and is never shown in the normal user UI.

## Remaining parity gaps

The Android client still has some explicit parity gaps tracked in `platform/feature-parity.json`, including:

- occasion picture mapping/rendering
- Season Carousel / Elena seasonal backgrounds
- live LAN Companion transport
- automatic cross-device sync execution

These are not silently marked complete.


## Offline voice commands

The calendar home screen exposes a floating microphone action. The voice assistant uses the Persian TinyASR model and the TinyASR native Rust engine locally on the device. It accepts commands beginning with **واقعه**, **مناسبت**, or **یادداشت**; event commands require an explicit time, occasion commands require a Persian month/day, and daily notes append to an existing note instead of replacing it. The recognized command is previewed before the user confirms the write.

The Android build downloads the pinned TinyASR Persian model and Silero VAD assets, then builds the JNI runtime for the supported Android ABIs. Microphone permission is requested only when the assistant is used. See [TinyASR notices](TINYASR-NOTICES.md) for attribution and licensing.


## App-wide Persian voice assistant

The calendar microphone opens the TinyASR assistant. After transcription, a command router classifies the request and extracts its date/time and content. Mutating requests (new event, occasion, or note) show a review summary and wait for confirmation. Read/navigation requests run directly and show their result in the assistant.

Supported command families include:
- Create an event with an explicit time, a personal annual occasion, or a daily note.
- Find/show or read aloud official and personal occasions for a Persian date.
- Navigate to a specific Persian calendar day and open its day detail.
- Show or read aloud public notes and unacknowledged public reminders. Private notes and private reminders are excluded from voice results.
- Open app sections and Settings subsections (accessibility/voice, appearance, language).

Examples: “مناسبت‌های روز ده دی را پیدا کن”، “برو به روز ۲۰ آبان”، “یادداشت‌های امروز را بخوان”، “برو تنظیمات صدا”.
