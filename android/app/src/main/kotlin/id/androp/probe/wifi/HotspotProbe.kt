package id.androp.probe.wifi

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
import id.androp.probe.ProbeLog
import java.net.Inet4Address
import java.net.NetworkInterface
import java.util.concurrent.atomic.AtomicInteger

/**
 * Local-only hotspot probe (`WifiManager.startLocalOnlyHotspot`).
 *
 * [start] emits `HOTSPOT_STARTED` with the fields `ssid`,
 * `gatewayIp`, and `interfaces` — never the passphrase, so the
 * persisted probe log cannot leak the live hotspot credential.
 * The passphrase travels only in the map handed to [start]'s
 * `onStarted` callback (transient, in-memory operator delivery).
 * `gatewayIp` is the IPv4 address of the
 * hotspot interface (derived in the `onStarted` reservation callback
 * from the interface addresses) so a later responder can bind to it.
 * Unavailable API/permission is a safe no-op emitting
 * `WIFI_PATH_UNSUPPORTED`; asynchronous failures emit
 * `HOTSPOT_FAILED`. Nothing throws back to Dart.
 *
 * [stop] cancels the previous callback: it bumps the generation first
 * (so a late `onStarted` closes its own reservation and is ignored)
 * and then closes the reservation, which unregisters the callback
 * with the framework. [start] calls [stop] before starting again.
 */
