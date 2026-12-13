package id.androp.probe.ble

import android.bluetooth.BluetoothManager
import android.bluetooth.le.AdvertiseCallback
import android.bluetooth.le.AdvertiseData
import android.bluetooth.le.AdvertiseSettings
import android.bluetooth.le.BluetoothLeAdvertiser
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import id.androp.probe.ProbeLog

/**
 * BLE probe: scans for Apple advertisements and advertises a Dart-built
 * manufacturer payload.
 *
 * Scanning only logs advertisements carrying Apple manufacturer ID
 * [APPLE_COMPANY_ID] as `BLE_APPLE_SEEN` events (fields: address, rssi,
 * hex). Advertising uses the payload built in Dart; this class does not
 * build AirDrop bytes itself, it only splits the payload's leading company
 * ID from the manufacturer data so it can call
 * [AdvertiseData.Builder.addManufacturerData].
 *
 * Callbacks arrive on binder threads; [ProbeLog] marshals its event-channel
 * emit to the main thread.
 */
class BleProbe(
    context: Context,
    private val log: ProbeLog,
) {
    private val bluetoothManager =
        context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager

    private var scanner: BluetoothLeScanner? = null
    private var advertiser: BluetoothLeAdvertiser? = null
    private var scanning = false
    private var advertising = false
    private var advertisePayloadHex: String? = null

    private val scanCallback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            val data = result.scanRecord
                ?.getManufacturerSpecificData(APPLE_COMPANY_ID)
                ?: return
            log.event(
                "BLE_APPLE_SEEN",
                mapOf(
                    "address" to result.device.address,
                    "rssi" to result.rssi.toString(),
                    "hex" to data.toHex(),
                ),
            )
        }

        override fun onScanFailed(errorCode: Int) {
            scanning = false
            log.event(
                "BLE_SCAN_FAILED",
                mapOf("errorCode" to errorCode.toString()),
            )
        }
    }

    private val advertiseCallback = object : AdvertiseCallback() {
        override fun onStartSuccess(settingsInEffect: AdvertiseSettings) {
            log.event(
                "BLE_ADVERTISE_STARTED",
                mapOf("hex" to (advertisePayloadHex ?: "")),
            )
        }

        override fun onStartFailure(errorCode: Int) {
            advertising = false
            log.event(
                "BLE_ADVERTISE_FAILED",
                mapOf("errorCode" to errorCode.toString()),
            )
        }
    }

    fun startScan() {
        if (scanning) return
        val leScanner = bluetoothManager?.adapter?.bluetoothLeScanner
        if (leScanner == null) {
            log.event(
                "BLE_SCAN_FAILED",
                mapOf("error" to "bluetooth_le_scanner_unavailable"),
            )
            return
        }
        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .build()
        try {
            leScanner.startScan(null, settings, scanCallback)
            scanner = leScanner
            scanning = true
            log.event("BLE_SCAN_STARTED")
        } catch (e: Exception) {
            log.event("BLE_SCAN_FAILED", mapOf("error" to describe(e)))
        }
    }

    fun stopScan() {
        if (!scanning) return
        scanning = false
        try {
            scanner?.stopScan(scanCallback)
        } catch (e: Exception) {
            log.event("BLE_SCAN_FAILED", mapOf("error" to describe(e)))
        }
        scanner = null
        log.event("BLE_SCAN_STOPPED")
    }

    fun startAdvertise(payload: ByteArray) {
        if (advertising) stopAdvertise()
        if (payload.size < 2) {
            log.event(
                "BLE_ADVERTISE_FAILED",
                mapOf("error" to "payload_too_short"),
            )
            return
        }
        val leAdvertiser = bluetoothManager?.adapter?.bluetoothLeAdvertiser
        if (leAdvertiser == null) {
            log.event(
                "BLE_ADVERTISE_FAILED",
                mapOf("error" to "bluetooth_le_advertiser_unavailable"),
            )
            return
        }
        val companyId = (payload[0].toInt() and 0xFF) or
            ((payload[1].toInt() and 0xFF) shl 8)
        val data = payload.copyOfRange(2, payload.size)
        val advertiseData = AdvertiseData.Builder()
            .addManufacturerData(companyId, data)
            .build()
        val settings = AdvertiseSettings.Builder()
            .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY)
            .setConnectable(false)
            .setTimeout(0)
            .setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_HIGH)
            .build()
        try {
            leAdvertiser.startAdvertising(settings, advertiseData, advertiseCallback)
            advertiser = leAdvertiser
            advertising = true
            advertisePayloadHex = payload.toHex()
        } catch (e: Exception) {
            log.event("BLE_ADVERTISE_FAILED", mapOf("error" to describe(e)))
        }
    }

    fun stopAdvertise() {
        if (!advertising && advertiser == null) return
        advertising = false
        try {
            advertiser?.stopAdvertising(advertiseCallback)
        } catch (e: Exception) {
            log.event("BLE_ADVERTISE_FAILED", mapOf("error" to describe(e)))
        }
        advertiser = null
        advertisePayloadHex = null
        log.event("BLE_ADVERTISE_STOPPED")
    }

    private fun describe(e: Exception): String =
        e.message ?: e.javaClass.simpleName

    private fun ByteArray.toHex(): String =
        joinToString("") { "%02x".format(it) }

    companion object {
        const val APPLE_COMPANY_ID = 0x004C
    }
}
