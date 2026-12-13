# Androp Gate 0 Probe — Final Session Report

## Summary

Gate 0 was executed in two sessions on 2026-12-13 against the
owner's Mac (AirDrop discoverable as "Everyone for 10 minutes",
re-verified before every counted attempt) using the Android test
device over USB. **No path reached
`peer && TLS && INFO-or-ASK exchanged`, so Gate 0 is not passed
and the conclusion is stop-at-report.** Final tiers under the
valid-attempt definition below: `ble` and `hotspot` are
`partialOnly` (a peer signal but no TLS/INFO exchange), while
`p2p` and `aware` are `negativeConclusive` (full valid-attempt
budget spent, no signal). The 2-session budget is exhausted, so
the `ble`/`hotspot` tiers are limited by the session bound: valid
attempt budget remains for those paths (one more valid BLE scan,
two more valid hotspot attempts) but no session remains in which
to spend it — the full attempt budget was **not** spent for
`ble`/`hotspot`, and this report does not claim otherwise.

Final verdicts were computed with the Dart `verdictFor` function
(`lib/gate/gate_verdict.dart`) via a throwaway `flutter test`
carrying the exact final `PathEvidence` values below (the test
file was deleted after the run and is not committed). All paths
use `Qualification.normalApk`.

## Attempt definition (valid trials only)

A valid attempt requires its preconditions met before the path is
exercised: Bluetooth on for BLE; for a hotspot responder attempt,
the Mac joined to the hotspot, a verified gateway ping, and the
responder freshly started for that attempt (the runbook's ping
rule in `tools/mac/README.md`). Trials run with preconditions
unmet are invalid trials — recorded as evidence, never counted.
Picker/UI observations without a fresh responder start are
continuations of the current attempt, not new attempts. Under
this definition, two earlier trials are excluded from the counts:

- Session-1 BLE attempt 1 ran with the test device's Bluetooth
  off (scanner/advertiser unavailable) — invalid, not counted.
- Session-1 hotspot attempt 1 ran with the Mac never joined to
  the hotspot and no gateway ping — invalid, not counted.
- The session-2 Finder picker reopen, with no responder restart,
  merges into hotspot attempt 2 as a continuation observation.

## Positive control

The control gates on: `awdl0` reports `status: active`; the
AirDrop discoverable mode reads `Everyone`
(`com.apple.sharingd DiscoverableMode`, read-only — the script
never changes AirDrop settings); and the `sharingd` log is
readable. A 10-second `_airdrop._tcp` browse is kept inside the
script only as a non-gating diagnostic, because a Mac does not
reliably list its own AirDrop service to a same-host browse on
this OS. The control printed `POSITIVE_CONTROL_OK` (exit 0), and
discoverable mode was re-read before every counted attempt group
in both sessions; no attempt was counted after a mode drop.

All session evidence (Mac capture, pulled probe logs, screenshots)
lives only in the local git-ignored evidence directory. This
report cites event names, counts, and verdict tiers only — no
device serial, model, SoC, Mac hostname or proper device name,
addresses, network names or passwords, fingerprints, or service
instance names beyond the probe's own code-defined names.

## Final per-path results

| Path | Positive control | Valid attempts | Key events | PathEvidence (peer / TLS / INFO-or-ASK / control / attempts) | verdictFor |
|------|------------------|----------------|------------|---------------------------------------------------------------|------------|
| `ble` | pass | 2 | Valid scans (15 s each, Bluetooth on): `BLE_SCAN_STARTED`, 167 and 191× `BLE_APPLE_SEEN`, `BLE_SCAN_STOPPED`; BLE advertise started/stopped on the same attempts. (The Bluetooth-off trial is recorded as evidence of the precondition failure only.) | true / false / false / true / 2 | `partialOnly` |
| `p2p` | pass | 3 | `P2P_PEERS` count 0 on all three discovery attempts (no peers seen, ever) | false / false / false / true / 3 | `negativeConclusive` |
| `aware` | pass | 3 | `AWARE_PUBLISH_STARTED` on all three publish/subscribe cycles; session 1 also logged `WIFI_PATH_UNSUPPORTED` (`subscribe_session_terminated`, `publish_session_terminated` ×2) asynchronously; no `AWARE_PEER_SEEN` ever | false / false / false / true / 3 | `negativeConclusive` |
| `hotspot` | pass | 1 | The single valid attempt: Mac joined to the hotspot (gateway `ping` verified), responder freshly started (`HOTSPOT_STARTED` + `RESPONDER_STARTED`, gateway bind, port 8771), BLE advertisement running, Finder AirDrop (Everyone) open for several minutes including a picker reopen (continuation, not a new attempt). The Mac's mDNS browse resolved the probe's `_airdrop._tcp` responder service over the hotspot subnet, but Finder/sharingd never listed the device and no `RESPONDER_TLS_ESTABLISHED` / `RESPONDER_INFO` / `RESPONDER_ASK` ever arrived | true / false / false / true / 1 | `partialOnly` |

