# GRing

For anyone who changes this repository, and for their coding agents. `README.md` says what the app does.

GRing is an Android app (Kotlin, Jetpack Compose) that uses smart rings without the maker's app, an account or a subscription. **The aim is to support as many rings as possible.** Pull requests that add a ring, or make one work better, are welcome.

| Ring | Driver | Tried on |
|---|---|---|
| Oura Ring | `OuraRing` | A real Ring 5: sync, live pulse, Health Connect. Not yet: pairing from zero, reset |
| QRing family (Colmi R02 to R12 and other brands) | `QRingDevice` | A real R08, firmware 3.10.39: found, added, synced. Not reported one by one yet: each measurement, the touch modes, photos with a shake |

Keep this table true: write what was tried and on which ring, not what should work.

## Rules that do not bend

A mistake here can break somebody's ring or mislead them about their health.

- **Never send a ring** a firmware update, or a restart or erase command that the person did not ask for. A reset needs an explicit confirmation. For QRing that rules out commands `0x08`, `0x0F`, `0x2E` and `0xFF`, and actions `0x01` to `0x05` of the long channel.
- **Never guess a command on a real ring.** Send only what is documented or seen in the maker's own traffic.
- **Never make a reading up.** No answer, a refusal or a value out of range is "no reading".
- **No blood pressure or blood sugar from a ring.** Some rings send both without a sensor for them. Only what the person types from a cuff is blood pressure.
- **No data leaves the phone,** except to Health Connect and to GPulse on the person's own PC, and both only when they ask. No analytics, no servers.
- **Keys, serial numbers, Bluetooth addresses and health readings** never go into the log, the repository, an issue or a test. Frames are never logged: some carry the key exchange.
- **Only code we may publish.** GRing is MIT. Facts about a protocol are fine from any source, but do not copy code from GPL or AGPL projects, or from a maker's app, decompiled or not. Name your sources in `THIRD-PARTY-NOTICES.md`.

## Build and test

You need JDK 17 or newer, the Android SDK and NDK, and Rust with the targets `aarch64-linux-android` and `x86_64-linux-android`.

```bash
core/build-android.sh      # first, and after any change in core/ (on Windows, in Git Bash)
./gradlew :shared:test :app:testDebugUnitTest :app:lintDebug :app:assembleDebug
(cd core && cargo test --locked --lib)
```

`./gradlew :shared:test` alone needs no Rust. Without the maintainer's keystore a release build comes out unsigned, which is expected.

## Where things are

- `:shared`: plain Kotlin, no Android. Protocols that need no Android (`QRing.kt`), the data model, scores, and the analysis of nights and days.
- `:app`: `ring/` (Bluetooth and drivers), `data/`, `health/` (Health Connect, write only), `widget/`, `pc/` (GPulse), `air/` (gestures, mouse, camera), `ui/`.
- `core/`: Rust, only for the Oura Ring. It uses the crates `oura-protocol`, `oura-link` and `oura-store` of `open_oura` at a pinned revision. **Never `oura-analysis`:** it was ported from Oura's software.

How a ring reaches the screen:

```
BleLink + LinkProfile → driver (a RingDevice) → its RingStore → Signals → Analysis → Snapshot → pages, widget, Health Connect
```

- `RingDevice` has what every ring shares: one operation at a time, retries, the log, and `RingState`.
- `Rings` keeps one ring of each kind and hands the app the one in use.
- `RingState.features` says what that ring can do, and the menu and the pages show only that. For anything new, add a `Feature` instead of asking which ring it is.
- Every store ends in `Signals`. Set `counted = true` if the ring counts steps by itself.

## Add a ring

First find out which case it is. Look at the Bluetooth services it announces with a scanner app such as nRF Connect.

**It uses a protocol GRing already speaks** (for QRing, service `6e40fff0-b5a3-f393-e0a9-e50e24dcca9e`):

1. If the ring is not found, add its name to `QRing.NAMES`, as narrowly as possible, and to its test.
2. If it answers in another way, handle that in `QRing.kt` or `QSync.kt` without changing what other rings get. Firmwares disagree: take silence or a refusal as "not on this ring".
3. What it can do comes from its own answers (`QRing.abilities`), not from a list of models.

**It speaks another protocol:**

