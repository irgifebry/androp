# Androp Gate 0 Probe — Session Report

## Summary

Gate 0 session 1 was executed on 2026-12-13 against the owner's Mac
with AirDrop discoverable as "Everyone for 10 minutes", using the
Android test device over USB. **No path reached
`passProvisionalMac`. The BLE path reached a partial signal only;
the other paths are inconclusive because their attempt budget was
not exhausted. Gate 0 conclusion: stop at this report for now —
session 2 of 2 remains available for the remaining attempts listed
at the end.**

Verdicts were computed with the Dart `verdictFor` function
(`lib/gate/gate_verdict.dart`) via a throwaway `flutter test`
carrying the exact session `PathEvidence` values below (the test
file was deleted after the run and is not committed). All paths use
`Qualification.normalApk`.

## Positive control

The positive control gates on three conditions (amended after
session-1 pre-checks showed that a same-host mDNS self-browse does
not reliably list the Mac's own `_airdrop._tcp` service on this OS,
so self-browse is kept inside the script only as a non-gating
diagnostic):

1. `awdl0` reports `status: active` — pass.
2. `defaults read com.apple.sharingd DiscoverableMode` is
   `Everyone` (read-only check; the script never changes AirDrop
   settings) — pass before every counted attempt.
3. The `sharingd` unified log is readable — pass.

`tools/mac/positive-control.sh` printed `POSITIVE_CONTROL_OK`
(exit 0). Discoverable mode was re-read before each attempt group;
every counted session-1 attempt started while the mode was still
`Everyone`.

Session evidence (Mac capture, pulled probe logs, screenshots) is
stored only in the local git-ignored evidence directory and is not
committed. This report cites event names, counts, and verdict tiers
only — no device serial, model, SoC, Mac hostname or proper device
name, addresses, SSIDs, fingerprints, or service instance names.

## Per-path results

| Path | Positive control | Attempts | Key events | PathEvidence (peer / TLS / INFO-or-ASK / control / attempts) | verdictFor |
|------|------------------|----------|------------|---------------------------------------------------------------|------------|
| `ble` | pass | 2 (scan) + 2 (advertise) | Attempt 1: `BLE_SCAN_FAILED` (`bluetooth_le_scanner_unavailable`), `BLE_ADVERTISE_FAILED` (`bluetooth_le_advertiser_unavailable`) — the test device's Bluetooth was off. Bluetooth was then enabled on the test device. Attempt 2 (15 s scan): `BLE_SCAN_STARTED`, 167×`BLE_APPLE_SEEN`, `BLE_SCAN_STOPPED`; `BLE_ADVERTISE_STARTED`, `BLE_ADVERTISE_STOPPED` | true / false / false / true / 2 | `partialOnly` |
| `p2p` | pass | 1 | `P2P_PEERS` with count 0 (no peers seen) | false / false / false / true / 1 | `inconclusive` |
| `aware` | pass | 1 | `AWARE_PUBLISH_STARTED`, then `WIFI_PATH_UNSUPPORTED` (`subscribe_session_terminated`), `WIFI_PATH_UNSUPPORTED` (`publish_session_terminated`, ×2); no peer seen | false / false / false / true / 1 | `inconclusive` |
| `hotspot` | pass | 1 | `HOTSPOT_STARTED`, `RESPONDER_STARTED` on the hotspot gateway (port 8771); no `RESPONDER_TLS_ESTABLISHED`, `RESPONDER_INFO`, or `RESPONDER_ASK` — the Mac did not join the hotspot in this session, so the responder had no peer to serve | false / false / false / true / 1 | `inconclusive` |

Notes on attempt counting: for `ble`, attempts are scan attempts
(advertise attempts mirror them: 1 failed + 1 started/stopped). For
`aware`, one attempt is one publish/subscribe cycle. Every path
produced `ProbeLog` events, so every session counted is valid — no
path is reported negative on an empty log.

### Supplementary client-discovery evidence (not a fifth path)

Two client-probe attempts (`Probe Discovered AirDrop`, 20 s
timeout each) ran inside the same window and produced
`CLIENT_INFO_FAILED` both times:

1. The probe resolved the probe's own responder service (same
   device) at the device's infrastructure-Wi-Fi address and was
   refused: the responder was bound to the hotspot gateway address
   only, so the infrastructure address refused the connection.
2. With the responder stopped, discovery timed out with no service
   resolved: no `_airdrop._tcp` service (including the Mac's) was
   resolvable over infrastructure Wi-Fi in 20 s.

These results are not attributed to any of the four path verdicts
above (the transport was infrastructure Wi-Fi, not a probe path),
but they are recorded here because they bound what session 2
should try: the Mac's AirDrop service was not reachable by mDNS
resolution over the shared LAN, and the responder must be bound
compatibly with the interface the client resolves.

## UI driving method

Buttons were driven over `adb`. `uiautomator dump` exposed no
Flutter semantics text for this app, so tap coordinates were
derived from device screenshots (button bands located by pixel
analysis and cross-checked against viewed screenshots) and every
tap was verified by the resulting `ProbeLog` event before
proceeding. No blind taps were counted as attempts.

## Overall conclusion

**Stop at this report.** No path satisfies
`applePeerSeen && tlsEstablished && infoOrAskExchanged`, so there
is no `passProvisionalMac` path; and no path reached 3 attempts, so
no `negativeConclusive` verdict exists either. Attempt budget
remaining (max 3 attempts/path within max 2 sessions): `ble` 1
scan attempt, `p2p` 2, `aware` 2, `hotspot` 2 — all within session
2 only. Suggested session-2 priorities: (a) join the Mac to the
test device's local-only hotspot, verify gateway `ping` as the
separate negative control, restart the responder, and retry the
hotspot responder attempt (a Finder AirDrop send from the Mac may
be the manual trigger a TLS/`/Info`/`Ask` exchange needs);
(b) retry Aware publish/subscribe; (c) complete the remaining P2P
discovery attempts.

## License notes

This repository has no `LICENSE` file. The probe code uses only
platform APIs (Android SDK, Flutter) plus the declared pub
dependencies in `pubspec.yaml` (`material_ui`, `cupertino_icons`)
under their own licenses. The AirDrop-like responder/client probe
is an original reimplementation against the observed wire protocol;
no Apple proprietary code was copied.

## Verification

- `bash -n tools/mac/positive-control.sh tools/mac/capture-session.sh` — exit 0.
- `flutter test` — all tests passed (19).
- `(cd android && ./gradlew :app:testDebugUnitTest)` — BUILD SUCCESSFUL.
