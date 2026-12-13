# Androp Gate 0 Probe

Androp is an investigation into whether a stock, non-rooted Android
device can talk to an Apple Mac over a candidate local bearer far
enough to complete the first steps of an AirDrop-like exchange:
seeing an Apple peer, establishing TLS, and exchanging an
`/Info` or `/Ask` request. This repository contains the throwaway
Gate 0 probe built to answer that question — it is not a file
transfer product — together with the final session report of the
two hardware sessions that ran it.

## Gate 0 outcome

**Gate 0 is not passed.** No path reached
`peer && TLS && INFO-or-ASK exchanged`, so the conclusion is
stop-at-report. The full evidence, attempt definition, and
per-path tables are in [GATE0_REPORT.md](GATE0_REPORT.md); the
summary below mirrors that report's verdict tiers without
extending them.

| Path | Valid attempts | Verdict |
|------|----------------|---------|
| `ble` | 2 | `partialOnly` |
| `hotspot` | 1 | `partialOnly` |
| `p2p` | 3 | `negativeConclusive` |
| `aware` | 3 | `negativeConclusive` |

- `ble`: Apple BLE advertisements were seen in quantity during
  valid scans, but no TLS or INFO/ASK exchange occurred.
- `hotspot`: in the single valid attempt, the owner's Mac — joined
  to the hotspot LAN — mDNS-resolved the probe's own responder
  service, but Finder never listed the device and no
  TLS/INFO/ASK exchange occurred.
- `p2p`: three discovery attempts saw zero peers.
- `aware`: three publish/subscribe cycles saw no peer.

The 2-session budget is exhausted. `p2p` and `aware` spent their
full valid-attempt budget, while valid-attempt budget remains
unspent for `ble` (one more valid scan) and `hotspot` (two more
valid attempts) — but no session remains in which to spend it.
Any continuation would be a new design decision, not a Gate 0
retry. Supplementary client-discovery attempts are not attributed
to any path verdict in the report.

## Architecture

- **Flutter/Dart UI and pure logic** (`lib/`). The operator UI
  (`lib/main.dart`, `lib/screens/probe_home_screen.dart`) drives
  each probe path through `ProbeBridge`
  (`lib/platform/probe_bridge.dart`). Pure Dart logic — device
  inventory modelling (`lib/inventory/device_inventory.dart`), BLE
  payload construction (`lib/ble/ble_payloads.dart`), Wi-Fi path
  state (`lib/wifi/wifi_path_state.dart`), and the Gate 0 verdict
  computation (`lib/gate/gate_verdict.dart`, `PathEvidence` /
  `verdictFor`) — is covered by the Dart test suite in `test/`.
- **Kotlin native host** (`android/app/src/main/kotlin/id/androp/probe/`).
  `MainActivity` and `ProbeChannel` host the platform work:
  inventory collection, BLE scanning/advertising, Wi-Fi Direct
  and Wi-Fi Aware discovery, the local-only hotspot, the
  AirDrop-like responder (`/Info` / `/Ask` over TLS) and client
  probe, and the JSON-lines probe log (`ProbeLog`).
- **Channels.** Dart and Kotlin communicate over a
  `MethodChannel` (`id.androp.probe/platform`) for commands and
  an `EventChannel` (`id.androp.probe/events`) for streamed
  probe events.
- **Mac-side tooling** (`tools/mac/`). The positive control and
  session capture scripts, plus the session runbook, live here;
  see [tools/mac/README.md](tools/mac/README.md).

## Prerequisites

- Flutter 3.50.1 (the tested version) and Temurin JDK 17 installed;
  dependencies resolve reproducibly from the committed
  `pubspec.lock`. Run Flutter commands with:

  ```bash
  export JAVA_HOME=$(/usr/libexec/java_home -v 17)
  export ANDROID_HOME="$HOME/Library/Android/sdk"
  ```

- Android SDK (via `ANDROID_HOME` above).
- An Android test device running stock Android without root, for
  testing. The probe is a normal APK and uses only public
  platform APIs.
- The owner's Mac as the Apple target, with AirDrop set to
  "Everyone for 10 minutes". This is a test-only receiver
  requirement: it is set manually in Finder, the 10-minute window
  expires, and it must be re-verified before any attempt counts
  (see the runbook linked below).

## Build and run the probe

Build and install the debug APK on the Android test device over
USB, exactly as in the Mac-side runbook:

```bash
flutter build apk --debug
adb install -r build/app/outputs/flutter-apk/app-debug.apk
```

The full session order — connecting the device over USB, setting
and re-verifying the Mac's AirDrop discoverability, running the
positive control, starting the session capture, and driving the
probes — is documented in
[tools/mac/README.md](tools/mac/README.md). Follow that runbook
rather than improvising a session; attempts made without its
preconditions met are invalid trials, recorded as evidence but
never counted.

