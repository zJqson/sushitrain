# Queryable build branch

- Source: github.com/mazzzystar/Queryable, commit 19825faac5d1ea6da7a65fc4d6255ce785a09e2c (MIT licence, see LICENSE).
- Change to the upstream source (one): `Queryable/Queryable/View/ContentView.swift` has an "Update index" toolbar button, because on iOS 27 the green "Update index for new photos" text lies under the search form and cannot be tapped. Added: `.github/workflows/queryable-ipa.yml` and this file.
- The workflow builds an unsigned .ipa; the MobileCLIP models (Google Drive links in README.md) are added on the PC, not stored here.
- To follow upstream: replace everything except `.github/` and this file with the new upstream tree, re-add the toolbar button, commit, push.
- LINE ENDS: export the upstream tree with `git -c core.autocrlf=false -c core.eol=lf archive HEAD`. This PC's git converts to Windows line ends by default; a CRLF `merges.txt` is read as ONE line by the app, the word splitter then has no rules and every search returns unrelated photos (happened 2026-12-14).
