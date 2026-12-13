package id.androp.probe.airdrop

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import id.androp.probe.ProbeLog
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.asn1.x509.BasicConstraints
import org.bouncycastle.asn1.x509.ExtendedKeyUsage
import org.bouncycastle.asn1.x509.Extension
import org.bouncycastle.asn1.x509.KeyPurposeId
import org.bouncycastle.asn1.x509.KeyUsage
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.jce.provider.BouncyCastleProvider
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import java.io.BufferedReader
import java.io.InputStreamReader
import java.math.BigInteger
import java.net.InetAddress
import java.net.Socket
import java.nio.charset.StandardCharsets
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.util.Date
import java.util.concurrent.atomic.AtomicInteger
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLServerSocket

data class ResponderReply(
    val status: Int,
    val contentType: String,
    val body: ByteArray,
)

/**
 * Minimal AirDrop responder probe: registers an `_airdrop._tcp.`
 * NSD service and serves `GET /Info` / `POST /Ask` over TLS on a
 * bound interface, with a runtime-generated self-signed certificate
 * that is held in memory only and never persisted.
 *
 * [route] is pure (no Android, socket, or logging calls) so the
 * routing unit test can run on the JVM with [ProbeLog.noop]; the
 * constructor's [Context] is therefore optional and nullable, and
 * NSD registration is skipped when no manager is available (the TLS
 * socket still starts and a `RESPONDER_FAILED` event records why).
 *
 * [start] assigns all state before starting the accept thread, and
 * [stop] bumps the generation first so in-flight accept/handshake
 * callbacks from a superseded session cannot log stale events after
 * the socket is closed. Closing the server socket unblocks
 * `accept()`, so the accept thread exits cleanly in [stop].
 */
