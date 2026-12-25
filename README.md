# GRing

An Android app for smart rings that does not need the maker's app, an account or a subscription. It works with the Oura Ring and with the rings of the QRing app: Colmi R02 to R12 and the many brands that sell the same ones. Its design is its own: your day drawn as a ring.

**State: 0.8.0, an early version. It syncs with a real Oura Ring 5; pairing one from zero and reset have not been tried yet. The QRing side is new and has been tried only with a simulated ring.**

Created by Gabrieli2806 · [g2806.net/apps](https://g2806.net/apps) · [Discord](https://discord.gg/s5w2HEGvdX)

## What works now

- Finds the rings nearby and shows what each one can do. One of each kind can be set up, and you switch between them.
- QRing rings: pulse, sleep and stages, HRV, oxygen, temperature, stress and counted steps, as far as the ring has them; measuring each one now; touch control for music, short videos, camera and reading; photos with a shake; and its light, to find it. No key and no account.
- Oura Ring over Bluetooth: use the key you already have or pair from zero, sync, choose measurements, live pulse with HRV and breathing, factory reset with confirmation. Oxygen on request is experimental: it is not known whether the ring answers.
- Experimental: the ring as a Bluetooth mouse for a PC, and as the shutter of the phone's own camera (needs the accessibility permission, used only for that).
- Sync in the background, and a home screen widget with the three values you choose.
- Your live pulse on Windows, with GPulse on the same network.
- Health Connect: GRing writes your data there, for the types you allow.
- Export of your data as CSV or as the raw database.
- An experimental pattern of your nights that can suggest using a cuff. Off by default; it needs about 30 nights.
- Today, Sleep, Heart, Activity and Trends, with charts you can drag a finger along.
- Your own cuff readings, kept on the phone, with advice when they are high.
- Settings: theme, main color (eight presets or your own), units, vibration, step goal.
- Phones, tablets and foldables: two panes beside the hinge, and a table mode when half folded.
- English and Spanish, whatever the phone's language is.

## Good to know

- On a QRing, the numbers are the ring's own. GRing does not show the blood pressure and blood sugar that these rings claim to measure: they have no sensor for it.
- On an Oura Ring, steps, sleep stages, calories and VO₂ max are GRing's own estimates. They will differ from the maker's app.
- The reset command is known to work on Ring 4. On Ring 5 it is not tested. After a reset, the maker's app must pair the ring again.
- GRing never updates the ring's firmware.
- Close any other app that uses the ring: it accepts one connection at a time.
- Your data and the ring's key stay on your phone. The app has no servers. It only uses the network to send readings to GPulse on your own PC, when you ask for it.

## Not a medical device

GRing does not measure blood pressure and does not diagnose anything. No alert does not mean that your pressure is normal. Use a cuff and ask a doctor.

GRing is not affiliated with Oura, Colmi or QRing.

## Add your ring

GRing wants to support as many rings as possible. If yours does not work yet, open an issue with its model and firmware, or send a pull request: [`AGENTS.md`](AGENTS.md) explains how the drivers work, how to add one and how to test it without the ring.

## Build

JDK 17 or newer, the Android SDK and NDK, and Rust with the targets `aarch64-linux-android` and `x86_64-linux-android`. First `core/build-android.sh`, then `./gradlew :app:assembleDebug` · tests: `./gradlew :shared:test :app:testDebugUnitTest`

License: MIT. See `THIRD-PARTY-NOTICES.md`.
