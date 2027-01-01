package com.example.p2p

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 100% serverless local Wi-Fi / Hotspot / LAN peer-to-peer transport.
 *
 * Uses Android NsdManager (mDNS service type `_privatelink._tcp.`) for zero-config automatic
 * discovery of nearby devices on the same network, and length-prefixed UTF-8 frames over direct
 * phone-to-phone TCP sockets. All chat/file payloads inside frames are E2EE encrypted.
 */
class LanPeerManager(
    private val context: Context,
    private val onSocketConnected: suspend (peerKey: String, host: String, port: Int, isInitiator: Boolean) -> Unit,
    private val onSocketDisconnected: suspend (peerKey: String, boundContactId: String?) -> Unit
) {

    data class DiscoveredLanPeer(
        val serviceName: String,
        val contactId: String,
        val displayName: String,
        val fingerprintShort: String,
        val host: String,
        val port: Int,
        val lastSeenAt: Long
    )

    data class IncomingLanFrame(
        val peerKey: String,
        val boundContactId: String?,
        val host: String,
        val json: String
    )

    private class ActiveSocket(
        val peerKey: String,
        val socket: Socket,
        val output: DataOutputStream,
        @Volatile var boundContactId: String? = null,
        val host: String,
        val port: Int
    ) {
        @Synchronized
        fun send(frameJson: String): Boolean {
            return runCatching {
                val bytes = frameJson.toByteArray(Charsets.UTF_8)
                require(bytes.size <= MAX_FRAME_BYTES) { "Frame too large" }
                output.writeInt(bytes.size)
                output.write(bytes)
                output.flush()
                true
            }.getOrDefault(false)
        }

        fun close() {
            runCatching { socket.close() }
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val nsdManager by lazy { context.getSystemService(Context.NSD_SERVICE) as? NsdManager }
    private val wifiManager by lazy { context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager }

    private var multicastLock: WifiManager.MulticastLock? = null
    private var serverSocket: ServerSocket? = null
    private var registrationListener: NsdManager.RegistrationListener? = null
    private var discoveryListener: NsdManager.DiscoveryListener? = null
    private val started = AtomicBoolean(false)

    private val activeSocketsByKey = ConcurrentHashMap<String, ActiveSocket>()
    private val contactIdToPeerKey = ConcurrentHashMap<String, String>()
    private val resolvingServices = ConcurrentHashMap.newKeySet<String>()

    private var localContactId: String = ""
    private var localDisplayName: String = "PrivateLink"
    private var localFingerprintShort: String = ""

    private val _listenPort = MutableStateFlow(0)
    val listenPort: StateFlow<Int> = _listenPort.asStateFlow()

    private val _localIp = MutableStateFlow<String?>(null)
    val localIp: StateFlow<String?> = _localIp.asStateFlow()

    private val _nsdStatus = MutableStateFlow("Idle")
    val nsdStatus: StateFlow<String> = _nsdStatus.asStateFlow()

    private val _discoveredPeers = MutableStateFlow<List<DiscoveredLanPeer>>(emptyList())
    val discoveredPeers: StateFlow<List<DiscoveredLanPeer>> = _discoveredPeers.asStateFlow()

    private val _connectedContactIds = MutableStateFlow<Set<String>>(emptySet())
    val connectedContactIds: StateFlow<Set<String>> = _connectedContactIds.asStateFlow()

    private val _incomingFrames = MutableSharedFlow<IncomingLanFrame>(extraBufferCapacity = 512)
    val incomingFrames: SharedFlow<IncomingLanFrame> = _incomingFrames.asSharedFlow()

    fun start(contactId: String, displayName: String, fingerprintHex: String) {
        localContactId = contactId
        localDisplayName = displayName.take(24)
        localFingerprintShort = fingerprintHex.take(8)
        _localIp.value = detectLocalIpv4()

        if (!started.compareAndSet(false, true)) {
            refreshNetworkState()
            return
        }

        scope.launch {
            runCatching {
                acquireMulticastLock()
                val ss = ServerSocket(0)
                serverSocket = ss
                _listenPort.value = ss.localPort
                _nsdStatus.value = "Listening on :${ss.localPort}"
                registerNsdService(ss.localPort)
                startDiscovery()
                acceptLoop(ss)
            }.onFailure { err ->
                _nsdStatus.value = "LAN listener error: ${err.message ?: "unknown"}"
                started.set(false)
            }
        }
    }

    fun refreshNetworkState() {
        _localIp.value = detectLocalIpv4()
        if (started.get() && discoveryListener == null) {
            startDiscovery()
        }
        val port = _listenPort.value
        if (started.get() && port > 0 && registrationListener == null) {
            registerNsdService(port)
        }
    }

    fun restartDiscovery() {
        stopDiscoveryOnly()
        _discoveredPeers.value = emptyList()
        _localIp.value = detectLocalIpv4()
        if (started.get()) {
            startDiscovery()
        }
    }

    suspend fun connectToPeer(host: String, port: Int): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            require(host.isNotBlank() && port in 1..65535) { "Invalid host or port" }
            val peerKey = "$host:$port"
            if (activeSocketsByKey.containsKey(peerKey)) {
                return@runCatching peerKey
            }
            val socket = Socket()
            socket.tcpNoDelay = true
            socket.connect(InetSocketAddress(host, port), CONNECT_TIMEOUT_MS)
            registerSocket(peerKey, socket, host, port, isInitiator = true)
            peerKey
        }
    }

    fun bindPeerContactId(peerKey: String, contactId: String) {
        val active = activeSocketsByKey[peerKey] ?: return
        active.boundContactId = contactId
        contactIdToPeerKey[contactId] = peerKey
        _connectedContactIds.value = contactIdToPeerKey.keys.toSet()
    }

    fun sendFrameToPeerKey(peerKey: String, json: String): Boolean {
        val active = activeSocketsByKey[peerKey] ?: return false
        return active.send(json)
    }

    fun sendFrame(contactId: String, json: String): Boolean {
        val peerKey = contactIdToPeerKey[contactId] ?: return false
        val active = activeSocketsByKey[peerKey] ?: return false
        val ok = active.send(json)
        if (!ok) {
            cleanupSocket(peerKey)
        }
        return ok
    }

    fun isConnected(contactId: String): Boolean {
        val key = contactIdToPeerKey[contactId] ?: return false
        val active = activeSocketsByKey[key] ?: return false
        return !active.socket.isClosed && active.socket.isConnected
    }

    fun disconnectContact(contactId: String) {
        val key = contactIdToPeerKey.remove(contactId) ?: return
        cleanupSocket(key)
    }

    fun stop() {
        started.set(false)
        stopDiscoveryOnly()
        unregisterNsdService()
        activeSocketsByKey.keys.toList().forEach { cleanupSocket(it) }
        runCatching { serverSocket?.close() }
        serverSocket = null
        releaseMulticastLock()
        _nsdStatus.value = "Stopped"
        _listenPort.value = 0
        _connectedContactIds.value = emptySet()
    }

    fun shutdown() {
        stop()
        scope.cancel()
    }

    private suspend fun acceptLoop(ss: ServerSocket) {
        while (!ss.isClosed && started.get()) {
            val client = runCatching { ss.accept() }.getOrNull() ?: break
            client.tcpNoDelay = true
            val host = client.inetAddress?.hostAddress ?: "unknown"
            val port = client.port
            val peerKey = "in:$host:$port:${System.nanoTime()}"
            registerSocket(peerKey, client, host, port, isInitiator = false)
        }
    }

    private fun registerSocket(
        peerKey: String,
        socket: Socket,
        host: String,
        port: Int,
        isInitiator: Boolean
    ) {
        val output = DataOutputStream(BufferedOutputStream(socket.getOutputStream()))
        val input = DataInputStream(BufferedInputStream(socket.getInputStream()))
        val active = ActiveSocket(peerKey, socket, output, host = host, port = port)
        activeSocketsByKey[peerKey] = active

        scope.launch {
            onSocketConnected(peerKey, host, port, isInitiator)
        }

        scope.launch {
            try {
                while (!socket.isClosed) {
                    val length = input.readInt()
                    if (length <= 0 || length > MAX_FRAME_BYTES) break
                    val buf = ByteArray(length)
                    input.readFully(buf)
                    val json = String(buf, Charsets.UTF_8)
                    _incomingFrames.emit(
                        IncomingLanFrame(
                            peerKey = peerKey,
                            boundContactId = active.boundContactId,
                            host = host,
                            json = json
                        )
                    )
                }
            } catch (_: Exception) {
                // Socket closed or disconnected
            } finally {
                cleanupSocket(peerKey)
            }
        }
    }

    private fun cleanupSocket(peerKey: String) {
        val removed = activeSocketsByKey.remove(peerKey) ?: return
        removed.close()
        val cid = removed.boundContactId
        if (cid != null && contactIdToPeerKey[cid] == peerKey) {
            contactIdToPeerKey.remove(cid)
        }
        _connectedContactIds.value = contactIdToPeerKey.keys.toSet()
        scope.launch {
            onSocketDisconnected(peerKey, cid)
        }
    }

    private fun registerNsdService(port: Int) {
        val mgr = nsdManager ?: return
        val safeName = "PL-$localContactId"
        val info = NsdServiceInfo().apply {
            serviceName = safeName
            serviceType = SERVICE_TYPE
            setPort(port)
            setAttribute("id", localContactId)
            setAttribute("name", localDisplayName)
            setAttribute("fp", localFingerprintShort)
        }
        val listener = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(serviceInfo: NsdServiceInfo) {
                _nsdStatus.value = "Advertising on Wi-Fi (:$port)"
            }

            override fun onRegistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                _nsdStatus.value = "NSD register failed ($errorCode) · Port :$port open"
                registrationListener = null
            }

            override fun onServiceUnregistered(serviceInfo: NsdServiceInfo) = Unit
            override fun onUnregistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) = Unit
        }
        registrationListener = listener
        runCatching { mgr.registerService(info, NsdManager.PROTOCOL_DNS_SD, listener) }
            .onFailure { registrationListener = null }
    }

    private fun unregisterNsdService() {
        val listener = registrationListener ?: return
        registrationListener = null
        runCatching { nsdManager?.unregisterService(listener) }
    }

    private fun startDiscovery() {
        val mgr = nsdManager ?: return
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(regType: String) {
                _nsdStatus.value = "Scanning nearby Wi-Fi peers (:${_listenPort.value})"
            }

            override fun onServiceFound(service: NsdServiceInfo) {
                if (service.serviceType != SERVICE_TYPE && !service.serviceType.contains("privatelink")) return
                if (service.serviceName == "PL-$localContactId") return
                if (!resolvingServices.add(service.serviceName)) return
                resolveService(service)
            }

            override fun onServiceLost(service: NsdServiceInfo) {
                resolvingServices.remove(service.serviceName)
                _discoveredPeers.value = _discoveredPeers.value.filterNot {
                    it.serviceName == service.serviceName
                }
            }

            override fun onDiscoveryStopped(serviceType: String) = Unit

            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                discoveryListener = null
                _nsdStatus.value = "Scan failed ($errorCode)"
            }

            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) = Unit
        }
        discoveryListener = listener
        runCatching { mgr.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener) }
            .onFailure { discoveryListener = null }
    }

    @Suppress("DEPRECATION")
    private fun resolveService(service: NsdServiceInfo) {
        val mgr = nsdManager ?: return
        runCatching {
            mgr.resolveService(service, object : NsdManager.ResolveListener {
                override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                    resolvingServices.remove(serviceInfo.serviceName)
                }

                override fun onServiceResolved(serviceInfo: NsdServiceInfo) {
                    resolvingServices.remove(serviceInfo.serviceName)
                    val host = serviceInfo.host?.hostAddress ?: return
                    val idBytes = serviceInfo.attributes["id"]
                    val nameBytes = serviceInfo.attributes["name"]
                    val fpBytes = serviceInfo.attributes["fp"]
                    val contactId = idBytes?.toString(Charsets.UTF_8)
                        ?: serviceInfo.serviceName.removePrefix("PL-")
                    if (contactId == localContactId) return
                    val displayName = nameBytes?.toString(Charsets.UTF_8)?.ifBlank { "PrivateLink Peer" }
                        ?: "PrivateLink Peer"
                    val fpShort = fpBytes?.toString(Charsets.UTF_8) ?: ""
                    val peer = DiscoveredLanPeer(
                        serviceName = serviceInfo.serviceName,
                        contactId = contactId,
                        displayName = displayName,
                        fingerprintShort = fpShort,
                        host = host,
                        port = serviceInfo.port,
                        lastSeenAt = System.currentTimeMillis()
                    )
                    val current = _discoveredPeers.value.filterNot { it.contactId == contactId }
                    _discoveredPeers.value = (current + peer).sortedByDescending { it.lastSeenAt }
                }
            })
        }.onFailure { resolvingServices.remove(service.serviceName) }
    }

    private fun stopDiscoveryOnly() {
        val listener = discoveryListener ?: return
        discoveryListener = null
        resolvingServices.clear()
        runCatching { nsdManager?.stopServiceDiscovery(listener) }
    }

    private fun acquireMulticastLock() {
        runCatching {
            if (multicastLock == null) {
                multicastLock = wifiManager?.createMulticastLock("privatelink_mdns_lock")?.apply {
                    setReferenceCounted(false)
                }
            }
            if (multicastLock?.isHeld == false) {
                multicastLock?.acquire()
            }
        }
    }

    private fun releaseMulticastLock() {
        runCatching {
            if (multicastLock?.isHeld == true) {
                multicastLock?.release()
            }
        }
    }

    private fun detectLocalIpv4(): String? = runCatching {
        NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
            .filter { !it.isLoopback && it.isUp }
            .flatMap { it.inetAddresses.toList() }
            .firstOrNull { it is Inet4Address && !it.isLoopbackAddress }
            ?.hostAddress
    }.getOrNull()

    companion object {
        const val SERVICE_TYPE = "_privatelink._tcp."
        private const val CONNECT_TIMEOUT_MS = 6_000
        private const val MAX_FRAME_BYTES = 4 * 1024 * 1024 // 4 MB frame safety cap
    }
}
