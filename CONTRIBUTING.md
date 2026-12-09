# Contributing to Linewise

Thanks for helping. Bug reports, import problems and small fixes are all welcome.

## Reporting a problem

- **Bugs and ideas**: [open an issue](https://github.com/Duke-Digital/linewise/issues/new/choose). Say which version
  (Settings → About) and which device you have.
- **A script that imported badly**: use the "Import problem" form. Please **don't attach the script**: most scripts
  are copyrighted. Describe how it is printed instead (where the character names sit, how directions look), or type
  out a few lines with the words changed.
- **Security problems**: see [SECURITY.md](SECURITY.md); don't open a public issue.

## Changing the code

Read [ARCHITECTURE.md](ARCHITECTURE.md) first: it says where things live. Then:

1. Build and test as in the README's [Building from source](README.md#building-from-source).
2. Keep a change to one thing, with tests. Most logic is in `shared/` and tested on the JVM; screens have screenshot
   tests (`shared/build/screenshots`), worth looking at if you change one.
3. Run `./gradlew :shared:jvmTest :androidApp:assembleDebug :androidApp:lintDebug` before opening a pull request.
   CI runs the same.

Some things the app promises its users, which a change must keep:

- **Nothing leaves the device.** No analytics, crash reporting, ads or accounts, and no new network code: the only
  connection is the optional voice download. `NetworkUseTest` checks this.
- **No permissions without need.** A new permission needs a reason in the pull request and a change to
  [the privacy policy](docs/PRIVACY.md).
- **Accessible.** Every control needs a label for screen readers; `AccessibilityAudit` checks the screens it covers.
- **Never lose the user's work.** Database changes are new migrations, never edits to shipped ones.

## Licence

By contributing, you agree that your contribution is licensed under the [Apache License 2.0](LICENSE), like the rest
of Linewise.
