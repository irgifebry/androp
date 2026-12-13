package id.androp.probe

import android.Manifest
import android.app.Activity
import android.os.Build
import androidx.core.app.ActivityCompat
import id.androp.probe.ble.BleProbe
import id.androp.probe.wifi.HotspotProbe
import id.androp.probe.wifi.P2pAwareProbe
import io.flutter.embedding.engine.FlutterEngine
import io.flutter.plugin.common.EventChannel
import io.flutter.plugin.common.MethodChannel

/**
 * Registers the probe method/event channels with the Flutter engine.
 *
 * `inventory`, `requestRuntimePermissions`, the BLE scan/advertise
 * methods, and the Wi-Fi Direct/Aware/LocalOnlyHotspot methods are
 * implemented here. Methods owned by later probe phases reply
 * `notImplemented` explicitly (never crash, never fake success) until their
 * phase replaces them. Expected probe failures are reported by the probe
 * classes as log events; an unexpected exception escaping a probe call is
 * converted here into a descriptive `PlatformException` result error.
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
    private val p2pAwareProbe: P2pAwareProbe by lazy { P2pAwareProbe(activity, log) }
    private val hotspotProbe: HotspotProbe by lazy { HotspotProbe(activity, log) }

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
                    "p2pDiscover" -> {
                        try {
                            p2pAwareProbe.discoverP2p()
                            result.success(null)
                        } catch (e: Exception) {
                            result.error(
                                "WIFI_PATH_UNSUPPORTED",
                                "p2pDiscover failed: ${describe(e)}",
                                null,
                            )
                        }
                    }
                    "awarePublish" -> {
                        try {
                            p2pAwareProbe.publishAware()
                            result.success(null)
                        } catch (e: Exception) {
                            result.error(
                                "WIFI_PATH_UNSUPPORTED",
                                "awarePublish failed: ${describe(e)}",
                                null,
                            )
                        }
                    }
                    "awareSubscribe" -> {
                        try {
                            p2pAwareProbe.subscribeAware()
                            result.success(null)
                        } catch (e: Exception) {
                            result.error(
                                "WIFI_PATH_UNSUPPORTED",
                                "awareSubscribe failed: ${describe(e)}",
                                null,
                            )
                        }
                    }
                    "wifiStopAll" -> {
                        try {
                            p2pAwareProbe.stopAll()
                            result.success(null)
                        } catch (e: Exception) {
                            result.error(
                                "WIFI_STOP_FAILED",
                                "wifiStopAll failed: ${describe(e)}",
                                null,
                            )
                        }
                    }
                    "hotspotStart" -> {
                        try {
                            // HOTSPOT_STARTED (ssid, gatewayIp, interfaces)
                            // is emitted via ProbeLog when the reservation
                            // arrives; Dart reads gatewayIp from that event.
                            hotspotProbe.start { }
                            result.success(null)
                        } catch (e: Exception) {
                            result.error(
                                "HOTSPOT_FAILED",
                                "hotspotStart failed: ${describe(e)}",
                                null,
                            )
                        }
                    }
                    "hotspotStop" -> {
                        try {
                            hotspotProbe.stop()
                            result.success(null)
                        } catch (e: Exception) {
                            result.error(
                                "HOTSPOT_FAILED",
                                "hotspotStop failed: ${describe(e)}",
                                null,
                            )
                        }
                    }
                    // Implemented by later probe phases:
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
        // Wi-Fi Direct/Aware/hotspot need fine location below Android 13;
        // on Android 13+ the nearby-Wi-Fi-devices permission below applies.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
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

    private fun describe(e: Exception): String =
        e.message ?: e.javaClass.simpleName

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
