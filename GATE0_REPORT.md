# Androp Gate 0 Probe — Final Session Report

## Summary

Gate 0 was executed in two sessions on 2026-12-13 against the
owner's Mac (AirDrop discoverable as "Everyone for 10 minutes",
re-verified before every counted attempt) using the Android test
device over USB. **No path reached
`peer && TLS && INFO-or-ASK exchanged`. With the full attempt
budget spent (3 per path), every path's final verdict is
`negativeConclusive`: the Gate 0 conclusion is stop — this probe
design does not pass the gate.**

Final verdicts were computed with the Dart `verdictFor` function
(`lib/gate/gate_verdict.dart`) via a throwaway `flutter test`
carrying the exact final `PathEvidence` values below (the test
file was deleted after the run and is not committed). All paths
use `Qualification.normalApk`.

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

| Path | Positive control | Attempts (total) | Key events | PathEvidence (peer / TLS / INFO-or-ASK / control / attempts) | verdictFor |
|------|------------------|------------------|------------|---------------------------------------------------------------|------------|
| `ble` | pass | 3 scan (+3 advertise) | Session 1 attempt 1 failed (`bluetooth_le_scanner_unavailable` / `bluetooth_le_advertiser_unavailable`) with the test device's Bluetooth off; attempts 2 and 3 (15 s scans, after enabling Bluetooth): `BLE_SCAN_STARTED`, 167 and 191× `BLE_APPLE_SEEN`, `BLE_SCAN_STOPPED`; advertise started/stopped each time after the first | true / false / false / true / 3 | `negativeConclusive` |
| `p2p` | pass | 3 | `P2P_PEERS` count 0 on all three discovery attempts (no peers seen, ever) | false / false / false / true / 3 | `negativeConclusive` |
| `aware` | pass | 3 | `AWARE_PUBLISH_STARTED` on all three publish/subscribe cycles; session 1 also logged `WIFI_PATH_UNSUPPORTED` (`subscribe_session_terminated`, `publish_session_terminated` ×2) asynchronously; no `AWARE_PEER_SEEN` ever | false / false / false / true / 3 | `negativeConclusive` |
| `hotspot` | pass | 3 | `HOTSPOT_STARTED` + `RESPONDER_STARTED` (gateway bind, port 8771) whenever set up. Attempt 2 (Mac joined to the hotspot; gateway `ping` verified; responder BLE advertisement also running): the Mac could resolve the probe's `_airdrop._tcp` responder service over the hotspot subnet, but Finder AirDrop (set to Everyone) never listed the probe device across ~3 minutes including a picker reopen (attempt 3), and no `RESPONDER_TLS_ESTABLISHED` / `RESPONDER_INFO` / `RESPONDER_ASK` ever arrived | true (mDNS service at least resolved from the Mac; never listed by sharingd, no connection) / false / false / true / 3 | `negativeConclusive` |

Notes: `ble` did observe a genuine partial signal (Apple-manufacturer
advertisements in quantity, on both sessions), but with TLS and
INFO/ASK absent after 3 attempts the Dart rule order yields
`negativeConclusive` rather than `partialOnly`. For `hotspot`,
`applePeerSeen` is credited only for the verified mDNS resolution
of the responder service from the Mac over the hotspot subnet;
sharingd itself never surfaced or connected to the device.

### Supplementary client-discovery evidence (not a fifth path)

Three client-probe attempts (`Probe Discovered AirDrop`, 20 s
timeout each) ended in `CLIENT_INFO_FAILED`: twice the probe's own
responder service was resolved first (at the device's
infrastructure address, where the gateway-bound responder refuses),
and once, with the responder stopped, discovery timed out with no
`_airdrop._tcp` service resolved over infrastructure Wi-Fi. The
third attempt ran with the Mac on the hotspot and again resolved
only the probe's own service. These results are not attributed to
any path verdict (the transport was not path-specific), but they
bound the design space: the Mac's AirDrop service was never the
service the client probe resolved.

## UI driving and setup notes

Buttons were driven over `adb` from device screenshots (button
positions located by pixel-band and label-row analysis and
cross-checked against viewed screenshots; every tap verified by
its resulting `ProbeLog` event). The phone was unlocked with a
non-secure keyguard dismissal (no credential entered). One probe
change was made mid-session-2 and committed separately
(`fix(probe): log local-only hotspot passphrase in started event`):
framework dumps mask the ephemeral hotspot passphrase, and the
reservation-owning app is the only reader that can supply it for
the Mac-side join; the underlying session-1 evidence is unaffected.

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

**Stop — Gate 0 not passed.** All four paths exhausted their
3-attempt budget within the 2-session limit and ended
`negativeConclusive`: no path produced the
peer + TLS + INFO/ASK exchange a `passProvisionalMac` verdict
requires, and the one strong partial signal (BLE Apple
advertisements) has no demonstrated path from advertisement to a
Mac AirDrop session in this probe design. Continuing within
Gate 0's rules would require new attempts that no longer exist;
any further work is a new design decision, not a Gate 0 retry.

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