class AirdropResponderProbe(
    private val log: ProbeLog,
    private val port: Int = DEFAULT_PORT,
    context: Context? = null,
) {
    private val appContext: Context? = context?.applicationContext
    private val nsdManager: NsdManager? =
        appContext?.getSystemService(Context.NSD_SERVICE) as? NsdManager

    @Volatile private var running = false
    @Volatile private var serverSocket: SSLServerSocket? = null
    @Volatile private var serverThread: Thread? = null
    @Volatile private var registrationListener: NsdManager.RegistrationListener? = null

    private val generation = AtomicInteger(0)

    private val connectionsLock = Any()
    private val activeSockets = mutableSetOf<Socket>()

    fun serviceName(): String = SERVICE_NAME

    fun route(method: String, path: String): ResponderReply {
        if (method.isEmpty()) {
            return ResponderReply(
                400,
                "text/plain",
                "Bad Request".toByteArray(StandardCharsets.UTF_8),
            )
        }
        val cleanPath = path.substringBefore('?')
        return when {
            method == "GET" && cleanPath == "/Info" -> ResponderReply(
                200,
                "text/xml",
                infoPlist().toByteArray(StandardCharsets.UTF_8),
            )
            method == "POST" && cleanPath == "/Ask" -> ResponderReply(
                200,
                "text/xml",
                askPlist().toByteArray(StandardCharsets.UTF_8),
            )
            else -> ResponderReply(
                404,
                "text/plain",
                "Not Found".toByteArray(StandardCharsets.UTF_8),
            )
        }
    }

    @Synchronized
    fun start(bindIp: String) {
        if (running) stop()
        val gen = generation.incrementAndGet()
        val socket = try {
            val address =
                if (bindIp.isBlank()) InetAddress.getByName("0.0.0.0")
                else InetAddress.getByName(bindIp.trim())
            val server = serverSslContext().serverSocketFactory
                .createServerSocket(port, BACKLOG, address) as SSLServerSocket
            server
        } catch (e: Exception) {
            log.event(
                "RESPONDER_FAILED",
                mapOf("bindIp" to bindIp, "error" to describe(e)),
            )
            return
        }
        running = true
        serverSocket = socket
        val actualPort = socket.localPort
        registerNsd(gen, actualPort)
        val boundIp = bindIp.ifBlank {
            socket.inetAddress?.hostAddress ?: bindIp
        }
        log.event(
            "RESPONDER_STARTED",
            mapOf("bindIp" to boundIp, "port" to actualPort.toString()),
        )
        val thread = Thread({ serveLoop(gen, socket) }, "androp-responder")
        thread.isDaemon = true
        serverThread = thread
        thread.start()
    }

    @Synchronized
    fun stop() {
        // Invalidate in-flight callbacks before closing sockets and
        // unregistering the NSD service.
        generation.incrementAndGet()
        running = false
        val listener = registrationListener
        registrationListener = null
        if (listener != null) {
            try {
                nsdManager?.unregisterService(listener)
            } catch (e: Exception) {
                // Already unregistered; cleanup continues either way.
            }
        }
        val socket = serverSocket
        serverSocket = null
        try {
            socket?.close()
        } catch (e: Exception) {
            // Closing is best-effort; the accept thread also checks
            // the generation and exits.
        }
        val connections = synchronized(connectionsLock) {
            val copy = activeSockets.toList()
            activeSockets.clear()
            copy
        }
        connections.forEach { conn ->
            try {
                conn.close()
            } catch (e: Exception) {
                // Best-effort close of a client connection.
            }
        }
        val thread = serverThread
        serverThread = null
        if (thread != null && thread !== Thread.currentThread()) {
            try {
                thread.join(STOP_JOIN_MS)
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
            }
        }
    }

    private fun registerNsd(gen: Int, actualPort: Int) {
        val manager = nsdManager
        if (manager == null) {
            log.event(
                "RESPONDER_FAILED",
                mapOf("error" to "nsd_manager_unavailable"),
            )
            return
        }
        val listener = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(serviceInfo: NsdServiceInfo?) {
                // RESPONDER_STARTED is logged by start() after the
                // socket binds; registration adds no extra event.
            }

            override fun onRegistrationFailed(serviceInfo: NsdServiceInfo?, errorCode: Int) {
                if (gen != generation.get()) return
                log.event(
                    "RESPONDER_FAILED",
                    mapOf("errorCode" to errorCode.toString()),
                )
            }

            override fun onServiceUnregistered(serviceInfo: NsdServiceInfo?) {
                // No event: stop() is operator-driven cleanup.
            }

            override fun onUnregistrationFailed(serviceInfo: NsdServiceInfo?, errorCode: Int) {
                if (gen != generation.get()) return
                log.event(
                    "RESPONDER_FAILED",
                    mapOf("errorCode" to errorCode.toString()),
                )
            }
        }
        registrationListener = listener
        try {
            val serviceInfo = NsdServiceInfo().apply {
                serviceName = serviceName()
                serviceType = SERVICE_TYPE
                port = actualPort
            }
            manager.registerService(
                serviceInfo,
                NsdManager.PROTOCOL_DNS_SD,
                listener,
            )
        } catch (e: Exception) {
            if (gen == generation.get()) {
                log.event("RESPONDER_FAILED", mapOf("error" to describe(e)))
            }
        }
    }

    private fun serveLoop(gen: Int, socket: SSLServerSocket) {
        while (running && gen == generation.get()) {
            val connection = try {
                socket.accept()
            } catch (e: Exception) {
                // Closed by stop() (or a failed accept): the loop
                // condition/generation check decides whether to log.
                if (running && gen == generation.get()) {
                    log.event("RESPONDER_FAILED", mapOf("error" to describe(e)))
                }
                break
            }
            synchronized(connectionsLock) { activeSockets += connection }
            val clientThread = Thread(
                { handleClient(gen, connection) },
                "androp-responder-client",
            )
            clientThread.isDaemon = true
            clientThread.start()
        }
    }

    private fun handleClient(gen: Int, connection: Socket) {
        try {
            connection.use { socket ->
                val sslSocket = socket as javax.net.ssl.SSLSocket
                sslSocket.soTimeout = HANDSHAKE_TIMEOUT_MS
                sslSocket.startHandshake()
                if (gen != generation.get()) return
                val remoteAddress =
                    socket.inetAddress?.hostAddress ?: ""
                log.event(
                    "RESPONDER_TLS_ESTABLISHED",
                    mapOf(
                        "remoteAddress" to remoteAddress,
                        "cipher" to sslSocket.session.cipherSuite,
                    ),
                )
                sslSocket.soTimeout = REQUEST_TIMEOUT_MS
                val reader = BufferedReader(
                    InputStreamReader(socket.inputStream, StandardCharsets.UTF_8),
                )
                var requestLine: String? = null
                while (requestLine == null) {
                    val line = reader.readLine() ?: break
                    if (line.isNotEmpty()) requestLine = line
                }
                if (requestLine == null) return
                val parts = requestLine.split(' ')
                val method = parts.firstOrNull().orEmpty()
                val rawPath = parts.getOrNull(1).orEmpty()
                var contentLength = 0
                var expectContinue = false
                while (true) {
                    val headerLine = reader.readLine() ?: break
                    if (headerLine.isEmpty()) break
                    val separator = headerLine.indexOf(':')
                    if (separator > 0) {
                        val name = headerLine.substring(0, separator).trim()
                        val value = headerLine.substring(separator + 1).trim()
                        if (name.equals("Content-Length", ignoreCase = true)) {
                            contentLength = value.toIntOrNull() ?: 0
                        } else if (
                            name.equals("Expect", ignoreCase = true) &&
                            value.equals("100-continue", ignoreCase = true)
                        ) {
                            expectContinue = true
                        }
                    }
                }
                if (expectContinue) {
                    val interim = socket.outputStream
                    interim.write(
                        "HTTP/1.1 100 Continue\r\n\r\n"
                            .toByteArray(StandardCharsets.UTF_8),
                    )
                    interim.flush()
                }
                if (contentLength > 0) discardBody(reader, contentLength)
                val reply = route(method, rawPath)
                if (gen == generation.get()) {
                    val cleanPath = rawPath.substringBefore('?')
                    when {
                        method == "GET" && cleanPath == "/Info" -> log.event(
                            "RESPONDER_INFO",
                            mapOf(
                                "remoteAddress" to remoteAddress,
                                "status" to reply.status.toString(),
                            ),
                        )
                        method == "POST" && cleanPath == "/Ask" -> log.event(
                            "RESPONDER_ASK",
                            mapOf(
                                "remoteAddress" to remoteAddress,
                                "status" to reply.status.toString(),
                            ),
                        )
                    }
                }
                val header = "HTTP/1.1 ${reply.status} ${reasonPhrase(reply.status)}\r\n" +
                    "Content-Type: ${reply.contentType}\r\n" +
                    "Content-Length: ${reply.body.size}\r\n" +
                    "Connection: close\r\n" +
                    "\r\n"
                val out = socket.outputStream
                out.write(header.toByteArray(StandardCharsets.UTF_8))
                out.write(reply.body)
                out.flush()
            }
        } catch (e: Exception) {
            if (running && gen == generation.get()) {
                log.event("RESPONDER_FAILED", mapOf("error" to describe(e)))
            }
        } finally {
            synchronized(connectionsLock) { activeSockets -= connection }
        }
    }

    private fun discardBody(reader: BufferedReader, contentLength: Int) {
        val buffer = CharArray(minOf(contentLength, MAX_DISCARD_CHUNK))
        var remaining = contentLength
        while (remaining > 0) {
            val read = reader.read(buffer, 0, minOf(buffer.size, remaining))
            if (read < 0) break
            remaining -= read
        }
    }

    private fun reasonPhrase(status: Int): String = when (status) {
        200 -> "OK"
        400 -> "Bad Request"
        404 -> "Not Found"
        else -> "Error"
    }

    private fun serverSslContext(): SSLContext {
        val (certificate, privateKey) = generateSelfSigned()
        val keyStore = KeyStore.getInstance("PKCS12")
        keyStore.load(null, null)
        keyStore.setKeyEntry(
            KEYSTORE_ALIAS,
            privateKey,
            KEYSTORE_PASSWORD,
            arrayOf(certificate),
        )
        val keyManagerFactory =
            KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm())
        keyManagerFactory.init(keyStore, KEYSTORE_PASSWORD)
        val context = SSLContext.getInstance("TLS")
        context.init(keyManagerFactory.keyManagers, null, SecureRandom())
        return context
    }

    /**
     * Generates a fresh RSA key pair and a self-signed X.509
     * certificate (CN=[SERVICE_NAME]) entirely in memory.
     *
     * The [BouncyCastleProvider] is held in a local instance and
     * passed explicitly to the signer/converter instead of being
     * registered globally with `Security.addProvider`: Android
     * already ships a stripped provider named "BC", so registering a
     * second provider with the same name conflicts with the platform
     * providers. The RSA key pair is generated with the platform
     * default provider for the same reason (Android's stripped BC
     * cannot be relied on for RSA key generation).
     */
    private fun generateSelfSigned(): Pair<X509Certificate, java.security.PrivateKey> {
        val provider = BouncyCastleProvider()
        val keyPairGenerator = KeyPairGenerator.getInstance("RSA")
        keyPairGenerator.initialize(2048, SecureRandom())
        val keyPair: KeyPair = keyPairGenerator.generateKeyPair()

        val name = X500Name("CN=$SERVICE_NAME")
        val now = System.currentTimeMillis()
        val builder = JcaX509v3CertificateBuilder(
            name,
            BigInteger.valueOf(now),
            Date(now - DAY_MS),
            Date(now + VALIDITY_MS),
            name,
            keyPair.public,
        )
        builder.addExtension(
            Extension.basicConstraints,
            true,
            BasicConstraints(true),
        )
        builder.addExtension(
            Extension.keyUsage,
            true,
            KeyUsage(KeyUsage.digitalSignature or KeyUsage.keyEncipherment),
        )
        builder.addExtension(
            Extension.extendedKeyUsage,
            false,
            ExtendedKeyUsage(KeyPurposeId.id_kp_serverAuth),
        )
        val signer = JcaContentSignerBuilder("SHA256withRSA")
            .setProvider(provider)
            .build(keyPair.private)
        val certificate = JcaX509CertificateConverter()
            .setProvider(provider)
            .getCertificate(builder.build(signer))
        return certificate to keyPair.private
    }

    private fun infoPlist(): String =
        """<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0">
<dict>
<key>Name</key>
<string>$SERVICE_NAME</string>
</dict>
</plist>
"""

    private fun askPlist(): String =
        """<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0">
<dict>
<key>Name</key>
<string>$SERVICE_NAME</string>
</dict>
</plist>
"""

    private fun describe(e: Exception): String =
        e.message ?: e.javaClass.simpleName

    companion object {
        const val SERVICE_NAME = "AndropProbe"
        const val SERVICE_TYPE = "_airdrop._tcp."
        const val DEFAULT_PORT = 8771

        private const val BACKLOG = 50
        private const val HANDSHAKE_TIMEOUT_MS = 10_000
        private const val REQUEST_TIMEOUT_MS = 10_000
        private const val MAX_DISCARD_CHUNK = 8192
        private const val STOP_JOIN_MS = 2_000L
        private const val DAY_MS = 86_400_000L
        private const val VALIDITY_MS = 365 * DAY_MS
        private const val KEYSTORE_ALIAS = "androp-probe"
        private val KEYSTORE_PASSWORD = "androp-probe".toCharArray()
    }
}
