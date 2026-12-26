# Glow

A local-only Android app for Paulmann BLE lamps (dimmable, tunable white). No cloud, account or
analytics; the app does not request the internet permission.

**Status: Phase 1, protocol test.** One debug screen. Nothing here is confirmed on real lamps yet.

## Setup

Needs Android 12+ on the phone, JDK 17+ and Android SDK 37.2 (Gradle downloads it if the licences are accepted).

```sh
./gradlew installDebug        # build and install on the connected phone
./gradlew testDebugUnitTest   # unit tests
```

## Testing a lamp

Close the official Paulmann app first; the lamp may accept only one connection. For each lamp:

1. **Scan**, then tap the lamp. If no entry says "likely a lamp", try the ones with a strong signal.
2. The app sends the PIN, falls back to `0123`, and then lists and reads all characteristics.
3. Try **On/Off** and **Brightness**. Does the light follow?
4. Check the inferred byte order. Try 2700 K and 6500 K. Does the light change from warm to cool?
5. Run the **sweep** (2000–7000 K, step 100). If all values are accepted, repeat with a smaller step.
   Watch the light: the lamp may store values it doesn't apply.
6. **Copy log**. It holds only the last two bytes of each Bluetooth address, but it does include
   the PIN and the raw advertisement of likely lamps.

## Protocol

Community findings from <https://forum.fhem.de/index.php?topic=57104.0>, **unverified on our lamps**.
Service `FFB0`, 16-bit UUIDs on the Bluetooth base UUID.

| UUID | Access | Meaning |
|------|--------|---------|
| FFB1 | RW | Auto change; `00001E` = constant |
| FFB2 | RW | RGB |
| FFB3 | RW | Clock: year (2 bytes), month, day, hour, minute, second; resets on power loss |
| FFB4 | RW | Timer, format unknown |
| FFB5 | RW | Device name |
| FFB6 | RW | Colour temperature in kelvin, 16 bits, byte order unknown; only some values accepted |
| FFB7 | RW | Power: 0 off, 1 on |
| FFB8 | RW | Brightness, 0–100 % |
| FFB9 | R  | Working mode; `01020000` = white |
| FFBA | W  | PIN, 4 ASCII bytes. Must be written first, or the lamp disconnects |
| FFBB | RW | Controller enable; writes have no effect |

**Never write 8 bytes to FFBA.** According to the forum script, old PIN + new PIN changes the PIN.

### Assumptions to confirm

- The lamp waits for Android's service discovery before it expects the PIN.
- A wrong PIN shows up as a disconnect or an error when FFB7 is read.
- The PIN needs a write with response (used by the forum script).