1. Add a name to `RingKind`.
2. Write the protocol in `:shared`, with no Android in it: bytes in, `Row`s out. `QRing.kt` is the example.
3. Describe the link with a `LinkProfile` in `BleLink.kt`: services, characteristics, and how to recognise the ring. It must not claim another kind's rings.
4. Write the driver, a class that extends `RingDevice`. Keep the conversation apart from Bluetooth, as `QTalk` and `QSync` do, so that it can be tested. Keep the ring's data in its own database file.
5. Add it to `all` and to `kindOf` in `Rings.kt`.
6. Connect the actions of the pages. This part is not generic yet: in `AppViewModel`, `adopt`, `vital`, `touch`, `findRing`, `pulseEvery` and `seenFeatures` call `ring.qring` directly. Move what your ring needs up to `RingDevice` rather than adding another special case. Search for `RingKind.` and `ring.qring` to find the rest, such as the shake in `AirMouse`.
7. Update the table above, `README.md`, and the text `find_which_d` in both languages.

**Tests.** Every ring needs them, and nobody else may have yours:

- Decoding, with frames in the test itself. Use invented readings, or real ones with the health data and addresses changed.
- A whole sync against a simulated ring, as `QSyncTest` does: a ring that stays silent, one that refuses, and a link that breaks half way.
- The same sync twice gives the same data, with nothing counted double.

## Code and texts

- Match the code around you: short names, little ceremony, and comments that say why.
- The design is GRing's own, "Halo". Use `ui/components`; do not add Material or another UI library. Think twice before any new dependency.
- The menu is for anybody with any ring: a row says what it does in plain words, in the group where one would look for it (`DoorGroup`, `DoorRow`). What only one kind of ring needs, such as Oura's key, appears after the person says that they have it.
- A sync that nobody asked for keeps quiet: no notice for the usual one, which ends in seconds.
- Every text is in English and Spanish: `res/values` and `res/values-es`. Outside the screens (widget, notifications) go through `Language.wrap`.
- Pages must work on a phone, a tablet and a foldable. `Page` takes two groups of content and places them.
- To test table and book modes in an emulator: `adb shell settings put global display_features 'hinge-[884,0,885,2208]-half-opened'`.

**Do not rename** what is already stored on phones: the application id, DataStore and preference keys, database files, the `Series` numbers, the names in `RingKind`, `Feature`, `Measure`, `TouchMode`, `HealthType` and `WidgetValue`, the cuff format, and the class `ShutterService` (Android would take its permission away).

## Pull requests

One ring or one change each. Say:

- The ring's brand, model and firmware, and the phone and Android version.
- What you tried on the real ring, what failed, and what you could not try. "Only simulated" is a fine answer; leaving it out is not.
- Where the protocol facts come from.
- That the tests pass, with a screenshot if a page changed.

No ring to test with, or no code to offer? An issue with the model, the firmware and the services it announces also helps. Leave out its address and serial number.

## Things that are easy to break

**Oura Ring**

- The key is the only way into the ring without erasing it. It lives in Android's Keystore and is saved before the ring hears it.
- The reset command is known to work on a Ring 4. Nobody has reported it on a Ring 5.
- Oxygen on request (`core/src/oxygen.rs`) changes a mode of the ring and must always put it back. If the link breaks, the next sync does it.
- Do not copy from the Open Ring web app: its interface and scores have no licence.

**QRing**

- It has no key: anyone nearby can read it. It is paired with Android only for the touch control, which is a Bluetooth remote.
- Not every firmware has the long channel, where sleep, stored oxygen and stored temperature come.
- After writing a setting, read it back. The ring says yes to changes it does not keep.
- It keeps the time on the wall, with no time zone.

**Measuring.** End a measurement with `RingDevice.cancel()`, never by cancelling its coroutine, or the ring keeps measuring and drains its battery. Results taken by hand stay on the page and do not go to Health Connect.

**Gestures** (`air/`, experimental)

- The Oura Ring sends its accelerometer about 50 times a second and no live gyroscope. The ring turns on the finger, so the mouse and the scroll ask for a short setup.
- Android accepts the phone as a Bluetooth mouse only while GRing is in front. `AirService` keeps it afterwards.
- For photos, `ShutterService` acts only on the phone's own camera. To scroll it never acts on GRing, the home screen or the system's panels.
- A force-stop, also `am start -S`, turns the accessibility permission off.

**Pressure pattern.** Off by default, and it needs about 30 nights. It never shows an estimated mmHg and never says that the pressure is normal. It only suggests using a cuff.

**GPulse** (`pc/`). To the PC, GRing is one more watch, with version 1 of GPulse's protocol. Never send it sample data.
