import 'package:flutter_test/flutter_test.dart';

import 'package:androp_probe/gate/gate_verdict.dart';

void main() {
  test('passes only when complete with a passing positive control', () {
    const e = PathEvidence(
      pathId: 'ble',
      applePeerSeen: true,
      tlsEstablished: true,
      infoOrAskExchanged: true,
      positiveControlPassed: true,
      attempts: 1,
      qualification: Qualification.normalApk,
    );
    expect(verdictFor(e), GateVerdict.passProvisionalMac);
  });
  test('failed positive control means inconclusive even with 3 attempts', () {
    const e = PathEvidence(
      pathId: 'p2p',
      applePeerSeen: false,
      tlsEstablished: false,
      infoOrAskExchanged: false,
      positiveControlPassed: false,
      attempts: 3,
      qualification: Qualification.normalApk,
    );
    expect(verdictFor(e), GateVerdict.inconclusive);
  });
  test('privileged path never passes', () {
    const e = PathEvidence(
      pathId: 'ble',
      applePeerSeen: true,
      tlsEstablished: true,
      infoOrAskExchanged: true,
      positiveControlPassed: true,
      attempts: 1,
      qualification: Qualification.diagnosticOnly,
    );
    expect(verdictFor(e), GateVerdict.diagnosticOnly);
  });
  test('three negative attempts after a passing control are conclusive', () {
    const e = PathEvidence(
      pathId: 'aware',
      applePeerSeen: false,
      tlsEstablished: false,
      infoOrAskExchanged: false,
      positiveControlPassed: true,
      attempts: 3,
      qualification: Qualification.normalApk,
    );
    expect(verdictFor(e), GateVerdict.negativeConclusive);
  });
  test('partial signal alone is not a pass', () {
    const e = PathEvidence(
      pathId: 'ble',
      applePeerSeen: true,
      tlsEstablished: false,
      infoOrAskExchanged: false,
      positiveControlPassed: true,
      attempts: 1,
      qualification: Qualification.normalApk,
    );
    expect(verdictFor(e), GateVerdict.partialOnly);
  });
}
