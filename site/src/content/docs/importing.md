---
title: Importing scripts
description: What Linewise can read, how the review works, and what to do when a page comes out wrong.
order: 2
---

## What you can import

Linewise imports **PDF** scripts: plays, musical librettos, junior editions and scanned photocopies. It reads PDFs that have a text layer directly, and reads scanned pages from the image with text recognition on your device.

It understands the usual script conventions: character names above or before their lines, stage directions in brackets or italics, act and scene headings, song titles and lyrics, group lines like *ALL* or *ENSEMBLE*, and lines printed side by side for characters speaking at once. Sheet-music pages are noticed and skipped.

Screenplays work too: scene headings like *INT. KITCHEN – DAY* become scenes, and names marked *(V.O.)* or *(CONT'D)* are the same character.

> Linewise never changes your file. The original stays with the script, and you can always see the page a line came from.

## Text and Fountain files

Linewise also imports **plain text** (`.txt`) and **Fountain** (`.fountain`) scripts.

- **Plain text**: a script typed out with each name above or before its line, the way it would be printed. A screenplay saved as text, with names indented above the dialogue, works as well.
- **Fountain**: the plain-text screenplay format many writing apps export. Fountain says exactly who speaks each line, so nothing is guessed. Its sections (`#` acts, `##` scenes, `###` songs) become headings, lyrics (`~`) are sung lines, and its notes and synopses become your notes.

Import them with **Import script**. Some file apps, Samsung's My Files among them, don't offer Linewise when you open a `.fountain` file, because they don't know the format.

Linewise sets a text script out as pages, so **Show on page** works as it does for a PDF. Text files are never out of order, so there's no **Page order** for them.

## The review

After an import, **Review** lists only what needs a decision:

- **New or unsure characters**: a name seen once may be a misread. **Keep** it, or **Merge into…** the right character, which fixes all its lines at once.
- **Unsure speakers**: Linewise shows its guess. Tap **Looks right**, or pick the speaker.
- **Text that could not be placed**: make it a line, a direction, or remove it.
- **Page order**: if the printed page numbers say the pages are out of order, or some are missing, Linewise proposes an order. You can accept it or drag pages into place under **Page order**.
- **Sheet music and pages without text**: listed so you know what was skipped.

**Accept all** takes every suggestion at once. Nothing is final: every line stays editable after the review.

## Scanned scripts

Scans take longer to read, and the result depends on the copy. Straight, sharp pages with good contrast read best. If some pages come out badly, **Show on page** opens the original page beside a line, so you can compare and fix it.

## Reading the script again

If Linewise gets better at a kind of page after an update, **Re-import** in the reader's menu reads the file again. Your edits are kept.

## A new version from your director

When revised pages come out, use **Import a new version…** from the script's menu and pick the new file. Linewise shows the changes (lines added, cut or reworded, and speakers changed), and you choose which to take. Your notes, highlights and progress stay with the lines that didn't change. See [Sharing and new versions](/docs/sharing).
