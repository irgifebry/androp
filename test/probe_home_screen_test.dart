import 'dart:typed_data';

import 'package:material_ui/material_ui.dart';
import 'package:flutter_test/flutter_test.dart';

import 'package:androp_probe/inventory/device_inventory.dart';
import 'package:androp_probe/platform/probe_bridge.dart';
import 'package:androp_probe/screens/probe_home_screen.dart';

class FakeProbeBridge implements ProbeBridge {
  int inventoryCalls = 0;
  bool throwOnInventory = false;
  int bleScanStartCalls = 0;
  int bleScanStopCalls = 0;
  int bleAdvertiseStartCalls = 0;
  int bleAdvertiseStopCalls = 0;
  Uint8List? lastAdvertisePayload;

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
  Future<void> bleScanStart() async {
    bleScanStartCalls++;
  }

  @override
  Future<void> bleScanStop() async {
    bleScanStopCalls++;
  }

  @override
  Future<void> bleAdvertiseStart(Uint8List payload) async {
    bleAdvertiseStartCalls++;
    lastAdvertisePayload = payload;
  }

  @override
  Future<void> bleAdvertiseStop() async {
    bleAdvertiseStopCalls++;
  }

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

/// Gives the test surface a typical phone size so the full button column
/// fits without overflowing.
void _usePhoneSize(WidgetTester tester) {
  tester.view.physicalSize = const Size(360, 800);
  tester.view.devicePixelRatio = 1.0;
  addTearDown(tester.view.reset);
}

void main() {
  testWidgets('Collect inventory button calls inventory and shows model',
      (WidgetTester tester) async {
    _usePhoneSize(tester);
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
    _usePhoneSize(tester);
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

  testWidgets('BLE scan buttons call scan start and stop on the bridge',
      (WidgetTester tester) async {
    _usePhoneSize(tester);
    final bridge = FakeProbeBridge();
    await tester.pumpWidget(
      MaterialApp(home: ProbeHomeScreen(bridge: bridge)),
    );

    await tester.ensureVisible(find.text('Start BLE scan'));
    await tester.tap(find.text('Start BLE scan'));
    await tester.pumpAndSettle();
    await tester.tap(find.text('Stop BLE scan'));
    await tester.pumpAndSettle();

    expect(bridge.bleScanStartCalls, 1);
    expect(bridge.bleScanStopCalls, 1);
  });

  testWidgets('BLE advertise button sends the Dart-built payload',
      (WidgetTester tester) async {
    _usePhoneSize(tester);
    final bridge = FakeProbeBridge();
    await tester.pumpWidget(
      MaterialApp(home: ProbeHomeScreen(bridge: bridge)),
    );

    await tester.ensureVisible(find.text('Start BLE advertise'));
    await tester.tap(find.text('Start BLE advertise'));
    await tester.pumpAndSettle();
    await tester.ensureVisible(find.text('Stop BLE advertise'));
    await tester.tap(find.text('Stop BLE advertise'));
    await tester.pumpAndSettle();

    expect(bridge.bleAdvertiseStartCalls, 1);
    expect(bridge.bleAdvertiseStopCalls, 1);
    final payload = bridge.lastAdvertisePayload;
    expect(payload, isNotNull);
    expect(payload!.length, 22);
    expect(payload.sublist(0, 4), [0x4C, 0x00, 0x05, 0x12]);
  });
}
