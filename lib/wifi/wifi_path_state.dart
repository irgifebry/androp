/// Returns `'ready'` only when Wi-Fi Aware is available and the required
/// permission is granted, otherwise `'unsupported'`.
String wifiPathState({
  required bool awareAvailable,
  required bool permissionGranted,
}) {
  return awareAvailable && permissionGranted ? 'ready' : 'unsupported';
}
