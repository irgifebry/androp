import 'package:flutter/services.dart';

import '../inventory/device_inventory.dart';

/// A single probe event emitted by the native host.
class ProbeEvent {
  final String name;
  final Map<String, String> fields;

  const ProbeEvent(this.name, this.fields);

  factory ProbeEvent.fromMap(Map<Object?, Object?> map) {
    final rawFields = map['fields'];
    final fields = <String, String>{};
    if (rawFields is Map) {
      rawFields.forEach((key, value) {
        fields[key.toString()] = value.toString();
      });
    }
    return ProbeEvent(map['name']?.toString() ?? '', fields);
  }
}

/// Contract between the Flutter UI and the native Android host.
///
/// Methods belonging to later probe phases reply `notImplemented`
/// on the native side until they are implemented.
abstract class ProbeBridge {
  Future<DeviceInventory> inventory();
  Future<void> requestRuntimePermissions();
  Future<void> bleScanStart();
  Future<void> bleScanStop();
  Future<void> bleAdvertiseStart(Uint8List payload);
  Future<void> bleAdvertiseStop();
  Future<void> p2pDiscover();
  Future<void> awarePublish();
  Future<void> awareSubscribe();
  Future<void> wifiStopAll();
  Future<void> hotspotStart();
  Future<void> hotspotStop();
  Future<void> responderStart(String bindIp, int port);
  Future<void> responderStop();
  Future<void> clientProbeInfo(int timeoutSec);
  Stream<ProbeEvent> events();
}

/// [ProbeBridge] backed by platform channels.
class MethodChannelProbeBridge implements ProbeBridge {
  static const MethodChannel _methods =
      MethodChannel('id.androp.probe/platform');
  static const EventChannel _events = EventChannel('id.androp.probe/events');

  @override
  Future<DeviceInventory> inventory() async {
    final result =
        await _methods.invokeMapMethod<String, Object?>('inventory');
    return DeviceInventory.fromJson(result ?? const {});
  }

  @override
  Future<void> requestRuntimePermissions() =>
      _methods.invokeMethod('requestRuntimePermissions');

  @override
  Future<void> bleScanStart() => _methods.invokeMethod('bleScanStart');

  @override
  Future<void> bleScanStop() => _methods.invokeMethod('bleScanStop');

  @override
  Future<void> bleAdvertiseStart(Uint8List payload) =>
      _methods.invokeMethod('bleAdvertiseStart', payload);

  @override
  Future<void> bleAdvertiseStop() => _methods.invokeMethod('bleAdvertiseStop');

  @override
  Future<void> p2pDiscover() => _methods.invokeMethod('p2pDiscover');

  @override
  Future<void> awarePublish() => _methods.invokeMethod('awarePublish');

  @override
  Future<void> awareSubscribe() => _methods.invokeMethod('awareSubscribe');

  @override
  Future<void> wifiStopAll() => _methods.invokeMethod('wifiStopAll');

  @override
  Future<void> hotspotStart() => _methods.invokeMethod('hotspotStart');

  @override
  Future<void> hotspotStop() => _methods.invokeMethod('hotspotStop');

  @override
  Future<void> responderStart(String bindIp, int port) =>
      _methods.invokeMethod('responderStart', {
        'bindIp': bindIp,
        'port': port,
      });

  @override
  Future<void> responderStop() => _methods.invokeMethod('responderStop');

  @override
  Future<void> clientProbeInfo(int timeoutSec) =>
      _methods.invokeMethod('clientProbeInfo', {
        'timeoutSec': timeoutSec,
      });

  @override
  Stream<ProbeEvent> events() {
    return _events.receiveBroadcastStream().map((dynamic event) {
      final map = (event as Map).cast<Object?, Object?>();
      return ProbeEvent.fromMap(map);
    });
  }
}
