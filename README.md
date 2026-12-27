# Glow

A local-only Android app for Paulmann BLE lamps (dimmable, tunable white). No cloud, account or
analytics; the app does not request the internet permission.

**Status: Phase 5, control without opening the app.** Checked with one real lamp; the second is untested.

## Download

Get the APK from the [latest release](https://github.com/skyz1/glow/releases/latest) and open it on a phone
with Android 12+. A build installed with `installDebug` has another signature and must be uninstalled first,
which deletes its saved lamps and scenes.

## Setup

Needs Android 12+ on the phone, JDK 17+ and Android SDK 37.2 (Gradle downloads it if the licences are accepted).

```sh
./gradlew installDebug        # build and install on the connected phone
./gradlew testDebugUnitTest   # unit tests
```

## Releasing

Push a version tag on `main`. GitHub Actions tests, builds and signs the app, then publishes the release with
its APK. The version comes from the tag.

```sh
git tag v1.2.3 && git push origin v1.2.3
```

The signing key is in the repository secrets `RELEASE_KEYSTORE_BASE64` and `RELEASE_KEYSTORE_PASSWORD`. Keep a
backup: without it, installed apps cannot be updated.

## Using it

- **Add a lamp:** opens by itself when no lamp is saved, otherwise **+**. Close the Paulmann app first;
  the lamp may accept only one connection. Glow asks for a PIN only if `1234` and `0123` fail.
- **Home:** tap a room to open it, its power button to switch it. Scenes here apply to the whole home.
  "All off" turns into "All on" when every lamp in reach is off.
- **Room:** sliders (0 % is off; switching on again restores the brightness from before), scenes, **Save as scene**. The menu holds the lamp settings.
- **Scenes:** tap to apply, hold to edit or remove. Relax, Focus and Night are ordinary scenes, too.
- **Protocol test** (room menu): raw access for checking a lamp we have not measured yet. Its log
  includes the PIN and part of the Bluetooth address.

Changes show at once, go to the lamp, and are then read back. Glow hangs up after 5 s without use and
reads every lamp again when it opens, since another phone may have changed it.

## Without opening the app

Add these under **Widgets and tiles** in a room's menu:

- **Widgets:** one room (switch, brightness, warm to cool; hold it to choose another room), all
  rooms, and scenes. They take on the colour of the light. From Android 17 on, the
  room widget has sliders to drag; the lamp follows on release. Before that, and with TalkBack, buttons.
- **Quick Settings:** a tile per room (up to four) and one for all lamps. Hold a room's tile to open it.
- **Device controls:** brightness and colour temperature of each room, both draggable.
- **App shortcuts:** hold the Glow icon for whole-home scenes.

They say "Updating…" until the lamp has confirmed. If it doesn't, they give the reason and the last
known state.

## How it works

`LampRepository` is the single source of truth. Per lamp it merges new changes into one unsent
change, so a dragged slider sends about 10 values a second and always ends on the last one.

- `LampSession`: one lamp's connection on demand, with PIN, retries, backoff and idle disconnect.
- `LampTransport`: Bluetooth behind an interface. `FakeLampTransport` (debug builds only) replaces it
  in tests.
- `GattQueue`: one Bluetooth operation at a time. A timeout ends the connection, since a late answer
  could otherwise be taken for the next one.

**Background work.** A tap on a widget, tile or shortcut starts `LampService`, a `connectedDevice`
foreground service, with one `LampCommand`. It ends once the lamp is disconnected again, because Android
may otherwise freeze the app while it still blocks the lamp. That usually takes less than the 10 s after
which Android shows a notification. Nothing runs or polls in between.

*Why not CompanionDeviceManager:* it is for starting work without the user or reacting to a device coming
near. Here every action begins with a tap, which already allows the service, and each lamp would need an
extra system dialog.

**Sliders in the room widget.** Classic widgets only know taps, so `InteractiveRoomWidget` is a single
RemoteCompose document, which Android itself plays in the launcher. The library is an alpha
(1.0.0-alpha26). Android refuses such documents inside other widgets, so it cannot be mixed with Glance.
`WidgetTest` plays it in Android 17's own code and saves pictures to `app/build/widgets`.

**"No power" is a guess.** Over Bluetooth, a lamp without mains power, out of range or in use by
another phone looks the same: silent. Glow suggests missing power only if the signal was strong
within the last 10 minutes.

## Protocol

Service `FFB0`, 16-bit UUIDs on the Bluetooth base UUID. "Measured" means seen in the log of our first
lamp ("Lamp-WC", firmware v2.3.2). The second lamp is untested. The rest comes from
<https://forum.fhem.de/index.php?topic=57104.0>.

| UUID | Access | Meaning | Measured |
|------|--------|---------|----------|
| FFB3 | RW | Clock: year (2 bytes, little-endian), month, day, hour, minute, second | read |
| FFB4 | RW | Timer, format unknown; reads `00 14 00 00 00 17 00 00` | read |
| FFB5 | RW | Device name, 14 bytes, padded with zeros | read |
| FFB6 | RW | Colour temperature in kelvin, 16 bits, **little-endian** | read, written |
| FFB7 | RW | Power: 0 off, 1 on | read, written |
| FFB8 | RW | Brightness, 0–100 % | read, written |
| FFB9 | R  | Working mode; `01 02 00 00` = white | read |
| FFBA | W  | PIN, 4 ASCII bytes, written with response right after service discovery | yes |
| FFBB | RW | Controller enable | read |

- **Colour temperature:** 2700–6500 K accepted in steps of 100 K. Anything outside fails with GATT
  error `0x80`. Smaller steps are untested.
- **Discovery:** the lamp advertises both `FFB0` and its name.
- **Speed:** the first connection took 2.8 s including service discovery, a later one 1.3 s. A write
  takes about 90 ms, and a dragged slider reached the lamp every 100 ms.
- **Never write 8 bytes to FFBA.** According to the forum script, old PIN + new PIN changes the PIN.

### Still to confirm

- Whether settings can be written while the lamp is off.
- What the light does at brightness 0, which the lamp accepts.
- Why brightness once read 100 % after Glow had set 10 %: a reset at the wall, or another app?
- The blink, on a real lamp.
- A wrong PIN shows up as a disconnect or an error when FFB7 is read.
- What the lamp resets after being switched off and on twice, and whether that includes the PIN.