class HotspotProbe(
    context: Context,
    private val log: ProbeLog,
) {
    private val appContext: Context = context.applicationContext
    private val handler = Handler(Looper.getMainLooper())

    private val wifiManager: WifiManager? =
        appContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager

    @Volatile private var reservation: WifiManager.LocalOnlyHotspotReservation? = null
    @Volatile private var hotspotCallback: WifiManager.LocalOnlyHotspotCallback? = null
    @Volatile private var starting = false

    // Bumped on every start/stop/failure transition so callbacks from a
    // superseded start are ignored, mirroring `BleProbe`.
    private val generation = AtomicInteger(0)

    fun start(onStarted: (Map<String, String>) -> Unit) {
        try {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
                unsupported("api_unavailable")
                return
            }
            if (!wifiPermissionGranted()) {
                unsupported("permission_missing")
                return
            }
            val manager = wifiManager
            if (manager == null) {
                unsupported("manager_unavailable")
                return
            }
            // Cancel the previous callback/reservation before restarting.
            if (reservation != null || starting) stop()

            // Assign state and capture the generation BEFORE
            // startLocalOnlyHotspot so a callback can never observe
            // uninitialized state.
            val gen = generation.incrementAndGet()
            val callback = object : WifiManager.LocalOnlyHotspotCallback() {
                override fun onStarted(reservation: WifiManager.LocalOnlyHotspotReservation) {
                    if (gen != generation.get()) {
                        try {
                            reservation.close()
                        } catch (e: Exception) {
                            // Stale reservation dropped either way.
                        }
                        return
                    }
                    this@HotspotProbe.reservation = reservation
                    starting = false
                    val fields = startedFields(reservation)
                    // The passphrase stays out of the persisted log;
                    // only the transient callback map carries it.
                    log.event("HOTSPOT_STARTED", fields - "passphrase")
                    try {
                        onStarted(fields)
                    } catch (e: Exception) {
                        log.event(
                            "HOTSPOT_FAILED",
                            mapOf("error" to describe(e)),
                        )
                    }
                }

                override fun onFailed(reason: Int) {
                    if (gen != generation.get()) return
                    generation.incrementAndGet()
                    starting = false
                    this@HotspotProbe.reservation = null
                    hotspotCallback = null
                    log.event(
                        "HOTSPOT_FAILED",
                        mapOf("errorCode" to reason.toString()),
                    )
                }

                override fun onStopped() {
                    if (gen != generation.get()) return
                    generation.incrementAndGet()
                    starting = false
                    this@HotspotProbe.reservation = null
                    hotspotCallback = null
                    log.event(
                        "HOTSPOT_FAILED",
                        mapOf("error" to "stopped"),
                    )
                }
            }
            starting = true
            hotspotCallback = callback
            try {
                manager.startLocalOnlyHotspot(callback, handler)
            } catch (e: SecurityException) {
                if (gen == generation.get()) {
                    generation.incrementAndGet()
                    starting = false
                    hotspotCallback = null
                    unsupported("permission_missing", error = describe(e))
                }
            } catch (e: Exception) {
                if (gen == generation.get()) {
                    generation.incrementAndGet()
                    starting = false
                    hotspotCallback = null
                    log.event(
                        "HOTSPOT_FAILED",
                        mapOf("error" to describe(e)),
                    )
                }
            }
        } catch (e: Exception) {
            log.event("HOTSPOT_FAILED", mapOf("error" to describe(e)))
        }
    }

    fun stop() {
        // Invalidate in-flight callbacks before closing the reservation
        // (closing is what unregisters the callback with the framework).
        generation.incrementAndGet()
        val current = reservation
        reservation = null
        hotspotCallback = null
        starting = false
        if (current != null) {
            try {
                current.close()
            } catch (e: Exception) {
                log.event("HOTSPOT_FAILED", mapOf("error" to describe(e)))
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun startedFields(
        reservation: WifiManager.LocalOnlyHotspotReservation,
    ): Map<String, String> {
        val ssid = try {
            // getSoftApConfiguration() is API 30+; calling it on API 29
            // (minSdk) would throw NoSuchMethodError, which catch
            // (Exception) cannot handle. Fall back to the legacy
            // WifiConfiguration SSID (surrounding quotes trimmed) below 30.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                reservation.softApConfiguration?.ssid
                    ?: reservation.wifiConfiguration?.SSID?.trim('"')
                    ?: ""
            } else {
                reservation.wifiConfiguration?.SSID?.trim('"') ?: ""
            }
        } catch (e: Exception) {
            ""
        }
        // The reservation-owning app can read its own ephemeral
        // passphrase; framework dumps mask it, and the Mac side
        // needs it to join the hotspot. Best-effort like the SSID.
        val passphrase = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                reservation.softApConfiguration?.passphrase
                    ?: reservation.wifiConfiguration?.preSharedKey?.trim('"')
                    ?: ""
            } else {
                reservation.wifiConfiguration?.preSharedKey?.trim('"') ?: ""
            }
        } catch (e: Exception) {
            ""
        }

        val interfaceNames = mutableListOf<String>()
        val candidates = mutableListOf<AddressCandidate>()
        try {
            NetworkInterface.getNetworkInterfaces()?.toList().orEmpty().forEach { iface ->
                interfaceNames += iface.name
                val isUp = try {
                    iface.isUp
                } catch (e: Exception) {
                    false
                }
                if (!isUp) return@forEach
                try {
                    iface.inetAddresses?.toList().orEmpty().forEach { address ->
                        if (address is Inet4Address &&
                            !address.isLoopbackAddress &&
                            !address.isLinkLocalAddress &&
                            !address.isAnyLocalAddress
                        ) {
                            candidates += AddressCandidate(
                                iface.name,
                                address.hostAddress ?: "",
                            )
                        }
                    }
                } catch (e: Exception) {
                    // Skip this interface; enumeration continues.
                }
            }
        } catch (e: Exception) {
            // Interface enumeration is best-effort evidence.
        }

        return mapOf(
            "ssid" to ssid,
            "passphrase" to passphrase,
            "gatewayIp" to pickGatewayIp(candidates),
            "interfaces" to interfaceNames.joinToString(","),
        )
    }

    private fun pickGatewayIp(candidates: List<AddressCandidate>): String {
        // Prefer an AP-like interface, then a ".1" gateway address on a
        // non-STA interface, then any ".1", then the first IPv4 address.
        candidates.firstOrNull { isApLike(it.interfaceName) }?.let { return it.address }
        candidates.firstOrNull {
            it.address.endsWith(".1") && it.interfaceName != "wlan0"
        }?.let { return it.address }
        candidates.firstOrNull { it.address.endsWith(".1") }?.let { return it.address }
        return candidates.firstOrNull()?.address ?: ""
    }

    private fun isApLike(interfaceName: String): Boolean {
        val name = interfaceName.lowercase()
        return name.startsWith("ap") ||
            name.contains("softap") ||
            name.contains("hostap") ||
            name == "wlan1" ||
            name == "swlan0"
    }

    private fun wifiPermissionGranted(): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            return granted(Manifest.permission.NEARBY_WIFI_DEVICES) ||
                granted(Manifest.permission.ACCESS_FINE_LOCATION)
        }
        return granted(Manifest.permission.ACCESS_FINE_LOCATION)
    }

    private fun granted(permission: String): Boolean =
        ContextCompat.checkSelfPermission(appContext, permission) ==
            PackageManager.PERMISSION_GRANTED

    private fun unsupported(reason: String, error: String? = null) {
        val fields = mutableMapOf("path" to "hotspot", "reason" to reason)
        if (error != null) fields["error"] = error
        log.event("WIFI_PATH_UNSUPPORTED", fields)
    }

    private fun describe(e: Exception): String =
        e.message ?: e.javaClass.simpleName

    private data class AddressCandidate(
        val interfaceName: String,
        val address: String,
    )
}
