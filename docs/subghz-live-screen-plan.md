# Sub-GHz live stream screen in the main app

**Goal:** a screen in the Tools tab that receives the live stream from the Flipper and shows whether it is complete.
**Not included:** decoding, plots, saving files, frequency choice, background streaming, encryption.
**Agreed:** behind Experimental functions, with a "not encrypted" note; app ID stays; `bt_bench` stays unchanged.

## 0. Before coding
- You check the installed main app: connect, sync, reconnect, Bluetooth off and on. Any failure is fixed first.
- Commit the updated `docs/subghz-ble-streaming.md`.

## 1. Shared module `components/subghzstream/link`
- Move the protocol, notification link, FAP and its installer out of the sample app, with their tests.
- Keep benchmark-only code (options, statistics, RPC link, `.sub` saving) in the sample app.
- Check: tests, detekt, both apps build, and one clean 10 s Live run by you in the sample app.

## 2. `StreamValidator` in `components/subghzstream/impl`
- Checks each packet on arrival: CRC, sequence, sample index, varints. Keeps counters, not packets.
- Separates samples lost on the Flipper from those lost over Bluetooth; compares count and CRC32 with End.
- Tests: complete stream, lost packet, gap, damaged packet, repeated packet, missing End, failed status.

## 3. `StreamSession`
- Refuses to start during synchronization; installs the FAP if needed and starts it.
- Pauses automatic reconnecting with `FConnectionService.disconnect(force = true)`, then connects to `Bench <name>`.
- Always ends with Stop, End, closing the link and `forceReconnect()`, even if the screen is gone.
- Ends the stream if the user taps Connect on the Device tab.
- Tests with fakes: normal stop, refused start, lost link, cancelled screen.

## 4. Screen and wiring
- `subghzstream/api` and the screen: states, counters twice a second, verdict, errors with Retry.
- Card in the Tools tab, visible only with Experimental functions; navigation like `MfKey32`.
- Display stays on while receiving; leaving the screen or the app stops the stream.

## 5. Test on the phone (I install, you operate)
- 10 minutes of noise and weather sensors: verdict Complete, memory use stable.
- Connection and sync return after: Stop, leaving the screen, background, Back on the Flipper, Bluetooth off and on.
- With Experimental functions off, the card is hidden and the app works as before.
- Signals above about 2,900 samples/s stay unproven without a second transmitter.

## Working rules
- One Gradle build at a time, with the laptop's memory limits.
- One local commit after each step that passes its checks. Nothing is pushed.
- Results go into `docs/subghz-ble-streaming.md` at the end.