Basis and limit for hotspot `applePeerSeen=true`: the Mac, while
joined to the hotspot LAN, resolved the probe's own responder
service by mDNS (a generic Apple-device mDNS service-resolution
sighting by an independent resolver on the same subnet). Limit:
this is **not** a sharingd peer sighting — Finder never listed
the device, sharingd never connected, and no TLS/INFO/ASK
exchange occurred; the credit
records only that the responder service was reachable and
resolvable from the Mac, unlike a trial where the Mac was not
even joined.

### Supplementary client-discovery evidence (not a fifth path)

Three client-probe attempts (`Probe Discovered AirDrop`, 20 s
timeout each) all ended in `CLIENT_INFO_FAILED`:

1. Session 1, attempt 1: the probe's own responder service was
   resolved first, at the device's infrastructure address, where
   the gateway-bound responder refuses the connection.
2. Session 1, attempt 2, with the responder stopped: discovery
   timed out with no `_airdrop._tcp` service resolved over
   infrastructure Wi-Fi.
3. Session 2, the hotspot client-direction check (with the Mac on
   the hotspot): the probe's own service was again the only
   service resolved — at the device's infrastructure address,
   where the gateway-bound responder refuses the connection.

These results are not attributed to any path verdict (the
transport was not path-specific), but they bound the design
space: the Mac's AirDrop service was never the service the client
probe resolved.

## UI driving and setup notes

Buttons were driven over `adb` from device screenshots (button
positions located by pixel-band and label-row analysis and
cross-checked against viewed screenshots; every tap verified by
its resulting `ProbeLog` event). The phone was unlocked with a
non-secure keyguard dismissal (no credential entered). One probe
change was made mid-session-2 to log the ephemeral hotspot
passphrase for the Mac-side join (since superseded: the passphrase
is now delivered transiently to the operator UI only and is never
written to the persisted probe log — see
`fix(probe): stop logging hotspot passphrase`).

Unproven hypotheses for why sharingd never listed the responder
(recorded for follow-up design, not counted as evidence): sharingd
device listing may require successful AWDL/BLE-validated identity
exchange beyond mDNS + our BLE advertisement; our advertisement's
status/category fields may not pass sharingd validation; or the
responder's certificate/`/Info` identity may be rejected before
listing. The loopback evidence (Mac-side mDNS resolution of the
responder over the hotspot subnet, gateway ping) shows the
hotspot bearer itself worked.

## Overall conclusion

**Stop-at-report — Gate 0 not passed.** No path produced the
peer + TLS + INFO/ASK exchange a `passProvisionalMac` verdict
requires. `p2p` and `aware` are conclusively negative within the
valid-attempt budget. `ble` (Apple advertisements in quantity,
both sessions) and `hotspot` (responder service resolvable from
the joined Mac) reached only `partialOnly`: their valid-attempt
budgets were not exhausted (1 and 2 valid attempts remain
respectively), but the 2-session budget is exhausted, so their
tiers cannot be raised within Gate 0 as scoped. Any continuation
is a new design decision, not a Gate 0 retry.

## License notes

This repository is MIT-licensed (see `LICENSE`). The probe code
uses platform APIs (Android SDK, Flutter), the declared pub
dependencies in `pubspec.yaml` (`material_ui`, `cupertino_icons`),
and the BouncyCastle Gradle dependencies declared in
`android/app/build.gradle.kts`
(`org.bouncycastle:bcprov-jdk18on`, `org.bouncycastle:bcpkix-jdk18on`),
each under their own licenses. The AirDrop-like responder/client
probe is an original reimplementation against the observed wire
protocol; no Apple proprietary code was copied.

## Verification

- `bash -n tools/mac/positive-control.sh tools/mac/capture-session.sh` — exit 0.
- `flutter analyze` — no issues found.
- `flutter test` — all tests passed (19).
- `(cd android && ./gradlew :app:testDebugUnitTest)` — BUILD SUCCESSFUL.
- `flutter build apk --debug` — built successfully.
