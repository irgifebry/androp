# Mac-side Gate 0 probe session runbook

This runbook covers the Mac side of an Androp Gate 0 probe session:
the positive control, the session capture, the order of probe steps
on the Android test device, and how the results are turned into a
verdict. All committed text (this runbook, the scripts, and
`GATE0_REPORT.md`) stays in English and refers only to the "Android
test device" and the "owner's Mac" — never to a device serial, a
specific device model or SoC, or the Mac's hostname or proper
device name. Raw captures and pulled logs are session evidence and
must stay in a local, git-ignored evidence directory; they are
never committed.

## Prerequisites

- Flutter and Temurin JDK 17 installed. Run Flutter commands with:

  ```bash
  export JAVA_HOME=$(/usr/libexec/java_home -v 17)
  export ANDROID_HOME="$HOME/Library/Android/sdk"
  ```

- The probe APK (debug build) installed on the Android test device
  over USB:

  ```bash
  flutter build apk --debug
  adb install -r build/app/outputs/flutter-apk/app-debug.apk
  ```

## Session order

1. **Connect the Android test device over USB.** `adb devices`
   must list the device in state `device` (not `unauthorized`).
   Re-verify at the start of every session; do not assume a fused
   or previously authorized device is still attached.

2. **Set AirDrop on the owner's Mac to "Everyone for 10 minutes".**
   This is a manual GUI action (Finder → AirDrop → Everyone for
   10 minutes); it cannot be done non-interactively. The 10-minute
   window expires — re-verify with the positive control (step 3)
   before counting any path attempt, and re-run the positive
   control whenever the window may have expired.

3. **Run the positive control.** It must print `POSITIVE_CONTROL_OK`
   and exit 0 before any path attempt counts:

   ```bash
   tools/mac/positive-control.sh
   ```

   The control passes only when `awdl0` reports `status: active`,
   the AirDrop discoverable mode reads `Everyone`
   (`defaults read com.apple.sharingd DiscoverableMode` — a read
   only; the script never changes AirDrop settings), and the
   `sharingd` log is readable. A 10-second `_airdrop._tcp` browse
   is kept inside the script only as a non-gating diagnostic: a
   Mac does not reliably list its own AirDrop service to a
   same-host `dns-sd` browse, so self-browse must never fail the
   control. No path attempt made without a passing positive
   control is evidence of anything except an inconclusive
   session.

4. **Start the session capture** in a separate terminal, pointed
   at a local evidence directory outside the repository (or in a
   git-ignored subdirectory):

   ```bash
   tools/mac/capture-session.sh <evidence-dir>
   ```

   It records the `_airdrop._tcp` mDNS browse and a stream of the
   `sharingd` log into `<evidence-dir>` until Ctrl-C. It reads no
   credentials. Stop it with Ctrl-C when the session ends.

5. **Drive the probes from the Flutter UI** on the Android test
   device (the visible English button labels), in this order:

   1. `Request permissions`, then `Collect inventory`.
   2. BLE: `Start BLE scan` (watch for Apple-manufacturer
      advertisements), then `Start BLE advertise`; stop both
      (`Stop BLE scan`, `Stop BLE advertise`) when done.
   3. Wi-Fi Direct and Wi-Fi Aware: `Discover Wi-Fi Direct peers`,
      `Publish Wi-Fi Aware service`, `Subscribe to Wi-Fi Aware
      service`; `Stop Wi-Fi paths` when done.
   4. Hotspot + responder: `Start local-only hotspot`, then — once
      `HOTSPOT_STARTED` reports a gateway IP — `Start Responder`
      (it binds to the hotspot gateway). Joining the Mac to the
      hotspot is a **separate negative control**, not part of the
      responder attempt: before any responder attempt over the
      hotspot, verify `ping` reaches the gateway IP. If the ping
      fails, the attempt does not count as a responder attempt.
      A valid attempt requires its preconditions met before the
      path is exercised: Bluetooth on for BLE, and for a hotspot
      responder attempt the Mac joined to the hotspot, a verified
      gateway ping, and the responder freshly started for that
      attempt. Trials run with preconditions unmet are invalid
      trials — recorded as evidence, never counted as attempts —
      and picker/UI observations without a fresh responder start
      are continuations of the current attempt, not new attempts.
      `Stop Responder` / `Stop local-only hotspot` when done.
      The ephemeral hotspot passphrase is never written to the
      persisted probe log: `HOTSPOT_STARTED` carries only `ssid`,
      `gatewayIp`, and `interfaces`. The passphrase is delivered
      transiently to the operator UI as an unpersisted
      `HOTSPOT_PASSPHRASE` event (in-memory only) — read it from
      the on-screen event list at session time to join the Mac,
      and never copy it into any file that could be committed.
   5. Client discovery: `Probe Discovered AirDrop` (mDNS-resolve
      `_airdrop._tcp`, TLS connect, `GET /Info`).

