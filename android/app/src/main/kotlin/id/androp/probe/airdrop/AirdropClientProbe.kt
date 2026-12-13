package id.androp.probe.airdrop

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import id.androp.probe.ProbeLog
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetSocketAddress
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509TrustManager

/**
 * Discovery client probe: resolves `_airdrop._tcp` over NSD, opens a
 * TLS connection to the resolved host/port, and issues `GET /Info`.
 *
 * The trust manager accepts any certificate chain (this is a probe,
 * not a trust decision) but the leaf certificate fingerprint is
 * always recorded in `CLIENT_INFO_OK` so the session evidence can
 * identify the peer. Results are reported only as [ProbeLog] events
 * from the background thread spawned by [discoverAndProbeInfo];
 * nothing blocks the calling (main) thread.
 *
 * The constructor's [Context] is optional/nullable so the class can
 * be instantiated without Android services in JVM tests; on device
 * the channel passes the activity and missing managers/services are
 * reported as `CLIENT_INFO_FAILED` events instead of throwing.
 */
class AirdropClientProbe(
    private val log: ProbeLog,
    context: Context? = null,
) {
    private val appContext: Context? = context?.applicationContext
    private val nsdManager: NsdManager? =
        appContext?.getSystemService(Context.NSD_SERVICE) as? NsdManager
    private val wifiManager: WifiManager? =
        appContext?.getSystemService(Context.WIFI_SERVICE) as? WifiManager

    fun discoverAndProbeInfo(timeoutSec: Long = 20) {
        val thread = Thread(
            { runDiscovery(timeoutSec) },
            "androp-client-probe",
        )
        thread.isDaemon = true
        thread.start()
    }

    private fun runDiscovery(timeoutSec: Long) {
        val waitSec = timeoutSec.coerceIn(1, MAX_TIMEOUT_SEC)
        val manager = nsdManager
        if (manager == null) {
            log.event(
                "CLIENT_INFO_FAILED",
                mapOf("error" to "nsd_manager_unavailable"),
            )
            return
        }

        val multicastLock = acquireMulticastLock()
        try {
            val resolved = AtomicReference<NsdServiceInfo?>()
            val resolveError = AtomicReference<String?>()
            val latch = CountDownLatch(1)
            val discoveryListener = object : NsdManager.DiscoveryListener {
                override fun onDiscoveryStarted(serviceType: String?) {
                    // Nothing to record until a service resolves.
                }

                // resolveService is the pre-API-34 NSD resolve API;
                // minSdk is 29, so the deprecated call is required.
                @Suppress("DEPRECATION")
                override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                    try {
                        manager.resolveService(
                            serviceInfo,
                            object : NsdManager.ResolveListener {
                                override fun onServiceResolved(info: NsdServiceInfo) {
                                    resolved.set(info)
                                    latch.countDown()
                                }

                                override fun onResolveFailed(
                                    info: NsdServiceInfo,
                                    errorCode: Int,
                                ) {
                                    resolveError.set(errorCode.toString())
                                    // Keep waiting for another candidate
                                    // until the timeout expires.
                                }
                            },
                        )
                    } catch (e: Exception) {
                        resolveError.set(describe(e))
                    }
                }

                override fun onServiceLost(serviceInfo: NsdServiceInfo?) {
                    // Lost services are ignored; resolution of any
                    // other candidate (or the timeout) decides.
                }

                override fun onDiscoveryStopped(serviceType: String?) {
                    // No event: stop is part of the probe lifecycle.
                }

                override fun onStartDiscoveryFailed(
                    serviceType: String?,
                    errorCode: Int,
                ) {
                    resolveError.set(errorCode.toString())
                    latch.countDown()
                }

                override fun onStopDiscoveryFailed(
                    serviceType: String?,
                    errorCode: Int,
                ) {
                    // Best-effort cleanup; the probe result is already
                    // decided by resolve/timeout above.
                }
            }

            var discoveryStarted = false
            try {
                manager.discoverServices(
                    AirdropResponderProbe.SERVICE_TYPE,
                    NsdManager.PROTOCOL_DNS_SD,
                    discoveryListener,
                )
                discoveryStarted = true
            } catch (e: Exception) {
                log.event(
                    "CLIENT_INFO_FAILED",
                    mapOf("error" to describe(e)),
                )
                return
            }

            try {
                latch.await(waitSec, TimeUnit.SECONDS)
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                log.event(
                    "CLIENT_INFO_FAILED",
                    mapOf("error" to "interrupted"),
                )
                return
            } finally {
                if (discoveryStarted) {
                    try {
                        manager.stopServiceDiscovery(discoveryListener)
                    } catch (e: Exception) {
                        // Best-effort cleanup only.
                    }
                }
            }

            val service = resolved.get()
            if (service == null) {
                log.event(
                    "CLIENT_INFO_FAILED",
                    mapOf(
                        "error" to (resolveError.get() ?: "discovery_timeout"),
                        "timeoutSec" to waitSec.toString(),
                    ),
                )
                return
            }
            probeInfo(service, waitSec)
        } finally {
            releaseMulticastLock(multicastLock)
        }
    }

    @Suppress("DEPRECATION")
    private fun probeInfo(service: NsdServiceInfo, timeoutSec: Long) {
        val host = service.host
        val port = service.port
        val serviceName = service.serviceName ?: ""
        if (host == null) {
            log.event(
                "CLIENT_INFO_FAILED",
                mapOf(
                    "error" to "resolve_no_host",
                    "serviceName" to serviceName,
                ),
            )
            return
        }
        val timeoutMs = (timeoutSec * 1000).toInt()
        var fingerprint: String? = null
        try {
            val sslContext = SSLContext.getInstance("TLS")
            sslContext.init(
                null,
                arrayOf(trustAllManager()),
                SecureRandom(),
            )
            val socket = sslContext.socketFactory.createSocket() as SSLSocket
            socket.connect(InetSocketAddress(host, port), timeoutMs)
            socket.soTimeout = timeoutMs
            socket.use { connected ->
                connected.startHandshake()
                fingerprint = leafFingerprint(connected)
                val request = "GET /Info HTTP/1.1\r\n" +
                    "Host: ${host.hostAddress}:$port\r\n" +
                    "Connection: close\r\n" +
                    "\r\n"
                connected.outputStream.write(
                    request.toByteArray(StandardCharsets.UTF_8),
                )
                connected.outputStream.flush()
                val reader = BufferedReader(
                    InputStreamReader(
                        connected.inputStream,
                        StandardCharsets.UTF_8,
                    ),
                )
                val statusLine = reader.readLine()
                val status = statusLine
                    ?.split(' ')
                    ?.getOrNull(1)
                    ?.toIntOrNull()
                if (status == null) {
                    val fields = mutableMapOf(
                        "error" to "bad_response",
                        "host" to (host.hostAddress ?: ""),
                        "port" to port.toString(),
                        "serviceName" to serviceName,
                    )
                    fingerprint?.let {
                        fields["fingerprintSha256"] = it
                        fields["fingerprint"] = it
                    }
                    log.event("CLIENT_INFO_FAILED", fields)
                } else {
                    val fields = mutableMapOf(
                        "status" to status.toString(),
                        "host" to (host.hostAddress ?: ""),
                        "port" to port.toString(),
                        "serviceName" to serviceName,
                    )
                    fingerprint?.let {
                        fields["fingerprintSha256"] = it
                        fields["fingerprint"] = it
                    }
                    log.event("CLIENT_INFO_OK", fields)
                }
            }
        } catch (e: Exception) {
            val fields = mutableMapOf(
                "error" to describe(e),
                "host" to (host.hostAddress ?: ""),
                "port" to port.toString(),
                "serviceName" to serviceName,
            )
            fingerprint?.let {
                fields["fingerprintSha256"] = it
                fields["fingerprint"] = it
            }
            log.event("CLIENT_INFO_FAILED", fields)
        }
    }

    private fun leafFingerprint(socket: SSLSocket): String? {
        val certificate = socket.session.peerCertificates
            .firstOrNull() as? X509Certificate ?: return null
        val digest = MessageDigest.getInstance("SHA-256")
        return digest.digest(certificate.encoded)
            .joinToString("") { "%02x".format(it) }
    }

    private fun trustAllManager(): X509TrustManager =
        object : X509TrustManager {
            override fun checkClientTrusted(
                chain: Array<out X509Certificate>?,
                authType: String?,
            ) {
                // Probe trust manager: accepts any chain; the leaf
                // fingerprint is recorded by the caller instead.
            }

            override fun checkServerTrusted(
                chain: Array<out X509Certificate>?,
                authType: String?,
            ) {
                // Probe trust manager: accepts any chain; the leaf
                // fingerprint is recorded by the caller instead.
            }

            override fun getAcceptedIssuers(): Array<X509Certificate> =
                emptyArray()
        }

    private fun acquireMulticastLock(): WifiManager.MulticastLock? {
        val manager = wifiManager ?: return null
        return try {
            @Suppress("DEPRECATION")
            manager.createMulticastLock(MULTICAST_LOCK_TAG).apply {
                setReferenceCounted(false)
                acquire()
            }
        } catch (e: Exception) {
            // mDNS may still work without the lock (for example on a
            // hotspot interface); discovery failure is reported via
            // CLIENT_INFO_FAILED if nothing resolves.
            null
        }
    }

    private fun releaseMulticastLock(lock: WifiManager.MulticastLock?) {
        if (lock == null) return
        try {
            if (lock.isHeld) lock.release()
        } catch (e: Exception) {
            // Best-effort cleanup only.
        }
    }

    private fun describe(e: Exception): String =
        e.message ?: e.javaClass.simpleName

    companion object {
        private const val MAX_TIMEOUT_SEC = 600L
        private const val MULTICAST_LOCK_TAG = "androp-probe-mdns"
    }
}
