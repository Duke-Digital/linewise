<div align="center">

<img src="site/public/favicon.svg" width="96" alt="">

# Linewise

**Run lines with a scene partner who's always free.**

Linewise reads the other parts aloud and listens for yours. Import your script, pick your role, and run your scenes
on the bus, in the car, or the night before you're off book. Free, with no ads and no account. Your script stays on
your device.

<!-- Store badges: Google Play is not listed yet; its link is the listing's future address. Remove the "coming soon"
     line below once it is live. Obtainium installs and updates from this repository's releases. An App Store badge
     comes with the iOS build. -->
<a href="https://play.google.com/store/apps/details?id=tech.dukedigital.linewise"><img src="docs/images/badges/play.png" height="80" alt="Get it on Google Play"></a>
<a href="https://github.com/Duke-Digital/linewise/releases/latest"><img src="docs/images/badges/github.png" height="80" alt="Get it on GitHub"></a>
<a href="https://apps.obtainium.imranr.dev/redirect?r=obtainium://add/https://github.com/Duke-Digital/linewise"><img src="docs/images/badges/obtainium.png" height="80" alt="Get it on Obtainium"></a>

<sub>Google Play listing coming soon. Until then, install the APK from the latest GitHub release, or add Linewise to
Obtainium to get updates automatically.</sub>

