# Live Sub-GHz RAW streaming over BLE: design

Status on 2026-12-28: measured on one phone. **Notifications reach 17.0 kB/s for 60 s with the radio on
and pass the 15 kB/s target.** RPC indications reach 8.7 kB/s and miss it. **Live streaming of received
samples works without loss for 60 s**, at up to 2,935 samples/s in the busiest second. Speeds marked as calculated are the estimates made before the measurements.

## Goal

Stream Sub-GHz RAW samples from a Flipper Zero to the Android app live, over Bluetooth.

1. **Analysis** of the BLE path in the app and the firmware. Done.
2. **Benchmark** of real Flipper → phone throughput. Done for one phone, see Results.
3. **Streaming** of real samples over notifications. Works in the benchmark, see Live mode.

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

```
Android sample app                          Flipper
  start bt_bench.fap with "RPC"    ──────▶  main thread: GUI, commands
  DataExchange: Start              ──────▶  starts the streamer thread
  BenchStats                       ◀──────  Data, Data, Data, ...
  DataExchange: Stop               ──────▶  joins the streamer
  BenchResult                      ◀──────  End (the Flipper's own report)
```

### Flipper app (`~/git/bt_bench`, separate repository)

Installed at `/ext/apps/Bluetooth/bt_bench.fap`. Three sources of data:

- **Pattern:** generated data, as fast as possible. Measures the maximum speed.
- **Replay:** `/ext/apps_data/bt_bench/replay.sub`, packed as varints and sent in real time, looped
  until Stop. `max lag` shows how far sending fell behind the signal.

- **Live:** samples received by the radio, only with notifications. See Live mode.

**Radio RX** optionally keeps the internal CC1101 receiving (433.92 MHz, OOK 650 kHz) as extra load.
Outside the Live mode those samples are counted, not sent.

Threading rules:

- The streamer runs at **low priority**. All RPC senders share one mutex, so a higher priority could
  starve RPC replies and leave Stop stuck behind our own data.
- When the session closes, the main thread joins the streamer **before** clearing the RPC callback.
  That keeps the session alive while the streamer may still use it.

### Notification mode

The phone starts the FAP with the argument `NOTIFY`. After 1 s the FAP replaces the serial profile, which
ends RPC and drops the connection. The phone then connects to the new profile:

- Name `Bench <flipper name>`, its own MAC address, **no pairing and no encryption** (test data only).
- Service `b5be0001-7c1e-4b1a-9f3d-5a1c0de0b5b5`; Data `b5be0002-…` (notify, up to 243 B);
  Command `b5be0003-…` (write with response).
- The FAP restores the normal profile on every exit: Back, phone disconnect, or no phone within 60 s.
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
- A 60 s run **passes** without missing packets, gaps, dropped samples and overruns, and if count and CRC32 match.
- Data isn't encrypted, so anyone nearby can read the received signals during a run.

### Installation

The sample app bundles `bt_bench.fap` (`composeResources/files/`) and installs it over RPC when the MD5 on
the Flipper differs. After changing the FAP, copy it there and rebuild the app.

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

The benchmark is a screen of the connection sample app, not of the main app.

- `FSerialLinkApi` (`transport/common/api`) requests BALANCED or HIGH priority and reads the MTU and PHY.
  Only the BLE transport implements it; `FSpeedFeatureApi.getLinkApi()` exposes it.
- Nothing requests a priority by default, so normal connections behave as before.
- `screens/benchmark/` in `sample/shared`: `BenchFlipperClient` (RPC), `BenchProtocol` (parsing),
  `BenchStats` (measurement), `BenchmarkViewModel` (run flow).
- `PingViewModel` ignores `DataExchange` messages, so the stream doesn't flood its log.

A run: request the priority → start the FAP → wait 3 s for the link to settle → Start → receive →
Stop → wait for End → wait 0.5 s for late packets → result.

### What is measured

| Value | Definition |
|---|---|
| Speed | Bytes of `DataExchange` payload between the first and last packet, excluding the first packet |
| Missing | Packets the Flipper reports in End, minus the unique valid ones received |
| Corrupted | CRC mismatch; also counted as missing |
| Reordered, duplicated | From sequence numbers; they don't fail a run |
| Jitter | Median and p99 of delivery delay above the fastest packet; not absolute latency |

A run **fails** if End never arrives, its status isn't OK, or packets are missing or corrupted.
Otherwise only 60 s Pattern runs get a verdict, and they **pass** at 15,000 B/s or more.

## Test plan

| # | Mode | Priority | Payload | Time | Radio |
|---|---|---|---|---|---|
| 1 | Pattern | As is | All | 10 s | Off |
| 2 | Pattern | HIGH | All | 10 s | Off |
| 3 | Pattern | HIGH | 400 B | 60 s | Off |
| 4 | Pattern | HIGH | 400 B | 60 s | On |
| 5 | Replay | HIGH | 400 B | 60 s | On |

Run 1 comes first: after HIGH has been requested, "As is" keeps it until reconnecting.

Android has no public API for the connection interval. Read it from the Flipper log
(`ufbt cli`, then `log info`), line `Connection parameters: Connection Interval`.

### Results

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

### Live results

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
- **Not proven:** the 4,700–5,900 samples/s of the busiest captures. That needs a second transmitter.

### Not tested yet

- Live signals above about 2,900 samples/s, Replay, other phones, longer distance, and runs over 60 s.
- Pressing Back on the Flipper or turning off the phone's Bluetooth during a run.

## Known risks in the Android app

These matter for real streaming and are **not fixed**:

- `PeripheralResponseReader` launches a coroutine per message, so messages can arrive out of order.
  Streaming needs sequence numbers and reordering, or an ordered path.
- The Nordic BLE library (1.3.1) buffers 10 packets, drops the oldest, and ignores the SUSPEND overflow
  the app asks for. A slow collector would lose bytes in the middle of the RPC stream.
- Incoming data goes through a per-byte queue.
- `FProtobufMessageCollector` logs a warning for every unsolicited message, which costs time at
  streaming rates.

Fixed: `FBleApiImpl` reported the connection from its constructor, before the fields of `FBleApiWithSerial` were set.
Another thread could use it too early, which crashed the sample app with a `NullPointerException` after a reconnect.

## Verification so far

| Check | Result |
|---|---|
| C protocol host test, `ufbt` build (SDK 1.5.1, API 88.2) | Pass |
| Benchmark unit tests (30, desktop target) | Pass |
| detekt on the sample, sample APK build | Pass |
| Install, both links and reconnecting on a real Flipper and phone | Work |
| Reconnecting after the fix of the crash in `FBleApiImpl` | Worked 3 of 3 times |
| Main app build | Not run |
| Tests of the BLE transport changes | None exist |

The existing tests in `transport/ble/impl/src/androidUnitTest` are skipped by Gradle, which now
expects `androidHostTest`.

## Open questions

- What limits notifications to 17 kB/s, and would the 2M PHY help?
- How should real streaming be paired and encrypted?
- How does the streaming app get samples: its own CC1101 receiver, or a hook into the Sub-GHz app?
- What happens when the link stalls: how much to buffer on the Flipper, and what to drop?
- Should the FlipperZeroEmu emulator run protocol regression tests? It should be able to run the FAP and
  RPC over its emulated BLE, but it cannot measure throughput. It needs a small Python client.