6. **Attempts budget.** Each path (`ble`, `p2p`, `aware`,
   `hotspot`) gets at most 3 attempts within at most 2 sessions
   for the Gate 0 probe. A path with no `ProbeLog` event at all is
   an invalid session (re-run it), not a negative result — an
   empty verdict cell is never acceptable.

## Pulling the probe log

After each path (and at the end of the session), pull the JSON-lines
probe log from the app cache (debug builds are debuggable):

```bash
adb shell run-as id.androp.probe cat cache/probe-log.jsonl > <evidence-dir>/probe-log-session.jsonl
```

Key event names by path:

- BLE: `BLE_SCAN_STARTED`, `BLE_APPLE_SEEN`, `BLE_SCAN_STOPPED`,
  `BLE_ADVERTISE_STARTED`, `BLE_*_FAILED`.
- Wi-Fi Direct / Aware: `P2P_PEERS`, `AWARE_PUBLISH_STARTED`,
  `AWARE_PEER_SEEN`, `WIFI_PATH_UNSUPPORTED`.
- Hotspot: `HOTSPOT_STARTED`, `HOTSPOT_FAILED`,
  `WIFI_PATH_UNSUPPORTED`.
- Responder: `RESPONDER_STARTED`, `RESPONDER_TLS_ESTABLISHED`,
  `RESPONDER_INFO`, `RESPONDER_ASK`, `RESPONDER_FAILED`.
- Client: `CLIENT_INFO_OK`, `CLIENT_INFO_FAILED`.

## Computing the verdict

Fill one `PathEvidence` (Dart, `lib/gate/gate_verdict.dart`) per
path from the pulled log plus the Mac capture — `applePeerSeen`,
`tlsEstablished`, `infoOrAskExchanged`, `positiveControlPassed`,
`attempts`, and `qualification` (a normal APK for every probe path
here) — and compute the verdict with the Dart `verdictFor`
function, using the exact session values. Do not hand-compute:
run `verdictFor` through a throwaway `flutter test` carrying the
exact session values, or read the verdict from the probe UI if it
displays one. State in the report which method was used.

Evidence mapping used for the paths:

- `applePeerSeen`: `BLE_APPLE_SEEN` for `ble`; an Apple peer in
  `P2P_PEERS` / `AWARE_PEER_SEEN` for `p2p` / `aware`
  (`WIFI_PATH_UNSUPPORTED` alone is not a peer sighting);
  `RESPONDER_TLS_ESTABLISHED` remote peer or a resolved
  `_airdrop._tcp` service for `hotspot` — that resolution is a
  generic Apple-device mDNS resolution of the probe's own service
  from the Mac, not a `sharingd` peer sighting; for the client
  probe, a resolved service counts as the peer sighting.
- `tlsEstablished`: `RESPONDER_TLS_ESTABLISHED` for `hotspot`;
  a completed TLS handshake in the client probe (a
  `CLIENT_INFO_OK`, or a `CLIENT_INFO_FAILED` that still carries
  a leaf-certificate fingerprint from a completed handshake).
- `infoOrAskExchanged`: `RESPONDER_INFO` / `RESPONDER_ASK` for
  `hotspot`; `CLIENT_INFO_OK` (HTTP status received over TLS)
  for the client probe.

The session report (`GATE0_REPORT.md` at the repository root)
tabulates, per path, the positive control, attempts, key events,
the `PathEvidence` values, and the `verdictFor` result, and ends
with either `passProvisionalMac` plus the deciding path, or a
stop-at-the-report conclusion. It cites event names, counts, and
verdict tiers only — no raw addresses, fingerprints, service
names, serials, model names, or hostnames.

## Verification

Before committing session artifacts, the probe test suites must
pass:

```bash
bash -n tools/mac/positive-control.sh tools/mac/capture-session.sh
flutter test
(cd android && ./gradlew :app:testDebugUnitTest)
flutter analyze
flutter build apk --debug
```