[Website](https://linewise.dukedigital.tech) · [Docs](https://linewise.dukedigital.tech/docs) ·
[FAQ](https://linewise.dukedigital.tech/faq) · [Privacy](https://linewise.dukedigital.tech/privacy) ·
[Changelog](CHANGELOG.md)

</div>

<!-- Screenshots: real captures from a phone (public-domain scripts; see tools/screenshots/README.md). GitHub shows
     the dark set to readers using a dark theme. The store copies are in fastlane/metadata/android/en-US/images. -->
<table>
<tr>
<td align="center" width="20%"><picture><source media="(prefers-color-scheme: dark)" srcset="site/public/screenshots/library-dark.png"><img src="site/public/screenshots/library-light.png" width="180" alt="The library, with a cover picture and an off-book countdown"></picture><br><sub>Your scripts</sub></td>
<td align="center" width="20%"><picture><source media="(prefers-color-scheme: dark)" srcset="site/public/screenshots/reader-dark.png"><img src="site/public/screenshots/reader-light.png" width="180" alt="The reader, with Frederic’s lines marked as yours"></picture><br><sub>Your lines, highlighted</sub></td>
<td align="center" width="20%"><picture><source media="(prefers-color-scheme: dark)" srcset="site/public/screenshots/rehearse-dark.png"><img src="site/public/screenshots/rehearse-light.png" width="180" alt="A rehearsal, with your line hidden down to first letters"></picture><br><sub>Running lines</sub></td>
<td align="center" width="20%"><picture><source media="(prefers-color-scheme: dark)" srcset="site/public/screenshots/drive-dark.png"><img src="site/public/screenshots/drive-light.png" width="180" alt="Drive mode, with large buttons"></picture><br><sub>Drive mode</sub></td>
<td align="center" width="20%"><picture><source media="(prefers-color-scheme: dark)" srcset="site/public/screenshots/cast-dark.png"><img src="site/public/screenshots/cast-light.png" width="180" alt="The cast screen, with a colour for each character"></picture><br><sub>Cast and voices</sub></td>
</tr>
</table>

## Features

- **Reads the script you have.** Typed or scanned PDFs (even a photocopied libretto), plain text files and Fountain
  screenplays. Linewise finds the characters, cues, stage directions, songs and scenes, then shows you anything it
  wasn't sure about. Every line stays editable.
- **Listens for your lines.** Say your line and Linewise moves on when it hears it. A dropped "the" doesn't count
  against you. Speech recognition runs on your device, and your voice is never recorded.
- **Natural scene partners.** Ten natural-sounding voices (a one-time, optional 145 MB download), cast automatically
  so the characters in a scene sound different. You can teach them how to say the names in your show.
- **Drills that work.** Run the whole scene, hear only your cues, or hide your lines down to their first letters. Ask
  for a hint when you're stuck.
- **Knows what you know.** Every line you say is tracked, so you can see how well you know each scene and run just
  your weak spots.
- **Made for musicals.** Sung and spoken lines, ensemble and group lines, and lines sung side by side.
- **In the car, on a walk.** Keeps going with the screen off and works with Bluetooth headphones. There's a drive mode
  with large buttons, Android Auto, and voice commands ("line", "again", "skip") for when your hands are busy.
- **Shared with the cast.** Send your cleaned-up script to castmates as one file. When revised pages come out, you
  see exactly what changed and choose what to take.
- **Counts down to opening.** Off-book and opening-night countdowns, a daily pace, calendar events, and practice
  reminders that stay quiet on days you've already practised.
- **Yours to keep.** Back up everything to a single file and restore it on a new phone.
- **Accessible.** Works with TalkBack, at large font sizes and in high contrast, with layouts for tablets.

## Privacy

Linewise has no account, no analytics, no ads and no crash reporting. Importing, voices and speech recognition all
happen on your device. The only connection it makes is the optional natural-voice download from our own server, and
nothing about you is sent with it. Read the full [privacy policy](docs/PRIVACY.md).

## Requirements

Android 8.0 or later. The natural voices and listening through headphones work best on recent phones; on older ones,
Linewise can prepare a scene's lines ahead of time. An iPhone version may come later.

## Help and feedback

- The [docs](https://linewise.dukedigital.tech/docs) and [FAQ](https://linewise.dukedigital.tech/faq) are also built
  into the app, under **Settings → Help**.
- Found a bug or have an idea? [Open an issue](https://github.com/Duke-Digital/linewise/issues), or use the
  [contact form](https://linewise.dukedigital.tech/contact). If an import went wrong, describe what the script looks
  like rather than attaching it: most scripts are copyrighted.

## Building from source

Requires JDK 21 and the Android SDK (`local.properties` with `sdk.dir`, or `ANDROID_HOME`).

```sh
./gradlew :shared:jvmTest            # unit tests, plus screenshots in shared/build/screenshots
./gradlew :androidApp:assembleDebug  # androidApp/build/outputs/apk/debug/androidApp-debug.apk
./gradlew :androidApp:lintDebug
```

Install on a device with `adb install -r androidApp/build/outputs/apk/debug/androidApp-debug.apk`. A debug build is
named "Linewise Dev" and installs beside the released app.

Releases are built by GitHub Actions from a `v*` tag (`.github/workflows/release.yml`) and signed with a key that is
not in this repository.

### Project layout

| Path | Contents |
| --- | --- |
| `shared/` | Kotlin Multiplatform code: import pipeline, data model, database, theme and screens. Android and JVM targets |
| `androidApp/` | Android application entry point |
| `tools/harness/` | JVM import harness: runs the importer over a local corpus of test scripts and checks the results |
| `tools/capture/` | Saves a device's OCR of a scanned test script, for the harness |
| `tools/screenshots/` | How the store and website screenshots are made |
| `tools/icons/` | Fetches Material Symbols as vector resources |
| `site/` | The website (Astro): landing page, docs and FAQ (also bundled into the app as Help), privacy policy from `docs/PRIVACY.md`, contact form |
| `docs/` | The [privacy policy](docs/PRIVACY.md) and README images |

See [ARCHITECTURE.md](ARCHITECTURE.md) for how the code fits together.

### Test scripts

Test scripts are copyrighted and are never committed. Keep them outside the repository and point the harness at them
with `LINEWISE_FIXTURES`. That folder holds the scripts, a catalogue of them (`fixtures.json`), their expected results
(`expected/`) and the tests that check them (`tests/`, run by `./gradlew :tools:harness:test` when it is set).

## Contributing

Bug reports, import problems and fixes are welcome: see [CONTRIBUTING.md](CONTRIBUTING.md). Report security problems
privately, as in [SECURITY.md](SECURITY.md).

## License

Linewise is open source under the Apache License 2.0. See [LICENSE](LICENSE) and [NOTICE](NOTICE). Third-party
licences are listed in the app under **About**.

Google Play and the Google Play logo are trademarks of Google LLC.
