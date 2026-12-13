import 'dart:typed_data';

import 'package:material_ui/material_ui.dart';
import 'package:flutter_test/flutter_test.dart';

import 'package:androp_probe/inventory/device_inventory.dart';
import 'package:androp_probe/platform/probe_bridge.dart';
import 'package:androp_probe/screens/probe_home_screen.dart';

class FakeProbeBridge implements ProbeBridge {
  int inventoryCalls = 0;
  bool throwOnInventory = false;

  static const _inventory = DeviceInventory(
    model: 'AndroidTestDevice',
    manufacturer: 'test-manufacturer',
    androidVersion: '13',
    sdkInt: 33,
    wifiAwareSupported: true,
    wifiP2pSupported: true,
    localOnlyHotspotSupported: true,
    interfaces: ['wlan0'],
  );

  @override
  Future<DeviceInventory> inventory() async {
    inventoryCalls++;
    if (throwOnInventory) {
      throw Exception('native inventory unavailable');
    }
    return _inventory;
  }

  @override
  Stream<ProbeEvent> events() => Stream<ProbeEvent>.empty();

  @override
  Future<void> requestRuntimePermissions() async {}

  @override
  Future<void> bleScanStart() async {}

  @override
  Future<void> bleScanStop() async {}

  @override
  Future<void> bleAdvertiseStart(Uint8List payload) async {}

  @override
  Future<void> bleAdvertiseStop() async {}

  @override
  Future<void> p2pDiscover() async {}

  @override
  Future<void> awarePublish() async {}

  @override
  Future<void> awareSubscribe() async {}

  @override
  Future<void> wifiStopAll() async {}

  @override
  Future<void> hotspotStart() async {}

  @override
  Future<void> hotspotStop() async {}

  @override
  Future<void> responderStart(String bindIp, int port) async {}

  @override
  Future<void> responderStop() async {}

  @override
  Future<void> clientProbeInfo(int timeoutSec) async {}
}

void main() {
  testWidgets('Collect inventory button calls inventory and shows model',
      (WidgetTester tester) async {
    final bridge = FakeProbeBridge();
    await tester.pumpWidget(
      MaterialApp(home: ProbeHomeScreen(bridge: bridge)),
    );

    await tester.tap(find.text('Collect inventory'));
    await tester.pumpAndSettle();

    expect(bridge.inventoryCalls, 1);
    expect(find.textContaining('AndroidTestDevice'), findsWidgets);
  });

  testWidgets('Inventory error from bridge is shown in the UI',
      (WidgetTester tester) async {
    final bridge = FakeProbeBridge()..throwOnInventory = true;
    await tester.pumpWidget(
      MaterialApp(home: ProbeHomeScreen(bridge: bridge)),
    );

    await tester.tap(find.text('Collect inventory'));
    await tester.pumpAndSettle();

    expect(bridge.inventoryCalls, 1);
    expect(
      find.textContaining('native inventory unavailable'),
      findsOneWidget,
    );
    expect(find.textContaining('AndroidTestDevice'), findsNothing);
  });
}
