# Handover: Live mode for the BLE benchmark

> **Done on 2026-12-28.** The Live mode is built and works. The design and results are in
> [subghz-ble-streaming.md](subghz-ble-streaming.md); the rest of this file describes the state before it.

Written on 2026-12-28 to start the Live mode in a clean session. Read this first, then
[subghz-ble-streaming.md](subghz-ble-streaming.md) for the background, wire format and all results.

## Goal

The Flipper packs real Sub-GHz samples as they arrive and streams them to the Android sample app, which proves
that none are missing. Until now the radio samples were only counted, and generated data was sent.

**Not part of it:** decoding signals, the main app, the 2M PHY, pairing and encryption.

## Where things stand

- Notifications reach 17.0 kB/s for 60 s with the radio receiving, no loss. RPC reaches 8.7 kB/s.
- That is room for about 7,900 samples/s. The busiest captures need 4,700/s over 1 s and 5,900/s over 100 ms.
- The radio load in those runs was light (300–400 samples/s), so a **dense signal is untested**.
- Tested on one phone (Samsung SM-A236B, Android 14). The FAP is built for firmware 1.5.1.

| Repository | Branch | Commit |
|---|---|---|
| `~/git/Flipper-Android-App` | `benchmark-experiment` | `be8d076ac` |
| `~/git/bt_bench` (Flipper app) | `notification-mode` | `1c1c62c` |

Nothing was pushed when this was written. `~/git/flipperzero-firmware` is only for reading. It is newer dev code, so use
`git show 1.5.1:<path>` to see what really runs.

## Code map

**Flipper, `~/git/bt_bench`**
- `bt_bench.c`: radio (`radio_start`, `radio_pair_callback`), Replay, `streamer_thread`, commands, screen.
- `bench_profile.c`: the notification profile. `bench_profile_send()` blocks while the buffers are full.
- `bench_protocol.c`: wire format without firmware dependencies, tested on the PC by `tests/protocol_test.c`.

**Android, `components/bridge/connection/sample/shared/src/`**, package `…/screens/benchmark/`
- `BenchProtocol` (parsing), `BenchStats` (loss, jitter), `BenchRunner` (one run, shared by both links).
- `BenchNotifySession` (switch the link and always reconnect), `BenchGattConnection` in `androidMain` (GATT).
- `BenchAppInstaller`: installs the bundled `commonMain/composeResources/files/bt_bench.fap` over RPC.
- `BenchmarkViewModel`, `BenchmarkState`, `BenchmarkComposable`: the screen. Tests are in `jvmSharedTest`.

## Proposed design

Nothing below is built. Change it if something better comes up.

**Flipper**
1. `radio_pair_callback` runs in the Sub-GHz worker thread and **must never block**. It puts each sample into a
   FreeRTOS stream buffer with zero timeout. If the buffer is full, it drops the sample and counts it.
2. The streamer takes samples from the buffer, packs them with `bench_encode_sample()` and sends a packet when it is
   full, or after about 100 ms so that quiet periods don't delay data.
3. Samples dropped by the buffer must be visible as a gap, never silently joined. The same applies to worker overruns,
   where the number of lost samples is unknown.
4. On Stop: stop the radio first, send what is left in the buffer, then send End.

**Protocol version 3**
- New Start flag, bit 2 = Live. It implies the radio and excludes Replay.
- The body of a Live packet starts with a u32 index of its first sample. Dropped samples use up indexes too, so
  a jump shows exactly where the gap is. Only put samples without a gap between them into one packet.
- The rest of the body is varints: `(duration in µs << 1) | level`, at most 5 bytes each, whole samples only.
- End gets: samples produced, samples dropped, largest buffer fill, and a CRC32 over all samples sent.
- Change `BENCH_VERSION`, both parsers and the test fixtures together.

**Android**
1. Decode the samples, check the indexes, and compare the count and CRC32 with End.
2. Show samples/s (average and busiest second), dropped samples, overruns and buffer fill.
3. Save the stream as a RAW `.sub` file, so it can be compared with a recording made by the Flipper.
4. `BenchMessage.Data` drops the body today; Live needs it. Keep heavy work out of the GATT callback.
5. Offer Live only with the Notify link. Extend the "Data" option: Pattern / Replay / Live.

**It passes when,** over 60 s: no missing or corrupted packets, no dropped samples, no overruns, and the count and
CRC32 match. Speed is not a criterion, because the signal defines it.

## Decide first