Pull the probe log from the app cache after each path (and at the
end of the session), exactly as the runbook states:

```bash
adb shell run-as id.androp.probe cat cache/probe-log.jsonl > <evidence-dir>/probe-log-session.jsonl
```

Raw captures and pulled logs are session evidence: keep them in a
local, git-ignored evidence directory outside the repository and
never commit them.

## Probe operations per path

Drive the probes from the Flutter UI on the Android test device,
using the visible button labels:

1. **Setup:** `Request permissions`, then `Collect inventory`.
2. **BLE (`ble`):** `Start BLE scan` (watch for Apple-manufacturer
   advertisements), then `Start BLE advertise`; stop both with
   `Stop BLE scan` and `Stop BLE advertise`. Bluetooth must be on
   before a scan counts as an attempt.
3. **Wi-Fi Direct and Wi-Fi Aware (`p2p`, `aware`):**
   `Discover Wi-Fi Direct peers`, `Publish Wi-Fi Aware service`,
   `Subscribe to Wi-Fi Aware service`; `Stop Wi-Fi paths` when
   done.
4. **Hotspot + responder (`hotspot`):** `Start local-only hotspot`,
   then — once `HOTSPOT_STARTED` reports a gateway — `Start
   Responder` (it binds to the hotspot gateway). A valid attempt
   requires its preconditions met before the path is exercised:
   the Mac joined to the hotspot, a verified gateway `ping`, and
   the responder freshly started for that attempt. Stop with
   `Stop Responder` / `Stop local-only hotspot`.
5. **Client discovery (supplementary, not a fifth path):**
   `Probe Discovered AirDrop` mDNS-resolves `_airdrop._tcp`, then
   TLS-connects and requests `/Info`.

Each path gets at most 3 attempts within at most 2 sessions for
the Gate 0 probe. Verdicts are computed with the Dart `verdictFor`
function from the pulled log plus the Mac capture — never
hand-computed — as described in the runbook. A path with no
`ProbeLog` event at all is an invalid session, not a negative
result.

## Safety and limitations

- **Throwaway probe, not a transfer product.** This code exists
  to answer the Gate 0 question within a bounded attempt budget.
  It implements no general file-transfer feature, and Gate 0 did
  not pass, so no follow-on product work is implied by this
  repository.
- **No root, no bridge, no credential extraction.** The probe
  runs as a normal APK on a stock Android test device. It does
  not root the device, bridge between networks, or extract
  credentials. The ephemeral hotspot passphrase is never written
  to the persisted probe log; it is delivered transiently to the
  operator UI only, and must never be copied into any file that
  could be committed.
- **"Everyone for 10 minutes" is test-only.** That AirDrop
  discoverability setting on the owner's Mac is a manual,
  time-limited testing requirement, re-verified before every
  counted attempt. The Mac-side scripts never change AirDrop
  settings; the positive control only reads the discoverable
  mode.
- **Evidence stays local.** Session reports cite event names,
  counts, and verdict tiers only — no device serials or model
  names, hostnames, network names or passwords, or raw addresses.
  Raw captures and logs stay in a local, git-ignored evidence
  directory.
- **Claims are bounded by the report.** Nothing here should be
  read as a success claim beyond `GATE0_REPORT.md`: `ble` and
  `hotspot` reached `partialOnly`, and `p2p` and `aware` were
  conclusively negative within the valid-attempt budget.

## Project structure

```text
lib/                    Flutter UI and pure Dart logic
  main.dart             App entry point
  screens/              Probe operator UI
  platform/             ProbeBridge (Method/EventChannels)
  inventory/            Device inventory model
  ble/                  BLE payload construction
  wifi/                 Wi-Fi path state
  gate/                 Gate 0 verdict computation
android/                Kotlin native host (probe paths, channels, log)
test/                   Dart unit/widget tests for the pure logic and UI
tools/mac/              Positive control, session capture, session runbook
GATE0_REPORT.md         Final Gate 0 session report and verdicts
README.md               This file
LICENSE                 MIT license
pubspec.yaml            Flutter project and dependency declaration
pubspec.lock            Pinned dependency resolution
```

## Verification

The probe test suites must pass before committing session
artifacts (from `tools/mac/README.md` and `GATE0_REPORT.md`):

```bash
bash -n tools/mac/positive-control.sh tools/mac/capture-session.sh
flutter test
(cd android && ./gradlew :app:testDebugUnitTest)
flutter analyze
flutter build apk --debug
```

## License

This project is licensed under the MIT License — see
[LICENSE](LICENSE). Declared dependencies in `pubspec.yaml` and
the BouncyCastle Gradle dependencies in
`android/app/build.gradle.kts` remain under their own licenses.
No third-party OpenDrop code was copied: the
AirDrop-like responder/client probe is an original
reimplementation against the observed wire protocol, and no Apple
proprietary code was copied.
