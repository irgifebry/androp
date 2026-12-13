package id.androp.probe

import android.Manifest
import android.app.Activity
import android.os.Build
import androidx.core.app.ActivityCompat
import id.androp.probe.ble.BleProbe
import io.flutter.embedding.engine.FlutterEngine
import io.flutter.plugin.common.EventChannel
import io.flutter.plugin.common.MethodChannel

/**
 * Registers the probe method/event channels with the Flutter engine.
 *
 * `inventory`, `requestRuntimePermissions`, and the BLE scan/advertise
 * methods are implemented here. Methods owned by later probe phases reply
 * `notImplemented` explicitly (never crash, never fake success) until their
 * phase replaces them.
 */
class ProbeChannel(
    private val activity: Activity,
    private val engine: FlutterEngine,
) : EventChannel.StreamHandler {

    private var eventSink: EventChannel.EventSink? = null

    val log: ProbeLog = ProbeLog(activity) { name, fields ->
        eventSink?.success(mapOf("name" to name, "fields" to fields))
    }

    private val bleProbe: BleProbe by lazy { BleProbe(activity, log) }

    fun register() {
        MethodChannel(engine.dartExecutor.binaryMessenger, METHODS_CHANNEL)
            .setMethodCallHandler { call, result ->
                when (call.method) {
                    "inventory" -> result.success(
                        DeviceInventoryCollector.snapshot(activity),
                    )
                    "requestRuntimePermissions" -> {
                        requestRuntimePermissions()
                        result.success(null)
                    }
                    "bleScanStart" -> {
                        bleProbe.startScan()
                        result.success(null)
                    }
                    "bleScanStop" -> {
                        bleProbe.stopScan()
                        result.success(null)
                    }
                    "bleAdvertiseStart" -> {
                        val payload = call.arguments as? ByteArray
                        if (payload == null) {
                            result.error(
                                "BAD_PAYLOAD",
                                "bleAdvertiseStart expects a ByteArray payload",
                                null,
                            )
                        } else {
                            bleProbe.startAdvertise(payload)
                            result.success(null)
                        }
                    }
                    "bleAdvertiseStop" -> {
                        bleProbe.stopAdvertise()
                        result.success(null)
                    }
                    // Implemented by later probe phases:
                    // p2pDiscover, awarePublish, awareSubscribe,
                    // wifiStopAll, hotspotStart, hotspotStop,
                    // responderStart, responderStop, clientProbeInfo.
                    else -> result.notImplemented()
                }
            }

        EventChannel(engine.dartExecutor.binaryMessenger, EVENTS_CHANNEL)
            .setStreamHandler(this)
    }

    private fun requestRuntimePermissions() {
        val permissions = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            permissions += Manifest.permission.BLUETOOTH_SCAN
            permissions += Manifest.permission.BLUETOOTH_ADVERTISE
            permissions += Manifest.permission.BLUETOOTH_CONNECT
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            permissions += Manifest.permission.ACCESS_FINE_LOCATION
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            permissions += Manifest.permission.NEARBY_WIFI_DEVICES
        }
        if (permissions.isNotEmpty()) {
            ActivityCompat.requestPermissions(
                activity,
                permissions.toTypedArray(),
                REQUEST_PERMISSIONS_CODE,
            )
        }
    }

    override fun onListen(arguments: Any?, sink: EventChannel.EventSink?) {
        eventSink = sink
    }

    override fun onCancel(arguments: Any?) {
        eventSink = null
    }

    companion object {
        const val METHODS_CHANNEL = "id.androp.probe/platform"
        const val EVENTS_CHANNEL = "id.androp.probe/events"
        private const val REQUEST_PERMISSIONS_CODE = 1
    }
}
