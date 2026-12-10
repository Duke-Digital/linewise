# Changelog

What changed in each release of Linewise, newest first. The release workflow publishes the section for a tag's
version as that release's notes (`tools/release/notes.sh`), and refuses to publish without one: add the section,
commit it, then tag. Headings are `## <version>`, optionally followed by a date.

## 1.0.1 (2026-12-09)

- Fixed: the "Importing" notification could stay after an import finished, if a rehearsal was open at the time.

## 1.0.0 (2026-12-09)

The first public release. Linewise reads your scene partners' lines aloud and listens for yours, and everything
stays on your device.

- **Import** PDF scripts, typed or scanned, plain text scripts and Fountain screenplays: plays, musicals and
  screenplays alike, with a review of anything it wasn't sure about.
- **Rehearse** by voice: partners speak in natural voices or your device's own, and Linewise moves on when it hears
  your line. Hints when you're stuck, weak-spot runs, hands-free commands, drive mode and Android Auto.
- **Share with the cast**, **show dates and reminders**, and **backup and restore**, as in 0.8.0.
- New since 0.9.0: About links to the full privacy policy, and the source code is public under the Apache License 2.0.

## 0.9.0 (2026-12-08)

- **Text and Fountain scripts**: import plain `.txt` scripts and Fountain screenplays. Fountain is read exactly,
  with its notes and synopses kept as your notes. A text script is set out as typed pages, so **Show on page** works.
  Typed plays work whether names sit before each line ("TOM: …", "TOM. …") or above it.
- **Screenplays**: scene headings become scenes, and cue extensions such as (V.O.) and (CONT'D) are understood,
  whether the screenplay is a PDF or a text file.

## 0.8.0

The first build published as a release. Linewise reads your scene partners' lines aloud and listens for yours.

- **Import** typed or scanned PDF scripts, plays and musicals alike, with a review of anything it wasn't sure about.
- **Rehearse** by voice: partners speak in natural voices or your device's own, and Linewise moves on when it hears
  your line. Hints when you're stuck, weak-spot runs, and hands-free commands.
- **Drive mode and Android Auto**, Bluetooth headphones, and the lock-screen controls.
- **Share with the cast**: send a script, voices and notes as a file; updates show what changed and you choose what
  to take.
- **Show dates, practice reminders and the calendar**: off-book and opening countdowns, a daily pace, and reminders
  that stay quiet once you've practised.
- **Backup and restore** to a single file, with or without the original PDFs.
- **Accessibility and layout**: TalkBack labels and states, larger text, high contrast, right-to-left layouts, and
  tablet layouts.
