import 'dart:async';

import 'package:material_ui/material_ui.dart';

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
  final List<ProbeEvent> _events = [];
  StreamSubscription<ProbeEvent>? _subscription;

  @override
  void initState() {
    super.initState();
    _subscription = widget.bridge.events().listen(
      (event) {
        if (!mounted) return;
        setState(() => _events.add(event));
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
            ElevatedButton(
              onPressed: _requestPermissions,
              child: const Text('Request permissions'),
            ),
            const SizedBox(height: 8),
            ElevatedButton(
              onPressed: _collectInventory,
              child: const Text('Collect inventory'),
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
            if (_inventory != null) _InventoryView(inventory: _inventory!),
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
