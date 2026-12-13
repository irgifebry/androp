import 'dart:typed_data';

/// Builds an AirDrop-like BLE manufacturer payload.
///
/// The returned bytes are the full manufacturer data including the Apple
/// company ID in little-endian order:
///
/// ```
/// [0x4C, 0x00]        Apple company ID 0x004C
/// [0x05, 0x12]        AirDrop Continuity type 0x05, 18-byte payload
/// [flags & 0xFF]      first reserved byte (canonical advertisements use 0)
/// [0x00 x7]           remaining reserved bytes
/// [0x01]              payload version 1
/// [prefix x2]         first contact hash (2-byte truncated SHA-256 digest)
/// [0x00 x6]           remaining three contact hashes (unused)
/// [0x00]              suffix byte
/// ```
///
/// This follows the documented AirDrop advertisement structure (Continuity
/// type 0x05 with an 18-byte payload), e.g. the format described in
/// "Discontinued Privacy: Personal Data Leaks in Apple Bluetooth-Low-Energy
/// Continuity Protocols" (PoPETs 2020). Type 0x10 is Nearby Info, not
/// AirDrop. Receivers in "Everyone" mode wake regardless of the contact
/// hashes, so the remaining hashes are zero.
///
/// Throws [ArgumentError] if [contactHashPrefix] is not exactly 2 bytes.
Uint8List buildAirDropLike(List<int> contactHashPrefix, int flags) {
  if (contactHashPrefix.length != 2) {
    throw ArgumentError.value(
      contactHashPrefix,
      'contactHashPrefix',
      'must be exactly 2 bytes',
    );
  }
  final payload = Uint8List(22);
  payload[0] = 0x4C;
  payload[1] = 0x00;
  payload[2] = 0x05;
  payload[3] = 0x12;
  payload[4] = flags & 0xFF;
  // payload[5..12) remain zero (reserved bytes).
  payload[12] = 0x01;
  payload[13] = contactHashPrefix[0] & 0xFF;
  payload[14] = contactHashPrefix[1] & 0xFF;
  // payload[15..22) remain zero (unused hashes and suffix byte).
  return payload;
}
