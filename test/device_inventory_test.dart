import 'package:flutter_test/flutter_test.dart';

import 'package:androp_probe/inventory/device_inventory.dart';

void main() {
  test('fromJson maps inventory fields', () {
    final inv = DeviceInventory.fromJson({
      'model': 'AndroidTestDevice',
      'manufacturer': 'test-manufacturer',
      'androidVersion': '13',
      'sdkInt': 33,
      'wifiAwareSupported': true,
      'wifiP2pSupported': true,
      'localOnlyHotspotSupported': true,
      'interfaces': ['wlan0'],
    });
    expect(inv.model, 'AndroidTestDevice');
    expect(inv.wifiAwareSupported, isTrue);
    expect(inv.interfaces, ['wlan0']);
  });
}
