package id.androp.probe.wifi

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.Manifest
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.net.wifi.aware.AttachCallback
import android.net.wifi.aware.DiscoverySessionCallback
import android.net.wifi.aware.PeerHandle
import android.net.wifi.aware.PublishConfig
import android.net.wifi.aware.PublishDiscoverySession
import android.net.wifi.aware.SubscribeConfig
import android.net.wifi.aware.SubscribeDiscoverySession
import android.net.wifi.aware.WifiAwareManager
import android.net.wifi.aware.WifiAwareSession
import android.net.wifi.p2p.WifiP2pDeviceList
import android.net.wifi.p2p.WifiP2pManager
import androidx.core.content.ContextCompat
import id.androp.probe.ProbeLog
import java.nio.charset.StandardCharsets
import java.util.concurrent.atomic.AtomicInteger

/**
 * Wi-Fi Direct peer discovery and Wi-Fi Aware publish/subscribe probe.
 *
 * Every entry point is a safe no-op emitting `WIFI_PATH_UNSUPPORTED` when
 * the system feature, permission, or manager is unavailable; expected
 * failures become events and callbacks never throw back to Dart.
 * Callbacks are generation-guarded (as in `BleProbe`): state is assigned
 * before `discoverPeers`/`publish`/`subscribe` is invoked and each
 * start/stop transition bumps a generation counter so stale callbacks
 * from a superseded session cannot log events after [stopAll].
 */
