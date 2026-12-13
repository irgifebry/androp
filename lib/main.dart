import 'package:material_ui/material_ui.dart';

import 'platform/probe_bridge.dart';
import 'screens/probe_home_screen.dart';

void main() {
  runApp(const AndropProbeApp());
}

class AndropProbeApp extends StatelessWidget {
  const AndropProbeApp({super.key});

  @override
  Widget build(BuildContext context) {
    return MaterialApp(
      title: 'Androp Probe',
      theme: ThemeData(useMaterial3: true),
      home: ProbeHomeScreen(bridge: MethodChannelProbeBridge()),
    );
  }
}
