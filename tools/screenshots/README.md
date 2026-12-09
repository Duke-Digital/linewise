# Screenshots

The README, the website (`site/public/screenshots/`) and the store listings
(`fastlane/metadata/android/en-US/images/phoneScreenshots/`) share one set of phone captures. They must never show a
copyrighted script, so they use public-domain texts only.

## What is in them

| Shot | Screen | Script |
| --- | --- | --- |
| 1 library | Library: Pirates pinned, with a cover picture and an off-book date 13 days out | Pirates, Twelfth Night, Earnest |
| 2 reader | Reader at the Pirate King's entrance, FREDERIC as your role, your lines shown | Pirates |
| 3 rehearse | Rehearsal stopped on FREDERIC's first line, hidden as first letters | Pirates |
| 4 drive | Drive mode opened from that rehearsal | Pirates |
| 5 cast | Cast and voices, with KING and RUTH highlighted | Pirates |

Each is taken in light and dark with the accent set to **Curtain red** and **Use wallpaper colors** off. The store
copies are the light set at full size (1080 × 2340); the site and README use both sets at 540 × 1170.

## Sources

- *The Pirates of Penzance*: Project Gutenberg ebook 808 (*The Complete Plays of Gilbert and Sullivan*), the Pirates
  section only, converted to Fountain with `to_fountain.py`. The Gutenberg text sets each speech as `NAME: text` with
  wrapped lines indented under the text, which the plain-text importer splits into one speech per line (a known
  importer issue); Fountain imports it as written.
- *The Importance of Being Earnest*: Gutenberg ebook 844, from "FIRST ACT" to the end, with the act headings changed
  to "ACT I", "ACT II" and "ACT III".
- *Twelfth Night*: Gutenberg ebook 1526, from "ACT I." to the end.
- Cover picture: *Pirates of Penzance* poster, A.S. Seer, New York, 1880 (Library of Congress, public domain), from
  Wikimedia Commons: `File:Pirates of Penzance (A.S. Seer, 1880).jpg`. Cropped on the phone to the faces.

## Taking them

1. Import the three scripts into the debug app ("Linewise Dev"), so the user's own app is untouched. Archive any other
   scripts for the library shot, and put everything back afterwards.
2. Clear each script's review queue. In Pirates, the opening chorus lines guessed as SAMUEL or "?" go to PIRATES.
3. Choose FREDERIC as your role; set Show dates → Off book; pin Pirates; choose the poster as its picture.
4. For each of light and dark (Settings → Appearance), capture with `adb exec-out screencap -p`. Reading options →
   Your lines: Shown for the reader; Rehearsal settings → Hide your lines: First letters for the rehearsal; step
   forward with Next line rather than Play.
5. Clean each capture: `python3 clean_capture.py in.png out.png` paints out the status bar and Samsung's edge-panel
   handle (Samsung phones ignore the system UI demo mode). It needs Pillow.

## Feature graphic

`fastlane/metadata/android/en-US/images/featureGraphic.png` (1024×500) is drawn from `feature-graphic.html`, with the
light rehearsal screenshot. After `npm ci` in `site/`, render it with headless Chrome or Chromium:

```sh
chrome --headless --hide-scrollbars --force-device-scale-factor=1 --allow-file-access-from-files \
  --window-size=1024,500 --virtual-time-budget=3000 \
  --screenshot=fastlane/metadata/android/en-US/images/featureGraphic.png \
  "file://$PWD/tools/screenshots/feature-graphic.html"
```

The store icon (`images/icon.png`, 512×512) is the launcher icon's shapes on a full square: the stores round it.
