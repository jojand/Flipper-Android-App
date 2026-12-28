# Live Sub-GHz RAW streaming over BLE

Status on 2026-12-28, measured with one Flipper and one phone:

- **Live streaming works.** Received samples arrive without loss for 60 s, with up to 2,935 samples in the busiest second.
- **Notifications reach 17.0 kB/s** for 60 s with the radio on and pass the 15 kB/s target. RPC reaches only 8.7 kB/s.
- **Not proven:** signals as dense as the busiest known captures (4,700–5,900 samples/s).
- **The main app has a screen** that receives and validates the stream. One 31 s run on the phone was complete,
  see [Main app screen](#main-app-screen-first-iteration). Still no encryption, and a fixed frequency and modulation.
- **Next:** the reconnect tests of that screen. A 6 minute run was complete.

| Part | Where | Branch |
|---|---|---|
| Flipper app `bt_bench` (a FAP) | `~/git/bt_bench` | `notification-mode` |
| Android sample app | `components/bridge/connection/sample` in this repository | `benchmark-experiment` |

Both branches are pushed to the `jojand` forks on GitHub, not to the official repository. Speeds marked as calculated are the estimates made before the measurements.

## Goal

Stream Sub-GHz RAW samples from a Flipper Zero to the Android app live, over Bluetooth.

1. **Analysis** of the BLE path in the app and the firmware. Done.
2. **Benchmark** of real Flipper → phone throughput. Done for one phone, see Results.
3. **Streaming** of real samples over notifications. Works in the benchmark, see Live mode.
4. **Screen in the main app** that receives and validates the stream. Built, partly tested on the phone.
5. **Decoding** and interpretation of the signals. Not designed.

## Required throughput

Measured on 52 RAW captures from the firmware unit tests (302,831 samples):

| | Samples/s |
|---|---|
| Typical average of a file | 200–2,200 |
| Highest average of a file | 4,315 |
| Busiest 1 s | 4,727 |
| Busiest 100 ms | 5,930 |

A sample encoded as `varint((|duration| << 1) | level)` takes 2.0 B on average, against 4.6 B as
`.sub` text. The busiest second therefore needs about 9.5 kB/s, and the busiest 100 ms about 12 kB/s.

**Target: 15 kB/s sustained for 60 s, with no missing or corrupted packets.** Noise with an open
squelch may produce more samples than these captures, so the target has only a modest margin.

## The BLE link today

- Flipper → phone data uses GATT **indications**. The firmware sends one chunk and waits for the
  phone's confirmation before the next (`bt_rpc_send_bytes_callback` in `bt.c`).
- A chunk carries at most 411 B (ATT MTU 414). RPC messages are not merged into shared chunks.
- RPC framing adds about 9 B, so a `DataExchange` payload up to about 402 B fits one chunk.
  **400 B is the expected sweet spot**; 512 B needs two round trips.
- The firmware asks for a 7.5 ms connection interval first, then accepts up to 45 ms.
  It prefers the 2M PHY.
- The Android app requested a large MTU, but never a connection priority.

The connection interval therefore decides the speed of indications. Calculated before the measurements,
which turned out to be about half as fast (four intervals per packet instead of two):

| Interval | Expected kB/s | Reaches 15 kB/s? |
|---|---|---|
| 11.25 ms | 18–37 | Yes |
| 15 ms | 14–27 | Probably |
| 30 ms | 7–14 | No |
| 45 ms | 5–9 | No |

## Options

| | A: RPC `DataExchange` (too slow) | B: custom BLE profile (chosen) |
|---|---|---|
| Transport | Existing indications | Notifications, 243 B each |
| Calculated ceiling | See the table above | ~173 kB/s (2M PHY), ~98 kB/s (1M PHY) |
| Firmware changes | None, only a FAP | None, only a FAP |
| RPC while streaming | Works | Not available |
| Main risk | Too slow if the phone keeps a long interval | More code, own flow control |

**Decision:** A was measured first and missed the target, so B is used.

`ble_gatt_characteristic_update()` is the only send function available to apps. It waits up to about 1 s
while the buffers are full, doesn't retry other errors, and returns **true on failure**.

## Benchmark

With RPC a run looks like this. With notifications the messages are the same, but they use the FAP's own profile.

```
Android sample app                          Flipper
  start bt_bench.fap with "RPC"    ──────▶  main thread: GUI, commands
  DataExchange: Start              ──────▶  starts the streamer thread
  BenchStats                       ◀──────  Data, Data, Data, ...
  DataExchange: Stop               ──────▶  joins the streamer
  BenchResult                      ◀──────  End (the Flipper's own report)
```

### Flipper app (`~/git/bt_bench`, separate repository)

A separate external app written from scratch. It runs on unmodified firmware and uses only functions available
to apps: the CC1101 driver, `SubGhzWorker`, the Bluetooth service and RPC.

- `bt_bench.c`: main loop, screen, radio, Replay, Live and the streamer thread.
- `bench_profile.c`: the notification profile. `bench_profile_send()` blocks while the radio buffers are full.
- `bench_protocol.c`: the wire format without firmware dependencies, tested on the PC by `tests/protocol_test.c`.

Installed at `/ext/apps/Bluetooth/bt_bench.fap`. Three sources of data:

- **Pattern:** generated data, as fast as possible. Measures the maximum speed.
- **Replay:** `/ext/apps_data/bt_bench/replay.sub`, packed as varints and sent in real time, looped
  until Stop. `max lag` shows how far sending fell behind the signal.
- **Live:** samples received by the radio, only with notifications. See Live mode.

**Radio RX** optionally keeps the internal CC1101 receiving (433.92 MHz, OOK 650 kHz) as extra load.
Outside the Live mode those samples are counted, not sent.

Threading rules:

- BLE event and radio callbacks must never block. Only the streamer thread sends data.
- With RPC the streamer runs at **low priority**. All RPC senders share one mutex, so a higher priority could
  starve RPC replies and leave Stop stuck behind our own data. With notifications it has normal priority.
- When the session closes, the main thread joins the streamer **before** clearing the RPC callback.
  That keeps the session alive while the streamer may still use it.

### Notification mode

The phone starts the FAP with the argument `NOTIFY`. After 1 s the FAP replaces the serial profile, which
ends RPC and drops the connection. The phone then connects to the new profile:

- Name `Bench <flipper name>`, its own MAC address, **no pairing and no encryption** (test data only).
- Service `b5be0001-7c1e-4b1a-9f3d-5a1c0de0b5b5`; Data `b5be0002-…` (notify, up to 243 B);
  Command `b5be0003-…` (write with response).
- The FAP restores the normal profile on every exit: Back, phone disconnect, or no phone within 60 s. It has to
  stop the streamer and restore the profile **before** it returns, because the profile code lives in the app.
  Otherwise the Flipper may need a restart.
- Android uses `BluetoothGatt` directly, because the Nordic library keeps only 10 packets.
- The phone reconnects to the normal profile after the runs; measured at 5–6 s.

### Live mode

- The radio callback runs in the Sub-GHz worker thread and never blocks. It puts samples into a buffer of
  4,096 samples (16 kB). If that is full, it drops the sample and counts it.
- The streamer sends a packet when it is full, or after about 100 ms. On Stop it turns off the radio, sends the
  rest of the buffer and then End.
- Lost samples use up indexes, so a jump of the index shows where they are missing. The first sample after an
  overrun is dropped too, because the worker may have merged durations from both sides of the overrun into it.
- The phone keeps the packets and decodes them after the run. It compares the count and CRC32 with End, and
  saves a RAW `.sub` file to `files/bench_captures/` of the sample app. That format can't mark gaps.
- Data isn't encrypted, so anyone nearby can read the received signals during a run.

### Wire format, version 3

Carried in `PB_App.DataExchangeRequest.data`, or one message per notification or write. Little endian,
magic `0xB5`.

| Message | Type | Size | Content |
|---|---|---|---|
| Start | `0x01` | 12 B | version, flags, payload size (32–1024), rate in B/s (0 = max), run ID |
| Stop | `0x02` | 2 B | – |
| Data | `0x81` | 16 B header + body | run ID, sequence number, Flipper tick, CRC32 |
| End | `0x82` | 56 B | run ID, status, packets, bytes, elapsed, max send, max lag, radio samples, radio overruns, send failures, live samples dropped, largest buffer fill, CRC32 of live samples, lowest free heap |

- Flags: bit 0 = radio RX, bit 1 = replay, bit 2 = live (implies radio, excludes replay).
- The body of a live packet is the u32 index of its first sample, then whole samples as varints of
  `(duration in µs << 1) | level`. There is never a gap inside a packet.
- Status: 0 = OK, 1 = radio error, 2 = replay error, 3 = configuration not usable on this link,
  4 = not enough memory for the live buffer.
- The payload size includes the 16 B header. With notifications it is 32–243 B.

Sources of truth: `bench_protocol.h` and `BenchProtocol.kt`. The output of the C host test provides the
fixtures of `BenchProtocolTest.kt`; update both together.

### Android side

The benchmark is a new screen of the connection sample app, which the official repository already had for testing the
connection. It is a separate app (`com.flipperdevices.bridge.connection`), so it can be installed next to the main one
(`com.flipperdevices.app`) and the main app doesn't contain the benchmark.

- `FSerialLinkApi` (`transport/common/api`) requests BALANCED or HIGH priority and reads the MTU and PHY.
  Only the BLE transport implements it; `FSpeedFeatureApi.getLinkApi()` exposes it.
- Nothing requests a priority by default, so normal connections behave as before.
- `components/subghzstream/link`, used by both apps:
  - `BenchProtocol`, `BenchLivePacket`: the wire format and decoding of samples.
  - `BenchGattConnection`, `BenchNotifyClient` (`androidMain`): the notification link.
  - `BenchAppInstaller`, `BenchAppStarter`: install the bundled FAP and start it over RPC.
- `screens/benchmark/` in `sample/shared`, only the benchmark:
  - `BenchmarkComposable`, `BenchmarkViewModel`, `BenchmarkState`: the screen, its options and the verdict.
  - `BenchRunner`: one run, the same for both links. `BenchFlipperClient`: the RPC link.
  - `BenchNotifySession`: switches the link and always reconnects.
  - `BenchStats`: loss and jitter. `BenchLiveCapture`, `BenchCaptureStorage`: checks and the `.sub` file.
- `PingViewModel` ignores `DataExchange` messages, so the stream doesn't flood its log.

A run: request the priority → start the FAP → wait 3 s for the link to settle → Start → receive →
Stop → wait for End → wait 0.5 s for late packets → result. With notifications the FAP starts first, and the phone
requests the priority after connecting to its profile.

Changes to code shared with the main app. The main app has run with them (connect, sync, one stream), but not every case:

- `FSerialLinkApi`, described above.
- `BleDeviceConnectionApiImpl` clears the cache and repeats service discovery when the list of services is empty.
  This has never been triggered on a phone.
- `FBleApiImpl` reported the connection from its constructor, before the fields of `FBleApiWithSerial` were set.
  Another thread could use it too early, which crashed the sample app with a `NullPointerException` after a
  reconnect. It now starts to listen after construction. `dev` still has this bug; the fix is commit `a07c94c72`.

### What is measured

| Value | Definition |
|---|---|
| Speed | Bytes of messages, headers included, between the first and last packet, excluding the first packet |
| Missing | Packets the Flipper reports in End, minus the unique valid ones received |
| Corrupted | CRC mismatch; also counted as missing |
| Reordered, duplicated | From sequence numbers; they don't fail a run |
| Jitter | Median and p99 of delivery delay above the fastest packet; not absolute latency |

A run **fails** if End never arrives, its status isn't OK, or packets are missing or corrupted.
A Live run also fails with any gap, dropped sample or overrun, or if the count or CRC32 doesn't match.
Otherwise only 60 s runs get a verdict: Pattern **passes** at 15,000 B/s or more, and Live passes at any speed,
because the signal defines it. Replay gets no verdict.

## Build, test and install

### Flipper app

```sh
cd ~/git/bt_bench
(cd tests && gcc -Wall -Wextra -Werror -I.. protocol_test.c ../bench_protocol.c -o protocol_test && ./protocol_test)
ufbt
cp dist/bt_bench.fap ~/git/Flipper-Android-App/components/subghzstream/link/src/commonMain/composeResources/files/
```

Then rebuild both Android apps, because they carry the FAP. **Install bt_bench** on its screen uploads it over RPC when
the MD5 on the Flipper differs. After a change of `BENCH_VERSION` both sides have to be updated.

The FAP is built for firmware 1.5.1. `~/git/flipperzero-firmware` contains newer dev code, so use
`git show 1.5.1:<path>` there to see what really runs.

### Android app

The laptop has 5 GB of RAM, and an uncapped Gradle build has already crashed the session. Use these limits and never
run two builds at once. Don't add `--max-workers`: it has deadlocked the build.

```sh
cd ~/git/Flipper-Android-App && export JAVA_HOME=~/android-studio/jbr
M=:components:bridge:connection:sample
systemd-run --user --scope -q --unit=flipper-build -p MemoryMax=2700M -p MemorySwapMax=1500M nice -n 10 \
  ./gradlew "-Dorg.gradle.jvmargs=-Xmx1800m -XX:MaxMetaspaceSize=700m -XX:+UseSerialGC -Dfile.encoding=UTF-8" \
  -Pkotlin.compiler.execution.strategy=in-process --continue \
  $M:shared:detekt $M:shared:desktopTest $M:android:assembleDebug
systemctl --user stop flipper-build.scope   # stops the Gradle daemon and frees its memory
```

It takes 1–2 minutes. After changes of the BLE transport add
`:components:bridge:connection:transport:ble:impl:detekt`.

#### Main app

Build configuration, used since 2026-12-28:

| | |
|---|---|
| Variant | `debug`: debuggable, no code shrinking, signed with the debug key of the laptop |
| App ID, version | `com.flipperdevices.app`, 1.0.0 (code 2147483647, the default of local builds) |
| Android SDK | minimum 26, target 36, compile 37 |
| Tools | Gradle 9.7.0, Android Gradle plugin 9.2.1, Kotlin 2.4.0, JDK 25 from Android Studio (`~/android-studio/jbr`) |

Build it in three steps, each with a fresh Gradle daemon. **Packaging needs higher limits:** with 1.8 GB the heap
fills up in `mergeExtDexDebug` and the build hangs in garbage collection. Close other large programs first.

| Step | Heap (`-Xmx`) | `MemoryMax` | Time |
|---|---|---|---|
| `compileDebugKotlin` | 1800 MB | 2700 MB | about 2 min |
| `mergeExtDexDebug` | 2500 MB | 3400 MB | about 1 min |
| `assembleDebug` | 2500 MB | 3400 MB | about 1 min |

```sh
cd ~/git/Flipper-Android-App && export JAVA_HOME=~/android-studio/jbr
build() {  # heap in MB, total limit in MB, tasks
  local heap=$1 total=$2; shift 2
  systemd-run --user --scope --collect -q --unit=flipper-build -p MemoryMax=${total}M -p MemorySwapMax=1500M \
    nice -n 10 timeout 1500 ./gradlew \
    "-Dorg.gradle.jvmargs=-Xmx${heap}m -XX:MaxMetaspaceSize=700m -XX:+UseSerialGC -Dfile.encoding=UTF-8" \
    -Pkotlin.compiler.execution.strategy=in-process --continue "$@"
  local result=$?
  systemctl --user stop flipper-build.scope 2>/dev/null         # a reused daemon runs out of Metaspace
  systemctl --user reset-failed flipper-build.scope 2>/dev/null # otherwise the name can stay in use
  return $result
}
A=:instances:android:app
build 1800 2700 $A:compileDebugKotlin && build 2500 3400 $A:mergeExtDexDebug && build 2500 3400 $A:assembleDebug
```

The result is `instances/android/app/build/outputs/apk/debug/app-debug.apk`. Checks of the new modules:

```sh
S=:components:subghzstream
build 1800 2700 $S:link:desktopTest $S:impl:desktopTest $S:api:detekt $S:link:detekt $S:impl:detekt \
  :components:toolstab:impl:detekt
```

#### Installing the sample app

Installing restarts the app, so don't do it during a run:

```sh
export PATH=$PATH:~/Android/Sdk/platform-tools
adb install -r components/bridge/connection/sample/android/build/outputs/apk/debug/android-debug.apk
```

### A run and its results

1. Close `bt_bench` on the Flipper (Back), otherwise the Notify link can't start.
2. Connect in the sample app, open the benchmark and tap **Install bt_bench** if it is enabled.
3. For Live choose Notify, 243 B, HIGH and Live. Radio RX is then always on.

```sh
adb logcat -d -v time | grep -E "Benchmark result|Benchmark failed|BenchNotify|BenchGatt|onConnectionUpdated"
adb logcat -b crash -d -v time              # after a crash
adb shell run-as com.flipperdevices.bridge.connection ls files/bench_captures
adb exec-out run-as com.flipperdevices.bridge.connection cat files/bench_captures/<name>.sub > <name>.sub
```

Android has no public API for the connection interval, but `onConnectionUpdated` in its log contains it in units of
1.25 ms. The Flipper log has it too (`ufbt cli`, then `log info`), line `Connection parameters: Connection Interval`.

To measure RPC with the priority "As is", do it first: once requested, HIGH stays until reconnecting.

## Pitfalls

- `subghz_devices_begin()` always returns false for the built-in radio. Ignore the result.
- `ble_gatt_characteristic_update()` returns true on failure, see Options.
- A failed allocation crashes the Flipper, so check the largest free block first. The Sub-GHz worker needs 16 kB
  for its own buffer besides the 16 kB of the live buffer.
- RPC errors on Android extend `Throwable`, not `Exception`. Catching only `Exception` crashes the app.
- detekt allows 11 functions per class, 60 lines per function, 120 columns and no magic numbers.

## Results

### Speed

Samsung SM-A236B, Android 14, FAP built for firmware 1.5.1, 1M PHY, MTU 414, Pattern data. No packet was
missing, corrupted or reordered in any completed run.

| Link | Payload | Priority | Interval | Radio | Time | kB/s | Jitter p99 | Verdict |
|---|---|---|---|---|---|---|---|---|
| RPC | 400 B | As is | ~45 ms (from timing) | Off | 10 s | 4.3 | 52–55 ms | – |
| RPC | 400 B | BALANCED | 11.25 ms | Off | 10 s | 8.6 | 18–24 ms | – |
| RPC | 400 B | HIGH | 11.25 ms | Off | 10 s | 8.7–8.8 | 16–22 ms | – |
| Notify | 243 B | HIGH | 15 ms | Off | 10 s | 17.0 | 64 ms | – |
| Notify | 243 B | HIGH | 15 ms | Off | 60 s | 17.0 | 100 ms | **PASS** |
| Notify | 243 B | As is | 45 ms | On | 10 s | 17.2 | 120 ms | – |
| Notify | 243 B | As is | 45 ms | On | 60 s | 17.0 | 152 ms | **PASS** |
| Notify | 243 B | HIGH | 15 ms | On | 60 s | 17.0 | 100 ms | **PASS** |

- With RPC, 128, 244 and 512 B were slower than 400 B at every priority.
- **The interval doesn't limit notifications:** 15 ms and 45 ms give the same speed, about 14 ms per packet.
  The real limit is unknown. HIGH still lowers the longest send from 144 to 51 ms.
- **The radio load was light:** 300–400 samples/s and no overruns. The busiest captures need 4,700–5,900.
- 17.0 kB/s carries about 7,900 samples/s at 2.0 B each, after the packet headers.

### Live

The same phone and Flipper, HIGH priority, 1M PHY, 433.92 MHz OOK 650 kHz. The sources were noise and whatever
was transmitting nearby. All runs had no missing packets, gaps, dropped samples or overruns, and count and CRC32 matched.

| Payload | Time | Samples | Average/s | Busiest 1 s | Largest buffer fill | Jitter p99 | Verdict |
|---|---|---|---|---|---|---|---|
| 243 B | 10 s | 5,412 | 544 | 742 | 33 | 39 ms | – |
| 243 B | 10 s | 4,564 | 457 | 1,371 | 41 | 58 ms | – |
| 243 B | 60 s | 18,616 | 310 | 2,052 | 41 | 83 ms | **PASS** |
| 128 B | 60 s | 51,842 | 866 | 2,935 | 50 | 74 ms | **PASS** |

- The last run had about 16 s with 1,700–2,900 samples/s. The buffer never held more than 50 of 4,096 samples.
- The lowest free heap on the Flipper was 98 kB with all buffers allocated.
- Two captures contain regular pulse trains. In one of them the timing (0.6 ms pulses, gaps of 0.9 and 1.9 ms, pauses
  of 3.9 ms) fits common weather sensors. Nothing was decoded, and there was no reference recording to compare with.
- **Not proven:** the 4,700–5,900 samples/s of the busiest captures. That needs a second transmitter. The densest
  one is `kia_seed_raw.sub` (2.4 s, 4,315/s on average), in
  `~/git/flipperzero-firmware/applications/debug/unit_tests/resources/unit_tests/subghz/`. Transmit only where allowed.

### Not tested yet

- Live signals above about 2,900 samples/s, Replay, other phones, longer distance, and runs over 60 s.
- Behaviour when samples are really lost: no run has filled the buffer or had an overrun. Only the packing and
  decoding of gaps is covered, by the host and unit tests.
- Pressing Back on the Flipper or turning off the phone's Bluetooth during a run, and declining the permission prompt.
- Accuracy of the recorded durations, because there was no reference recording.

## Main app screen, first iteration

**Status: built (steps 1–5), partly tested on the phone.**

First run in the main app (2026-12-28, 433.92 MHz, noise and nearby transmitters): 31 s, 2,846 samples in 99 packets,
nothing lost, no overruns, count and CRC32 matched, buffer fill 33 of 4,096. After Stop the normal connection returned
in about 6 s and the app showed *Synced*.

Longer run (2026-12-28): 6 min 20 s, 42,844 samples in 1,115 packets, *Complete*: nothing lost, no overruns, buffer fill
35 of 4,096. The normal connection was back about 9 s after Stop. Memory use of the app over the run wasn't recorded.

Run with the `bt_bench` that supports an external CC1101 (`19b4e80`, 2026-12-28): the app uploaded the new FAP by
itself, then 60 s with 63,559 samples in 587 packets, *Complete*, buffer fill 55 of 4,096. The log doesn't show which
radio was used. The app uses the module when one answers and only the Flipper screen says so (*Ext radio on*).

Not tested yet: leaving the screen, background, Back on the Flipper and Bluetooth off and on; the hidden
card with Experimental functions off; the sample app's Live run after the code moved (the main app run stands in for
it, so its result screen and `.sub` saving haven't run on a phone since).

### Scope

The user opens a screen, taps Start and sees whether the samples from the Flipper arrive complete, until Stop.

- **Included:** installing and starting the FAP, receiving, continuous validation, live counters, a final verdict,
  and restoring the normal connection.
- **Not included:** decoding, signal plots, saving `.sub` files, choosing the frequency or modulation, streaming in the
  background, and encryption.

The Flipper side stays as it is: the same `bt_bench` FAP in the Live mode, protocol version 3, 243 B, HIGH priority.

### What differs from the benchmark

| | Benchmark | Main app screen |
|---|---|---|
| Length | 10 or 60 s | Until Stop |
| Validation | After the run, all packets kept in memory | Packet by packet, constant memory |
| Reconnecting | Done by `BenchNotifySession` | Done by `FConnectionService` |
| Options | Link, payload, priority, data | None |

### Screen

- **Place:** a new card in the **Tools** tab, next to the MIFARE Classic and infrared remote cards.
- **Visibility:** only with **Experimental functions** enabled in the settings (`enabled_experimental_functions`),
  because the stream isn't encrypted yet.

```
┌──────────────────────────────┐
│ ←  Sub-GHz live stream       │
├──────────────────────────────┤
│ Receiving        433.92 MHz  │
│ 00:01:12                     │
│                              │
│ ✓ No loss                    │
│ Samples       38,210         │
│ Rate          530 /s         │
│ Data          1.1 kB/s       │
│ Lost on Flipper      0       │
│ Lost over Bluetooth  0       │
│                              │
│ Not encrypted. Other Flipper │
│ features are paused.         │
│          [ Stop ]            │
└──────────────────────────────┘
```

States: Not connected → Ready → Preparing (install, start, switch the link) → Receiving → Finishing → Result, or Error
with a reason and Retry. Counters refresh twice a second, not with every packet.

### The normal connection

The Flipper has one connection, and during the stream it uses the FAP's own profile. RPC is therefore not available:
synchronization, file manager, emulation and widgets don't work until the stream ends.

`FConnectionService` in the main app reconnects by itself whenever the link drops. The sample app doesn't have this
service, so `BenchNotifySession` **can't be reused as it is**: both would fight for the connection.

1. Refuse to start while `SynchronizationApi.isSynchronizationRunning()`, and ask the user to wait.
2. Install the FAP if its MD5 differs, then start it with `NOTIFY`. If the Flipper refuses, the link stays as it is.
3. Call `FConnectionService.disconnect(force = true)`, which stops the automatic reconnecting. It only queues the
   request, so wait until the orchestrator reports Disconnected.
4. Connect to `Bench <name>`, subscribe and send Start.
5. At the end, in any case: Stop, wait for End, close the link, wait 3 s for the normal profile and call
   `forceReconnect()`.

- Step 5 must not be cancelled with the screen, so it runs in an application scope. Otherwise the user could be left
  without a connection until they tap Connect.
- If the user taps **Connect** on the Device tab during the stream, the orchestrator leaves Disconnected. The stream
  then ends, so that the two connections don't compete.
- If the app is killed, the link drops and the FAP restores the normal profile. The forced disconnect is kept only in
  memory, so the app connects normally after a restart.
- Leaving the screen or moving the app to the background stops the stream. The display stays on while receiving.

### Validation

Every packet is checked on arrival, outside the GATT callback, and then dropped:

| Check | Finds | Counted as |
|---|---|---|
| CRC32 of the packet | Damaged data | Lost over Bluetooth |
| Sequence number | Missing packets | Lost over Bluetooth |
| Sample index jumps, sequence doesn't | Full buffer or an overrun | Lost on the Flipper |
| Body is an index and whole varints | Errors in the format | Error, ends the stream |

- If both the sequence and the index jump, the lost samples count as lost over Bluetooth. The real cause can't be told.
- A repeated or late packet can't be added to the running CRC32 any more. It counts as an error. The benchmark has never
  received one over notifications.
- The CRC32 of all samples and their count are calculated continuously and compared with End. After a loss over Bluetooth
  they can't match, so the result then shows only the loss.
- Overruns are known only from End. Until then they show as samples lost on the Flipper.
- No packet for 5 s shows "No data". It isn't an error, because the protocol can't tell silence from a stalled Flipper;
  a lost link is reported by Android.

**Verdict:** *Complete* if End arrived with status OK, nothing was lost, there were no overruns, and count and CRC32 match.
*Incomplete* if anything was lost, with the numbers. *Unknown* if End never arrived.

### Modules

The main app must not depend on the sample app, and two copies of the protocol would drift apart. The shared part therefore
moves out of the sample into its own module, together with its tests:

| Module | Content |
|---|---|
| `components/subghzstream/link` | Protocol, GATT link, FAP with its installer and start. From the benchmark, used by both apps |
| `components/subghzstream/api` | `SubGhzStreamDecomposeComponent` and its factory |
| `components/subghzstream/impl` | Screen, view model, `StreamSession` (link switching), `StreamValidator` |

- Wiring: `settings.gradle.kts`, `instances/android/app/build.gradle.kts`, and in `toolstab/impl` a new
  `ToolsNavigationConfig`, a child of `ToolsDecomposeComponentImpl` and the card in `ComposableHub`.
  `MfKey32DecomposeComponent` is the pattern to follow.
- `StreamValidator` has no Android dependencies, so it is tested with the fixtures of the C host test.
- Bluetooth permissions are already in the manifest. The screen still has to check that they are granted.

### Steps

1. **Done:** the main app builds on the laptop with the memory limits from [Android app](#android-app), using the task
   `:instances:android:app:assembleDebug`. It took 3 minutes with most tasks already cached; a clean build takes longer.
2. **Done:** move the shared part into `subghzstream/link`. The sample app has to pass its tests and one Live run as before.
3. **Done:** `StreamValidator` with tests: complete stream, lost packet, gap on the Flipper, damaged and repeated packet, missing End.
4. **Done:** `StreamSession` with `FConnectionService`, tested with fakes: every exit ends with `forceReconnect()`.
5. **Done:** the screen, the card in Tools and the setting.
6. **In progress:** tests on the phone. Claude can drive the phone over USB, one step at a time, with a screenshot
   for approval after each. Close the sample app first, because both apps compete for the Flipper.

**Done when:**

- A 6 minute stream is *Complete* (**met**) and memory use doesn't grow (not measured).
- The normal connection returns, and synchronization works, after each of: Stop, leaving the screen, sending the app to the
  background, Back on the Flipper, and Bluetooth turned off and on.
- With experimental functions disabled, the app behaves as before.

### Limits and risks

- **Not encrypted:** anyone nearby can read the received signals, or connect to the Flipper before the phone does. Needs a
  solution before the screen leaves the experimental functions. The firmware offers pairing to custom profiles, but this
  hasn't been tried.
- **Firmware versions:** the bundled FAP is built for API 88.2 (firmware 1.5.1). Firmware with another major API version
  refuses it, and the screen has to say so. A wider release needs the FAP from the app catalog or one build per version.
- **Dense signals** above about 2,900 samples/s are unproven, see Results.
- **Installing over the official app:** a local build has the same ID (`com.flipperdevices.app`) but another signature, so
  Android refuses it while the official app is installed. Uninstalling that one deletes its data on the phone. The
  test phone doesn't have it.
- **One app at a time:** the sample app and the main app would compete for the same Flipper. Close one of them.

### Decisions (2026-12-28)

- The screen goes to the **Tools** tab.
- The first iteration may be **unencrypted**, behind Experimental functions and with a note on the screen.
- Test builds **keep the ID** `com.flipperdevices.app`, because the official app isn't installed on the test phone.
- `bt_bench` is reused. A dedicated FAP makes sense later, with encryption and selectable frequency.

## Known risks in the Android app

These matter for real streaming and are **not fixed**:

- `PeripheralResponseReader` launches a coroutine per message, so messages can arrive out of order.
  Streaming needs sequence numbers and reordering, or an ordered path.
- The Nordic BLE library (1.3.1) buffers 10 packets, drops the oldest, and ignores the SUSPEND overflow
  the app asks for. A slow collector would lose bytes in the middle of the RPC stream.
- Incoming data goes through a per-byte queue.
- `FProtobufMessageCollector` logs a warning for every unsolicited message, which costs time at
  streaming rates.

## Verification so far

| Check | Result |
|---|---|
| C protocol host test, `ufbt` build (SDK 1.5.1, API 88.2) | Pass |
| Unit tests on the desktop target: link 11, sample 20, main app screen 31 | Pass |
| detekt on the new modules and the Tools tab | Pass |
| detekt on the sample, sample APK build | Pass |
| Install, both links and reconnecting on a real Flipper and phone | Work |
| Reconnecting after the fix of the crash in `FBleApiImpl` | Worked 3 of 3 times |
| Main app debug build, one 31 s stream on the phone | Pass |
| Tests of the BLE transport changes | None exist |

The existing tests in `transport/ble/impl/src/androidUnitTest` are skipped by Gradle, which now
expects `androidHostTest`.

**Before a pull request:** the `wip` commit (`ede26792d`) contains `build.log` and local memory limits in
`gradle.properties`. Remove both, and finish the tests of the main app screen.

## Open questions

- What limits notifications to 17 kB/s, and would the 2M PHY help?
- How should streaming be paired and encrypted? Required before the main app screen stops being experimental.
- How does the streaming app get samples: its own CC1101 receiver, or a hook into the Sub-GHz app?
- Is the live buffer large enough for a dense signal on a bad link? It covers about 0.7 s of the busiest captures;
  the longest send measured with a full link and HIGH priority blocked for 51 ms, without it 144 ms.
- Which frequencies and modulations should be selectable?
- Should the FlipperZeroEmu emulator run protocol regression tests? It should be able to run the FAP and
  RPC over its emulated BLE, but it cannot measure throughput. It needs a small Python client.
