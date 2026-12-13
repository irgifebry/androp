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
import java.util.concurrent.atomic.AtomicInteger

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
 * emit to the main thread. All callback-mutated state is `@Volatile` and is
 * assigned *before* `startScan`/`startAdvertising` is invoked, so a callback
 * can never observe uninitialized state. Each start/stop/failure transition
 * bumps a generation counter; callbacks capture their registration
 * generation and ignore themselves when it no longer matches, so a
 * stop-before-success (or a restart) cannot log a stale `STARTED`/`FAILED`
 * after the current session has moved on.
 */
class BleProbe(
    context: Context,
    private val log: ProbeLog,
) {
    private val bluetoothManager =
        context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager

    @Volatile private var scanner: BluetoothLeScanner? = null
    @Volatile private var advertiser: BluetoothLeAdvertiser? = null
    @Volatile private var scanning = false
    @Volatile private var advertising = false
    @Volatile private var advertisePayloadHex: String? = null
    @Volatile private var scanCallback: ScanCallback? = null
    @Volatile private var advertiseCallback: AdvertiseCallback? = null

    // Bumped on every start/stop/failure transition (atomically, since
    // callbacks run on binder threads). Callbacks capture the generation
    // they were registered with and ignore themselves when it is stale.
    private val scanGeneration = AtomicInteger(0)
    private val advertiseGeneration = AtomicInteger(0)

    private fun newScanCallback(generation: Int): ScanCallback =
        object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                if (generation != scanGeneration.get()) return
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
                if (generation != scanGeneration.get()) return
                scanning = false
                scanner = null
                scanCallback = null
                scanGeneration.incrementAndGet()
                log.event(
                    "BLE_SCAN_FAILED",
                    mapOf("errorCode" to errorCode.toString()),
                )
            }
        }

    private fun newAdvertiseCallback(generation: Int, hex: String): AdvertiseCallback =
        object : AdvertiseCallback() {
            override fun onStartSuccess(settingsInEffect: AdvertiseSettings) {
                if (generation != advertiseGeneration.get()) return
                log.event(
                    "BLE_ADVERTISE_STARTED",
                    mapOf("hex" to hex),
                )
            }

            override fun onStartFailure(errorCode: Int) {
                if (generation != advertiseGeneration.get()) return
                advertising = false
                advertiser = null
                advertisePayloadHex = null
                advertiseCallback = null
                advertiseGeneration.incrementAndGet()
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
        // Assign state and capture the generation BEFORE startScan: a
        // binder-thread callback may run as soon as this call returns (or
        // before we regain control) and must never see uninitialized state.
        val generation = scanGeneration.incrementAndGet()
        val callback = newScanCallback(generation)
        scanner = leScanner
        scanning = true
        scanCallback = callback
        try {
            leScanner.startScan(null, settings, callback)
            log.event("BLE_SCAN_STARTED")
        } catch (e: Exception) {
            if (generation == scanGeneration.get()) {
                scanning = false
                scanner = null
                scanCallback = null
                scanGeneration.incrementAndGet()
            }
            log.event("BLE_SCAN_FAILED", mapOf("error" to describe(e)))
        }
    }

    fun stopScan() {
        if (!scanning) return
        val callback = scanCallback
        val leScanner = scanner
        scanning = false
        // Invalidate in-flight callbacks before unregistering the scan.
        scanGeneration.incrementAndGet()
        try {
            if (callback != null) leScanner?.stopScan(callback)
        } catch (e: Exception) {
            log.event("BLE_SCAN_FAILED", mapOf("error" to describe(e)))
        }
        scanner = null
        scanCallback = null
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
        // Assign state and capture the generation BEFORE startAdvertising:
        // onStartSuccess may run on a binder thread before this call
        // returns, and an early onStartFailure must not be overwritten
        // back to advertising = true afterwards.
        val hex = payload.toHex()
        val generation = advertiseGeneration.incrementAndGet()
        val callback = newAdvertiseCallback(generation, hex)
        advertisePayloadHex = hex
        advertising = true
        advertiser = leAdvertiser
        advertiseCallback = callback
        try {
            leAdvertiser.startAdvertising(settings, advertiseData, callback)
        } catch (e: Exception) {
            if (generation == advertiseGeneration.get()) {
                advertising = false
                advertiser = null
                advertisePayloadHex = null
                advertiseCallback = null
                advertiseGeneration.incrementAndGet()
            }
            log.event("BLE_ADVERTISE_FAILED", mapOf("error" to describe(e)))
        }
    }

    fun stopAdvertise() {
        val callback = advertiseCallback
        val leAdvertiser = advertiser
        if (!advertising && leAdvertiser == null && callback == null) return
        advertising = false
        // Invalidate in-flight callbacks before unregistering so a late
        // onStartSuccess cannot log STARTED after STOPPED.
        advertiseGeneration.incrementAndGet()
        try {
            if (callback != null) leAdvertiser?.stopAdvertising(callback)
        } catch (e: Exception) {
            log.event("BLE_ADVERTISE_FAILED", mapOf("error" to describe(e)))
        }
        advertiser = null
        advertisePayloadHex = null
        advertiseCallback = null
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
