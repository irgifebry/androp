import 'dart:async';

import 'package:material_ui/material_ui.dart';

import '../ble/ble_payloads.dart';
import '../inventory/device_inventory.dart';
import '../platform/probe_bridge.dart';

/// Home screen of the probe app.
///
/// Shows the device inventory collected through [bridge] and the
/// live list of probe events emitted by the native host.
class ProbeHomeScreen extends StatefulWidget {
  final ProbeBridge bridge;

  const ProbeHomeScreen({super.key, required this.bridge});

  @override
  State<ProbeHomeScreen> createState() => _ProbeHomeScreenState();
}

class _ProbeHomeScreenState extends State<ProbeHomeScreen> {
  DeviceInventory? _inventory;
  String? _error;
  String? _hotspotGatewayIp;
  final List<ProbeEvent> _events = [];
  StreamSubscription<ProbeEvent>? _subscription;

  @override
  void initState() {
    super.initState();
    _subscription = widget.bridge.events().listen(
      (event) {
        if (!mounted) return;
        setState(() {
          _events.add(event);
          // The hotspot gateway is the responder bind address when
          // the responder runs over the local-only hotspot.
          if (event.name == 'HOTSPOT_STARTED') {
            final gatewayIp = event.fields['gatewayIp'];
            if (gatewayIp != null && gatewayIp.isNotEmpty) {
              _hotspotGatewayIp = gatewayIp;
            }
          }
        });
      },
      onError: (Object error) {
        if (!mounted) return;
        setState(() => _error = 'Event stream error: $error');
      },
    );
  }

  @override
  void dispose() {
    _subscription?.cancel();
    super.dispose();
  }

  Future<void> _requestPermissions() async {
    try {
      await widget.bridge.requestRuntimePermissions();
    } catch (error) {
      if (!mounted) return;
      setState(
        () => _error = 'Request permissions failed: $error',
      );
    }
  }

  Future<void> _startBleScan() async {
    try {
      await widget.bridge.bleScanStart();
    } catch (error) {
      if (!mounted) return;
      setState(() => _error = 'Start BLE scan failed: $error');
    }
  }

  Future<void> _stopBleScan() async {
    try {
      await widget.bridge.bleScanStop();
    } catch (error) {
      if (!mounted) return;
      setState(() => _error = 'Stop BLE scan failed: $error');
    }
  }

  Future<void> _startBleAdvertise() async {
    try {
      // Zero contact hashes: receivers in "Everyone" mode wake regardless
      // of the hashes.
      final payload = buildAirDropLike(const [0x00, 0x00], 0x00);
      await widget.bridge.bleAdvertiseStart(payload);
    } catch (error) {
      if (!mounted) return;
      setState(() => _error = 'Start BLE advertise failed: $error');
    }
  }

  Future<void> _stopBleAdvertise() async {
    try {
      await widget.bridge.bleAdvertiseStop();
    } catch (error) {
      if (!mounted) return;
      setState(() => _error = 'Stop BLE advertise failed: $error');
    }
  }

  Future<void> _discoverP2p() async {
    try {
      await widget.bridge.p2pDiscover();
    } catch (error) {
      if (!mounted) return;
      setState(() => _error = 'Discover Wi-Fi Direct peers failed: $error');
    }
  }

  Future<void> _publishAware() async {
    try {
      await widget.bridge.awarePublish();
    } catch (error) {
      if (!mounted) return;
      setState(() => _error = 'Publish Wi-Fi Aware service failed: $error');
    }
  }

  Future<void> _subscribeAware() async {
    try {
      await widget.bridge.awareSubscribe();
    } catch (error) {
      if (!mounted) return;
      setState(() => _error = 'Subscribe to Wi-Fi Aware failed: $error');
    }
  }

  Future<void> _stopWifiPaths() async {
    try {
      await widget.bridge.wifiStopAll();
    } catch (error) {
      if (!mounted) return;
      setState(() => _error = 'Stop Wi-Fi paths failed: $error');
    }
  }

  Future<void> _startHotspot() async {
    try {
      await widget.bridge.hotspotStart();
    } catch (error) {
      if (!mounted) return;
      setState(() => _error = 'Start local-only hotspot failed: $error');
    }
  }

  Future<void> _stopHotspot() async {
    try {
      await widget.bridge.hotspotStop();
      if (!mounted) return;
      setState(() => _hotspotGatewayIp = null);
    } catch (error) {
      if (!mounted) return;
      setState(() => _error = 'Stop local-only hotspot failed: $error');
    }
  }

  Future<void> _startResponder() async {
    try {
      // Bind to the hotspot gateway when a hotspot is running;
      // otherwise bind to all interfaces so the responder is
      // reachable on the currently connected network.
      await widget.bridge.responderStart(_hotspotGatewayIp ?? '0.0.0.0', 8771);
    } catch (error) {
      if (!mounted) return;
      setState(() => _error = 'Start responder failed: $error');
    }
  }

  Future<void> _stopResponder() async {
    try {
      await widget.bridge.responderStop();
    } catch (error) {
      if (!mounted) return;
      setState(() => _error = 'Stop responder failed: $error');
    }
  }

