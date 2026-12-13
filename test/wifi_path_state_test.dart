import 'package:flutter_test/flutter_test.dart';

import 'package:androp_probe/wifi/wifi_path_state.dart';

void main() {
  test('aware unavailable yields unsupported', () {
    expect(
      wifiPathState(awareAvailable: false, permissionGranted: true),
      'unsupported',
    );
  });

  test('missing permission yields unsupported', () {
    expect(
      wifiPathState(awareAvailable: true, permissionGranted: false),
      'unsupported',
    );
  });

  test('all requirements met yields ready', () {
    expect(
      wifiPathState(awareAvailable: true, permissionGranted: true),
      'ready',
    );
  });
}
