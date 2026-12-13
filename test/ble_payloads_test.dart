import 'dart:io';
import 'dart:typed_data';

import 'package:flutter_test/flutter_test.dart';

import 'package:androp_probe/ble/ble_payloads.dart';

// Fixture source: published sample from
// https://blog.i1nfo.com/posts/open-airdrop (2023-06-16), which shows
// Android BLE advertisement code using Apple manufacturer ID 0x004C with
// data [0x05, 18, 0x00 x8, 0x01, 0x00 x8, 0x00]. This matches the AirDrop
// message format (Continuity type 0x05 with an 18-byte payload: 8 reserved
// bytes, version byte, four 2-byte contact hashes, suffix byte) documented
// in "Discontinued Privacy: Personal Data Leaks in Apple Bluetooth-Low-Energy
// Continuity Protocols" (PoPETs 2020), Figure 3.
// Note: type 0x10 is Nearby Info, not AirDrop, so the builder follows the
// documented 0x05 structure instead of the 0x10 prefix assumed in the brief.
void main() {
  test('built payload uses Apple company and AirDrop type', () {
    final Uint8List out = buildAirDropLike([0x01, 0x02], 0x00);
    expect(out.sublist(0, 4), [0x4C, 0x00, 0x05, 0x12]);
    expect(out, [
      0x4C, 0x00, 0x05, 0x12, // company ID, type, length
      0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, // reserved
      0x01, // version 1
      0x01, 0x02, // first contact hash (the prefix argument)
      0x00, 0x00, 0x00, 0x00, 0x00, 0x00, // remaining hashes
      0x00, // suffix
    ]);
  });

  test('flags byte is masked and stored in the first reserved byte', () {
    final out = buildAirDropLike([0x01, 0x02], 0x1FF);
    expect(out[4], 0xFF);
  });

  test('contact hash prefix that is not 2 bytes is rejected', () {
    expect(() => buildAirDropLike([0x01], 0), throwsArgumentError);
    expect(() => buildAirDropLike([0x01, 0x02, 0x03], 0), throwsArgumentError);
  });

  test('real fixture starts with Apple company and AirDrop type', () {
    final fixture =
        File('test/resources/ble/apple-advertisement-fixture.bin')
            .readAsBytesSync();
    expect(fixture.sublist(0, 4), [0x4C, 0x00, 0x05, 0x12]);
    expect(fixture.length, 22);
    // The canonical zero-hash advertisement built by the Dart builder
    // reproduces the published sample exactly.
    expect(buildAirDropLike([0x00, 0x00], 0x00), fixture);
  });
}