  Future<void> _probeDiscoveredAirDrop() async {
    try {
      await widget.bridge.clientProbeInfo(20);
    } catch (error) {
      if (!mounted) return;
      setState(() => _error = 'Probe discovered AirDrop failed: $error');
    }
  }

  Future<void> _collectInventory() async {
    try {
      final inventory = await widget.bridge.inventory();
      if (!mounted) return;
      setState(() {
        _inventory = inventory;
        _error = null;
      });
    } catch (error) {
      if (!mounted) return;
      setState(() => _error = 'Collect inventory failed: $error');
    }
  }

  @override
  Widget build(BuildContext context) {
    return Scaffold(
      appBar: AppBar(title: const Text('Androp Probe')),
      body: Padding(
        padding: const EdgeInsets.all(16),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: [
            // Controls scroll so every probe button stays reachable on
            // short screens; the events list keeps its own region below.
            Expanded(
              flex: 2,
              child: SingleChildScrollView(
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.stretch,
                  children: [
                    ElevatedButton(
                      onPressed: _requestPermissions,
                      child: const Text('Request permissions'),
                    ),
                    const SizedBox(height: 8),
                    ElevatedButton(
                      onPressed: _collectInventory,
                      child: const Text('Collect inventory'),
                    ),
                    const SizedBox(height: 8),
                    ElevatedButton(
                      onPressed: _startBleScan,
                      child: const Text('Start BLE scan'),
                    ),
                    const SizedBox(height: 8),
                    ElevatedButton(
                      onPressed: _stopBleScan,
                      child: const Text('Stop BLE scan'),
                    ),
                    const SizedBox(height: 8),
                    ElevatedButton(
                      onPressed: _startBleAdvertise,
                      child: const Text('Start BLE advertise'),
                    ),
                    const SizedBox(height: 8),
                    ElevatedButton(
                      onPressed: _stopBleAdvertise,
                      child: const Text('Stop BLE advertise'),
                    ),
                    const SizedBox(height: 8),
                    ElevatedButton(
                      onPressed: _discoverP2p,
                      child: const Text('Discover Wi-Fi Direct peers'),
                    ),
                    const SizedBox(height: 8),
                    ElevatedButton(
                      onPressed: _publishAware,
                      child: const Text('Publish Wi-Fi Aware service'),
                    ),
                    const SizedBox(height: 8),
                    ElevatedButton(
                      onPressed: _subscribeAware,
                      child: const Text('Subscribe to Wi-Fi Aware service'),
                    ),
                    const SizedBox(height: 8),
                    ElevatedButton(
                      onPressed: _stopWifiPaths,
                      child: const Text('Stop Wi-Fi paths'),
                    ),
                    const SizedBox(height: 8),
                    ElevatedButton(
                      onPressed: _startHotspot,
                      child: const Text('Start local-only hotspot'),
                    ),
                    const SizedBox(height: 8),
                    ElevatedButton(
                      onPressed: _stopHotspot,
                      child: const Text('Stop local-only hotspot'),
                    ),
                    const SizedBox(height: 8),
                    ElevatedButton(
                      onPressed: _startResponder,
                      child: const Text('Start Responder'),
                    ),
                    const SizedBox(height: 8),
                    ElevatedButton(
                      onPressed: _stopResponder,
                      child: const Text('Stop Responder'),
                    ),
                    const SizedBox(height: 8),
                    ElevatedButton(
                      onPressed: _probeDiscoveredAirDrop,
                      child: const Text('Probe Discovered AirDrop'),
                    ),
                    const SizedBox(height: 16),
                    if (_error != null)
                      Padding(
                        padding: const EdgeInsets.only(bottom: 8),
                        child: Text(
                          _error!,
                          style: const TextStyle(color: Colors.red),
                        ),
                      ),
                    if (_inventory != null)
                      _InventoryView(inventory: _inventory!),
                  ],
                ),
              ),
            ),
            const SizedBox(height: 16),
            const Text(
              'Events',
              style: TextStyle(fontWeight: FontWeight.bold),
            ),
            Expanded(
              child: ListView.builder(
                itemCount: _events.length,
                itemBuilder: (context, index) {
                  final event = _events[index];
                  final fields = event.fields.entries
                      .map((e) => '${e.key}=${e.value}')
                      .join(' ');
                  return ListTile(
                    title: Text(event.name),
                    subtitle: fields.isEmpty ? null : Text(fields),
                  );
                },
              ),
            ),
          ],
        ),
      ),
    );
  }
}

class _InventoryView extends StatelessWidget {
  final DeviceInventory inventory;

  const _InventoryView({required this.inventory});

  @override
  Widget build(BuildContext context) {
    return Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        Text('Model: ${inventory.model}'),
        Text('Manufacturer: ${inventory.manufacturer}'),
        Text(
            'Android: ${inventory.androidVersion} (SDK ${inventory.sdkInt})'),
        Text('Wi-Fi Aware: ${inventory.wifiAwareSupported}'),
        Text('Wi-Fi P2P: ${inventory.wifiP2pSupported}'),
        Text(
            'Local-only hotspot: ${inventory.localOnlyHotspotSupported}'),
        Text('Interfaces: ${inventory.interfaces.join(', ')}'),
      ],
    );
  }
}