- **Source of a dense signal.** For example a second Flipper replaying a RAW capture. Transmit only where it is allowed.
  Captures are in `~/git/flipperzero-firmware/applications/debug/unit_tests/resources/unit_tests/subghz/`.
- **Buffer size.** 4,096 samples of 4 B cover about 0.7 s of the busiest signal but take 16 kB. The Sub-GHz worker
  already allocates another 16 kB. Check the free heap while the notification profile runs.
- **Frequency and modulation.** Fixed today: 433.92 MHz, OOK 650 kHz. Keep that for the first version.

## Build, test, install

**Flipper app**

```sh
cd ~/git/bt_bench
(cd tests && gcc -Wall -Wextra -Werror -I.. protocol_test.c ../bench_protocol.c -o protocol_test && ./protocol_test)
ufbt
cp dist/bt_bench.fap ~/git/Flipper-Android-App/components/bridge/connection/sample/shared/src/commonMain/composeResources/files/
```

Then rebuild the Android app, because it carries the FAP. On the phone, tap **Install bt_bench**.

**Android app.** The laptop has 5 GB of RAM, and an uncapped Gradle build has already crashed the session.
Always use these limits, and never run two builds at once:

```sh
cd ~/git/Flipper-Android-App && export JAVA_HOME=~/android-studio/jbr
M=:components:bridge:connection:sample
systemd-run --user --scope -q --unit=flipper-build -p MemoryMax=2700M -p MemorySwapMax=1500M nice -n 10 \
  ./gradlew "-Dorg.gradle.jvmargs=-Xmx1800m -XX:MaxMetaspaceSize=700m -XX:+UseSerialGC -Dfile.encoding=UTF-8" \
  -Pkotlin.compiler.execution.strategy=in-process --continue \
  $M:shared:detekt $M:shared:desktopTest $M:android:assembleDebug
systemctl --user stop flipper-build.scope   # stops the Gradle daemon and frees its memory
```

It takes 1–2 minutes. Don't add `--max-workers`: it has deadlocked the build.

```sh
export PATH=$PATH:~/Android/Sdk/platform-tools
adb install -r components/bridge/connection/sample/android/build/outputs/apk/debug/android-debug.apk
adb logcat -d -v time | grep -E "Benchmark result|Benchmark failed|BenchNotify|BenchGatt|onConnectionUpdated"
```

Results are read from the `Benchmark result:` line. In `onConnectionUpdated` the interval is in units of 1.25 ms.
Installing restarts the app, so don't do it during a run.

## Things that cost time

- **Every exit of the FAP must restore the normal profile first**, because the profile code lives in the app. Stop the
  streamer before that. Otherwise the Flipper may need a restart.
- `ble_gatt_characteristic_update()` returns **true on failure** and is the only send function available to apps.
- `subghz_devices_begin()` always returns false for the built-in radio. Ignore the result.
- BLE event and radio callbacks must not block. Sending happens only in the streamer thread.
- `BENCH_NOTIFY_PAYLOAD_MAX` is 243 B, of which 16 B are the header.
- The Notify link can't start while `bt_bench` is open on the Flipper. Press Back first.
- RPC errors on Android extend `Throwable`, not `Exception`. Catching only `Exception` crashes the app.
- detekt allows 11 functions per class, 120 columns and no magic numbers.
- The connection interval does **not** limit notifications: 15 ms and 45 ms gave the same speed. The cause of the
  17 kB/s limit is unknown. HIGH priority still makes delivery smoother.

## Still open from before

- Not tested: Back on the Flipper or Bluetooth off on the phone during a run, declining the permission prompt.
- The service discovery retry in `BleDeviceConnectionApiImpl.kt` (shared with the main app) has never been triggered on
  a phone, and the main app hasn't been built with it.
- The tests in `transport/ble/impl/src/androidUnitTest` are skipped by Gradle, which expects `androidHostTest`.
- The `wip` commit contains `build.log` and local Gradle settings. Remove them before a pull request.

## Suggested order

1. Protocol version 3 with tests on both sides.
2. The Flipper side: buffer, Live streaming, End. Host test and `ufbt`.
3. The Android side: decoding, checks, screen. Unit tests with the fixtures from step 1.
4. Install, then a 10 s run with a normal remote, then 60 s with a dense signal.
5. Compare the saved `.sub` with a recording, and add the results to `subghz-ble-streaming.md`.

## First message for the new session

> Read docs/subghz-live-mode-handover.md and implement the Live mode. Start with the "Decide first" points, then
> show me a short plan before changing code.