class P2pAwareProbe(
    context: Context,
    private val log: ProbeLog,
) {
    private val appContext: Context = context.applicationContext
    private val handler = Handler(Looper.getMainLooper())

    private val p2pManager: WifiP2pManager? =
        appContext.getSystemService(Context.WIFI_P2P_SERVICE) as? WifiP2pManager
    private val awareManager: WifiAwareManager? =
        appContext.getSystemService(Context.WIFI_AWARE_SERVICE) as? WifiAwareManager

    @Volatile private var p2pChannel: WifiP2pManager.Channel? = null
    @Volatile private var p2pDiscovering = false
    @Volatile private var awareSession: WifiAwareSession? = null
    @Volatile private var publishSession: PublishDiscoverySession? = null
    @Volatile private var subscribeSession: SubscribeDiscoverySession? = null

    private val p2pGeneration = AtomicInteger(0)
    private val publishGeneration = AtomicInteger(0)
    private val subscribeGeneration = AtomicInteger(0)

    private val awareSessionsLock = Any()
    private val awareSessions = mutableSetOf<WifiAwareSession>()

    private val receiverLock = Any()
    @Volatile private var peerReceiverRegistered = false

    private val peerReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == WifiP2pManager.WIFI_P2P_PEERS_CHANGED_ACTION) {
                requestPeersNow(p2pGeneration.get())
            }
        }
    }

    fun discoverP2p() {
        try {
            if (p2pDiscovering) return
            if (!hasFeature(PackageManager.FEATURE_WIFI_DIRECT)) {
                unsupported("p2p", "feature_unsupported")
                return
            }
            if (!wifiPermissionGranted()) {
                unsupported("p2p", "permission_missing")
                return
            }
            val manager = p2pManager
            if (manager == null) {
                unsupported("p2p", "manager_unavailable")
                return
            }
            val channel = p2pChannel ?: manager.initialize(
                appContext,
                Looper.getMainLooper(),
                null,
            )?.also { p2pChannel = it }
            if (channel == null) {
                unsupported("p2p", "channel_unavailable")
                return
            }
            // Assign state and capture the generation BEFORE discoverPeers:
            // callbacks may run on binder threads as soon as it returns.
            val generation = p2pGeneration.incrementAndGet()
            p2pDiscovering = true
            registerPeerReceiver()
            try {
                manager.discoverPeers(
                    channel,
                    object : WifiP2pManager.ActionListener {
                        override fun onSuccess() {
                            if (generation != p2pGeneration.get()) return
                            requestPeersNow(generation)
                        }

                        override fun onFailure(reasonCode: Int) {
                            if (generation != p2pGeneration.get()) return
                            p2pDiscovering = false
                            unsupported(
                                "p2p",
                                "discover_failed",
                                errorCode = reasonCode.toString(),
                            )
                        }
                    },
                )
            } catch (e: Exception) {
                if (generation == p2pGeneration.get()) {
                    p2pDiscovering = false
                }
                unsupported("p2p", "discover_failed", error = describe(e))
            }
        } catch (e: Exception) {
            unsupported("p2p", "discover_failed", error = describe(e))
        }
    }

    fun publishAware() {
        try {
            if (!awareUsable("publish")) return
            val generation = publishGeneration.incrementAndGet()
            val session = awareSession
            if (session != null) {
                startPublish(session, generation)
            } else {
                attachAware(generation, "publish") { startPublish(it, generation) }
            }
        } catch (e: Exception) {
            unsupported("aware", "publish_failed", error = describe(e))
        }
    }

    fun subscribeAware() {
        try {
            if (!awareUsable("subscribe")) return
            val generation = subscribeGeneration.incrementAndGet()
            val session = awareSession
            if (session != null) {
                startSubscribe(session, generation)
            } else {
                attachAware(generation, "subscribe") { startSubscribe(it, generation) }
            }
        } catch (e: Exception) {
            unsupported("aware", "subscribe_failed", error = describe(e))
        }
    }

    fun stopAll() {
        // Invalidate in-flight callbacks before tearing anything down.
        p2pGeneration.incrementAndGet()
        publishGeneration.incrementAndGet()
        subscribeGeneration.incrementAndGet()
        p2pDiscovering = false

        try {
            val manager = p2pManager
            val channel = p2pChannel
            if (manager != null && channel != null) {
                manager.stopPeerDiscovery(channel, null)
            }
        } catch (e: Exception) {
            unsupported("p2p", "stop_failed", error = describe(e))
        }
        try {
            p2pChannel?.close()
        } catch (e: Exception) {
            unsupported("p2p", "stop_failed", error = describe(e))
        }
        p2pChannel = null
        unregisterPeerReceiver()

        try {
            publishSession?.close()
        } catch (e: Exception) {
            // Cleanup continues; the session is dropped either way.
        }
        publishSession = null
        try {
            subscribeSession?.close()
        } catch (e: Exception) {
            // Cleanup continues; the session is dropped either way.
        }
        subscribeSession = null

        val sessions = synchronized(awareSessionsLock) {
            val copy = awareSessions.toList()
            awareSessions.clear()
            copy
        }
        sessions.forEach { session ->
            try {
                session.close()
            } catch (e: Exception) {
                // Cleanup continues; remaining sessions are still closed.
            }
        }
        awareSession = null
    }

    private fun startPublish(session: WifiAwareSession, generation: Int) {
        try {
            try {
                publishSession?.close()
            } catch (e: Exception) {
                // Replacing the previous publish session; keep going.
            }
            publishSession = null
            val config = PublishConfig.Builder()
                .setServiceName(SERVICE_NAME)
                .setServiceSpecificInfo(SERVICE_NAME.toByteArray(StandardCharsets.UTF_8))
                .build()
            val callback = object : DiscoverySessionCallback() {
                override fun onPublishStarted(session: PublishDiscoverySession) {
                    if (generation != publishGeneration.get()) return
                    publishSession = session
                    log.event(
                        "AWARE_PUBLISH_STARTED",
                        mapOf("serviceName" to SERVICE_NAME),
                    )
                }

                override fun onMessageReceived(peerHandle: PeerHandle, message: ByteArray) {
                    if (generation != publishGeneration.get()) return
                    log.event(
                        "AWARE_PEER_SEEN",
                        mapOf(
                            "peer" to peerHandle.hashCode().toString(),
                            "messageHex" to message.toHex(),
                        ),
                    )
                }

                override fun onSessionConfigFailed() {
                    if (generation != publishGeneration.get()) return
                    publishSession = null
                    unsupported("aware", "publish_session_config_failed")
                }

                override fun onSessionTerminated() {
                    if (generation != publishGeneration.get()) return
                    publishSession = null
                    unsupported("aware", "publish_session_terminated")
                }
            }
            session.publish(config, callback, handler)
        } catch (e: Exception) {
            if (generation == publishGeneration.get()) {
                publishSession = null
                unsupported("aware", "publish_failed", error = describe(e))
            }
        }
    }

    private fun startSubscribe(session: WifiAwareSession, generation: Int) {
        try {
            try {
                subscribeSession?.close()
            } catch (e: Exception) {
                // Replacing the previous subscribe session; keep going.
            }
            subscribeSession = null
            val config = SubscribeConfig.Builder()
                .setServiceName(SERVICE_NAME)
                .setServiceSpecificInfo(SERVICE_NAME.toByteArray(StandardCharsets.UTF_8))
                .build()
            val callback = object : DiscoverySessionCallback() {
                override fun onSubscribeStarted(session: SubscribeDiscoverySession) {
                    if (generation != subscribeGeneration.get()) return
                    subscribeSession = session
                }

                override fun onServiceDiscovered(
                    peerHandle: PeerHandle,
                    serviceSpecificInfo: ByteArray,
                    matchFilter: List<ByteArray>,
                ) {
                    if (generation != subscribeGeneration.get()) return
                    log.event(
                        "AWARE_PEER_SEEN",
                        mapOf(
                            "peer" to peerHandle.hashCode().toString(),
                            "serviceSpecificInfoHex" to serviceSpecificInfo.toHex(),
                        ),
                    )
                }

                override fun onMessageReceived(peerHandle: PeerHandle, message: ByteArray) {
                    if (generation != subscribeGeneration.get()) return
                    log.event(
                        "AWARE_PEER_SEEN",
                        mapOf(
                            "peer" to peerHandle.hashCode().toString(),
                            "messageHex" to message.toHex(),
                        ),
                    )
                }

                override fun onSessionConfigFailed() {
                    if (generation != subscribeGeneration.get()) return
                    subscribeSession = null
                    unsupported("aware", "subscribe_session_config_failed")
                }

                override fun onSessionTerminated() {
                    if (generation != subscribeGeneration.get()) return
                    subscribeSession = null
                    unsupported("aware", "subscribe_session_terminated")
                }
            }
            session.subscribe(config, callback, handler)
        } catch (e: Exception) {
            if (generation == subscribeGeneration.get()) {
                subscribeSession = null
                unsupported("aware", "subscribe_failed", error = describe(e))
            }
        }
    }

    private fun attachAware(
        generation: Int,
        mode: String,
        onReady: (WifiAwareSession) -> Unit,
    ) {
        val manager = awareManager ?: run {
            unsupported("aware", "manager_unavailable")
            return
        }
        val generationCounter =
            if (mode == "publish") publishGeneration else subscribeGeneration
        var attachedSession: WifiAwareSession? = null
        val callback = object : AttachCallback() {
            override fun onAttached(session: WifiAwareSession) {
                attachedSession = session
                synchronized(awareSessionsLock) { awareSessions += session }
                awareSession = session
                if (generation != generationCounter.get()) {
                    closeAwareSession(session)
                    return
                }
                onReady(session)
            }

            override fun onAttachFailed() {
                if (generation != generationCounter.get()) return
                unsupported("aware", "${mode}_attach_failed")
            }

            override fun onAwareSessionTerminated() {
                val session = attachedSession
                if (session != null) {
                    synchronized(awareSessionsLock) { awareSessions -= session }
                    if (awareSession === session) awareSession = null
                }
                if (generation != generationCounter.get()) return
                if (mode == "publish") {
                    publishSession = null
                } else {
                    subscribeSession = null
                }
                unsupported("aware", "${mode}_session_terminated")
            }
        }
        try {
            manager.attach(callback, handler)
        } catch (e: Exception) {
            if (generation == generationCounter.get()) {
                unsupported("aware", "${mode}_attach_failed", error = describe(e))
            }
        }
    }

    private fun requestPeersNow(generation: Int) {
        val manager = p2pManager ?: return
        val channel = p2pChannel ?: return
        try {
            manager.requestPeers(channel) { peerList: WifiP2pDeviceList ->
                if (generation != p2pGeneration.get()) return@requestPeers
                val peers = peerList.deviceList.orEmpty().toList()
                log.event(
                    "P2P_PEERS",
                    mapOf(
                        "count" to peers.size.toString(),
                        "peers" to peers.joinToString(";") { peer ->
                            "${peer.deviceName}@${peer.deviceAddress}"
                        },
                    ),
                )
            }
        } catch (e: Exception) {
            if (generation == p2pGeneration.get()) {
                unsupported("p2p", "peer_request_failed", error = describe(e))
            }
        }
    }

    private fun registerPeerReceiver() {
        synchronized(receiverLock) {
            if (peerReceiverRegistered) return
            try {
                val filter = IntentFilter().apply {
                    addAction(WifiP2pManager.WIFI_P2P_PEERS_CHANGED_ACTION)
                }
                ContextCompat.registerReceiver(
                    appContext,
                    peerReceiver,
                    filter,
                    ContextCompat.RECEIVER_NOT_EXPORTED,
                )
                peerReceiverRegistered = true
            } catch (e: Exception) {
                unsupported("p2p", "receiver_register_failed", error = describe(e))
            }
        }
    }

    private fun unregisterPeerReceiver() {
        synchronized(receiverLock) {
            if (!peerReceiverRegistered) return
            try {
                appContext.unregisterReceiver(peerReceiver)
            } catch (e: Exception) {
                // Already unregistered; the flag below still clears.
            }
            peerReceiverRegistered = false
        }
    }

    private fun awareUsable(mode: String): Boolean {
        if (!hasFeature(PackageManager.FEATURE_WIFI_AWARE)) {
            unsupported("aware", "feature_unsupported")
            return false
        }
        if (!wifiPermissionGranted()) {
            unsupported("aware", "permission_missing")
            return false
        }
        val manager = awareManager
        if (manager == null) {
            unsupported("aware", "manager_unavailable")
            return false
        }
        val available = try {
            manager.isAvailable
        } catch (e: Exception) {
            false
        }
        if (!available) {
            unsupported("aware", "${mode}_unavailable")
            return false
        }
        return true
    }

    private fun closeAwareSession(session: WifiAwareSession) {
        synchronized(awareSessionsLock) { awareSessions -= session }
        if (awareSession === session) awareSession = null
        try {
            session.close()
        } catch (e: Exception) {
            // Session is dropped either way.
        }
    }

    private fun hasFeature(feature: String): Boolean =
        appContext.packageManager.hasSystemFeature(feature)

    private fun wifiPermissionGranted(): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            // Either nearby-devices or fine location satisfies the
            // platform check across manifest flag combinations; a
            // SecurityException from the framework is still caught
            // by the callers and reported as an event.
            return granted(Manifest.permission.NEARBY_WIFI_DEVICES) ||
                granted(Manifest.permission.ACCESS_FINE_LOCATION)
        }
        return granted(Manifest.permission.ACCESS_FINE_LOCATION)
    }

    private fun granted(permission: String): Boolean =
        ContextCompat.checkSelfPermission(appContext, permission) ==
            PackageManager.PERMISSION_GRANTED

    private fun unsupported(
        path: String,
        reason: String,
        error: String? = null,
        errorCode: String? = null,
    ) {
        val fields = mutableMapOf("path" to path, "reason" to reason)
        if (error != null) fields["error"] = error
        if (errorCode != null) fields["errorCode"] = errorCode
        log.event("WIFI_PATH_UNSUPPORTED", fields)
    }

    private fun describe(e: Exception): String =
        e.message ?: e.javaClass.simpleName

    private fun ByteArray.toHex(): String =
        joinToString("") { "%02x".format(it) }

    companion object {
        const val SERVICE_NAME = "AndropProbe"
    }
}
