@AGENTS.md

# For the maintainer

Follows the G2806 standard in `..\CLAUDE.md` (Android section), except for the design: "Halo" instead of Material 3, as the owner asked. What anybody needs to know goes in `AGENTS.md`; only what concerns the owner stays here.

Status (2026-12-27): 0.9.0, a menu by sections for any ring, names always in sight on the dock, and quiet automatic syncs. The owner says that the R08 works well with 0.8.0. The owner has an Oura Ring 5, connected with an Open Ring key, and an R08 of the QRing family (firmware 3.10.39). Public at `Gabrieli2806/GRing-Android` since 2026-12-25, to take pull requests for more rings; not Google Play.

## Pending

- With the Oura Ring, by the owner: a night of data, measurements on and off, oxygen by hand (nobody knows whether a Ring 5 answers when awake), live pulse to GPulse (tried only with a simulated PC). Then pairing from zero and reset.
- With the R08, by the owner: whether a night's sleep comes, each measurement by hand, what each touch mode does, photos with a shake, find.
- By the owner, tried so far only in the emulator with simulated movement: photos with a gesture, and scroll with the hand in Instagram, Shorts and TikTok. The Bluetooth mouse responds well, but it is not precise enough for small targets.
- Left out: cardiovascular age, and stress on an Oura Ring. There is no validated open formula.
- A release with a signed APK, when the owner asks.

Release signing reads `%USERPROFILE%\.gabrieli2806\signing\keystore.properties`. GPulse's contract is `docs/PROTOCOL.md` in `..\GPulse-WinUI-Android`; a change there may need one in `pc/GPulse.kt`.
