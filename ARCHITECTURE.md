# Architecture

A map of the code for anyone about to change it. Linewise is a Kotlin Multiplatform project: nearly everything,
screens included, is shared Kotlin with Compose Multiplatform, and the Android app supplies the parts only Android
can do. There is no server-side code in the app, and no network code beyond the optional voice download.

## Modules

| Module | What it is |
| --- | --- |
| `shared/` | The app: data model, importer, database, rehearsal engine, voices, speech matching, and every screen. Targets Android and the JVM (the JVM target runs the unit and screenshot tests) |
| `androidApp/` | The Android application: activities, foreground services, and the platform pieces `shared` asks for through interfaces |
| `tools/harness/` | A JVM command-line tool that runs the importer over a corpus of test scripts kept outside the repository |
| `site/` | The website (Astro). Its docs and FAQ are also bundled into the app as Help |

## How a script gets in

Everything starts as **word boxes**: each word with its position on its page (`importer/WordBoxes.kt`).

- **PDFs with a text layer** are read on the device (`AndroidPdfWords`).
- **Scanned PDFs** are read with ML Kit's on-device OCR (`AndroidOcr`). Page types (text, score, picture) are decided
  first so music pages are not misread as dialogue (`PageTypes`, `ScoreSystems`).
- **Text and Fountain files** are laid out as typed pages first (`TextLayout`, `Fountain`, `AndroidTextPdf`), so they
  go through the same pipeline and can be shown "on the page" like a PDF.

`ScriptImporter` then turns word boxes into a structured script, in stages:

1. **Lines and page furniture**: words become printed lines (`WordBuilder`, `Layout`), running headers, footers and
   page numbers are set aside (`Furniture`), and the file's page order is checked against the printed numbers
   (`PageOrder`).
2. **Cues**: the way this script marks who speaks is learned from the script itself (indent, case, punctuation,
   "NAME." or "NAME:"), then each line is classed as speech, direction or heading (`Cues`, `Screenplay`,
   `SongHeadings`).
3. **Cast**: cue names are matched to characters, including groups and lists such as "ALL" or "TOM AND JERRY"
   (`Cast`, `OnStage`).
4. **Side-by-side lanes**: lines printed in columns to be said at once are kept as parallel lanes (`Lanes`).
5. **Review**: anything the importer is unsure about goes on a review list for the user instead of being guessed
   silently (`ImportResult`).

Re-importing a new version of a script keeps the user's work by matching old items to new ones (`Reimport`).

## The model and the database

- `model/` holds the script as data: items (lines, directions, headings), characters, groups, sections. IDs are
  unique within a script, so a shared copy keeps them.
- The database is SQLDelight (`shared/src/commonMain/sqldelight`). Numbered `.sqm` files are migrations, applied in
  order; never edit one that has shipped.
- `data/` has the repositories the screens use. Every edit goes through `edit/Editor`, which works as pure functions
  from a document to an edit, so undo and redo are exact and the history survives a restart.

## Rehearsal

`rehearsal/RehearsalEngine` runs a scene. It speaks the other characters' lines, then waits on the user's:

- **Speaking** goes through a `Voice`: the device's text-to-speech, or the natural voices, a neural model run on the
  device with sherpa-onnx (`AndroidNaturalVoice`). Lines are generated ahead and cached per script (`voices/`).
- **Listening** uses an on-device speech model (`AndroidSpeechListener`). `speech/LineMatcher` decides when the line
  has been said well enough to move on; without a microphone, a timer takes over.
- **Progress** for each attempt is stored for the knowledge tracker (`knowledge/`).

On Android the engine runs inside `RehearsalService`, a media session, so it keeps going with the screen off and can
be driven from headphones, Android Auto and the lock screen.

## Sharing and backup

A **package** (`share/`) carries a script to another user without its PDF: the structure, cast and, optionally, notes
and voices. The receiver can compare it with their own copy and take changes one by one (`ui/changes`). A **backup**
(`data/Backup`) is the whole library in one file, for moving to a new phone.

## Network

The app's only network code is `voices/VoiceModel`, which downloads the natural-voice model, on request, from an
allow-listed HTTPS host, and checks every file's hash. `NetworkUseTest` fails if any other code opens a connection,
and the build fails if ML Kit's usage logging comes back with a dependency update.

## Tests

- `./gradlew :shared:jvmTest` runs the unit tests and the screenshot tests. Screenshots are written to
  `shared/build/screenshots` and are worth looking at after changing a screen.
- `AccessibilityAudit` checks that every control has a name and state for screen readers.
- The import harness (`tools/harness`) scores the importer against hand-labelled scripts. The scripts are copyrighted,
  so they, their labels and the tests that use them stay outside the repository; with `LINEWISE_FIXTURES` unset,
  `:tools:harness:test` has nothing to run.

## Version numbers

The version code is 1000 plus the number of commits, so every build is newer than the last. A build at a tag `vX.Y.Z`
is version X.Y.Z; any other build carries the latest tag's version, and debug builds add the commit. Releases are
built by `.github/workflows/release.yml` from a tag, with notes from `CHANGELOG.md`.
