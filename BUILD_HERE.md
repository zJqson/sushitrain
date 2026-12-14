# LiveContainer, Jason's build

Branch `livecontainer`: LiveContainer 5c4900e1f20d802c043646f55c93c66dcd131db0 (AGPL-3.0, litehook a7e9f599 kept as
plain files) plus:

- a guest app's local notifications carry its name ("Name • Title"), on unless switched off per app;
- a per-app switch "Keep running in background" (silent sound while the app is in the background);
- `JasonTests/KeepTest`: a small guest app used to test both on a real iPhone.

Every push builds `LiveContainer-jason.ipa` and the two test apps as a pre-release `livecontainer-build-N`.
