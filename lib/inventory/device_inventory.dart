/// Snapshot of the attached Android device capabilities.
///
/// Keys in the JSON map match the field names exactly.
class DeviceInventory {
  final String model;
  final String manufacturer;
  final String androidVersion;
  final int sdkInt;
  final bool wifiAwareSupported;
  final bool wifiP2pSupported;
  final bool localOnlyHotspotSupported;
  final List<String> interfaces;

  const DeviceInventory({
    required this.model,
    required this.manufacturer,
    required this.androidVersion,
    required this.sdkInt,
    required this.wifiAwareSupported,
    required this.wifiP2pSupported,
    required this.localOnlyHotspotSupported,
    required this.interfaces,
  });

  factory DeviceInventory.fromJson(Map<String, Object?> json) {
    return DeviceInventory(
      model: json['model'] as String? ?? '',
      manufacturer: json['manufacturer'] as String? ?? '',
      androidVersion: json['androidVersion'] as String? ?? '',
      sdkInt: (json['sdkInt'] as num?)?.toInt() ?? 0,
      wifiAwareSupported: json['wifiAwareSupported'] as bool? ?? false,
      wifiP2pSupported: json['wifiP2pSupported'] as bool? ?? false,
      localOnlyHotspotSupported:
          json['localOnlyHotspotSupported'] as bool? ?? false,
      interfaces: (json['interfaces'] as List<Object?>?)
              ?.map((e) => e.toString())
              .toList() ??
          const [],
    );
  }
}
