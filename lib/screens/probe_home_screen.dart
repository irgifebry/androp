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
  final List<ProbeEvent> _events = [];
  StreamSubscription<ProbeEvent>? _subscription;

  @override
  void initState() {
    super.initState();
    _subscription = widget.bridge.events().listen((event) {
      if (!mounted) return;
      setState(() => _events.add(event));
    });
  }

  @override
  void dispose() {
    _subscription?.cancel();
    super.dispose();
  }

  Future<void> _collectInventory() async {
    final inventory = await widget.bridge.inventory();
    if (!mounted) return;
    setState(() => _inventory = inventory);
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
              onPressed: () => widget.bridge.requestRuntimePermissions(),
              child: const Text('Request permissions'),
            ),
            const SizedBox(height: 8),
            ElevatedButton(
              onPressed: _collectInventory,
              child: const Text('Collect inventory'),
            ),
            const SizedBox(height: 16),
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
