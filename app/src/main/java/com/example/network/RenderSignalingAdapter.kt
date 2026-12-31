package com.example.network

import com.example.domain.ServerHealthStatus
import com.example.domain.WebSocketStatus
import com.example.security.SignalProtocolManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Honest Render signaling adapter implementing ServerProtocolAdapter.
 *
 * Security & Honesty Guarantees:
 * - Enforces HTTPS / WSS only (TLS certificate validation always enabled).
 * - Never invents unknown routes or event names when server protocol is unconfigured.
 * - Root URL wake-up ping hits ONLY the user's exact configured URL (https://private-server-bh2t.onrender.com).
 * - Never sends plaintext messages, encrypted messages, files, media, or private keys to Render.
 * - Never logs request bodies, tokens, or cryptographic payloads.
 */
class RenderSignalingAdapter(
    initialConfig: ServerProtocolConfig = ServerProtocolConfig(),
    private val authTokenProvider: () -> String? = { null }
) : ServerProtocolAdapter {

    private val okHttpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .pingInterval(25, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    private val _config = MutableStateFlow(initialConfig)
    override val config: StateFlow<ServerProtocolConfig> = _config.asStateFlow()

    private val _healthResult = MutableStateFlow<HealthCheckResult?>(null)
    override val healthResult: StateFlow<HealthCheckResult?> = _healthResult.asStateFlow()

    private val _webSocketStatus = MutableStateFlow(
        if (initialConfig.hasMinimumSignalingContract()) WebSocketStatus.DISCONNECTED
        else WebSocketStatus.NOT_CONFIGURED
    )
    override val webSocketStatus: StateFlow<WebSocketStatus> = _webSocketStatus.asStateFlow()

    private val _lastConnectedAt = MutableStateFlow<Long?>(null)
    override val lastConnectedAt: StateFlow<Long?> = _lastConnectedAt.asStateFlow()

    private val _lastError = MutableStateFlow<String?>(null)
    override val lastError: StateFlow<String?> = _lastError.asStateFlow()

    private val _events = MutableSharedFlow<SignalingEvent>(extraBufferCapacity = 64)
    override val events: Flow<SignalingEvent> = _events.asSharedFlow()

    @Volatile
    private var activeWebSocket: WebSocket? = null

    override fun updateConfig(newConfig: ServerProtocolConfig) {
        _config.value = newConfig
        if (!newConfig.hasMinimumSignalingContract()) {
            disconnectWebSocket()
            _webSocketStatus.value = WebSocketStatus.NOT_CONFIGURED
        } else if (_webSocketStatus.value == WebSocketStatus.NOT_CONFIGURED) {
            _webSocketStatus.value = WebSocketStatus.DISCONNECTED
        }
    }

    override suspend fun checkHealthWithWakeup(maxAttempts: Int): HealthCheckResult =
        withContext(Dispatchers.IO) {
            val cfg = _config.value
            val targetUrl = cfg.buildHttpsUrl(cfg.healthPath)
            if (targetUrl == null) {
                val err = "Invalid signaling URL: only HTTPS is permitted."
                _lastError.value = err
                return@withContext HealthCheckResult(
                    status = ServerHealthStatus.ERROR,
                    httpCode = null,
                    latencyMs = null,
                    attempts = 0,
                    detail = err
                ).also { _healthResult.value = it }
            }

            var backoffMs = 1500L
            var lastHttpCode: Int? = null
            var lastException: String? = null

            for (attempt in 1..maxAttempts.coerceIn(1, 5)) {
                _healthResult.value = HealthCheckResult(
                    status = if (attempt == 1) ServerHealthStatus.CHECKING else ServerHealthStatus.WAKING_UP,
                    httpCode = lastHttpCode,
                    latencyMs = null,
                    attempts = attempt,
                    detail = if (attempt == 1) {
                        "Checking $targetUrl..."
                    } else {
                        "Render service may be waking up. Attempt $attempt/$maxAttempts..."
                    }
                )

                val startNs = System.nanoTime()
                try {
                    val req = Request.Builder()
                        .url(targetUrl)
                        .get()
                        .header("Accept", "application/json, text/plain, */*")
                        .build()
                    okHttpClient.newCall(req).execute().use { response ->
                        val elapsedMs = (System.nanoTime() - startNs) / 1_000_000L
                        lastHttpCode = response.code
                        if (response.isSuccessful) {
                            val modeNote = if (cfg.isProtocolConfigured) {
                                "Protocol contract configured"
                            } else {
                                "Server is awake (protocol routes not configured yet)"
                            }
                            _lastError.value = null
                            return@withContext HealthCheckResult(
                                status = ServerHealthStatus.REACHABLE,
                                httpCode = response.code,
                                latencyMs = elapsedMs,
                                attempts = attempt,
                                detail = "HTTP ${response.code} in ${elapsedMs}ms · $modeNote"
                            ).also { _healthResult.value = it }
                        } else if (response.code in listOf(502, 503, 504)) {
                            // Typical Render cold-start / spinning-up responses
                            lastException = "HTTP ${response.code} (server waking up or unavailable)"
                        } else {
                            // Server responded honestly with e.g. 404 on root (still reachable!)
                            val detail = "HTTP ${response.code} in ${elapsedMs}ms (server responded; exact health path needed)"
                            return@withContext HealthCheckResult(
                                status = ServerHealthStatus.REACHABLE,
                                httpCode = response.code,
                                latencyMs = elapsedMs,
                                attempts = attempt,
                                detail = detail
                            ).also { _healthResult.value = it }
                        }
                    }
                } catch (e: IOException) {
                    lastException = e.message ?: "Network error contacting signaling server"
                }

                if (attempt < maxAttempts) {
                    delay(backoffMs)
                    backoffMs = (backoffMs * 2).coerceAtMost(12_000L)
                }
            }

            val err = lastException ?: "Signaling server did not respond"
            _lastError.value = err
            HealthCheckResult(
                status = ServerHealthStatus.UNREACHABLE,
                httpCode = lastHttpCode,
                latencyMs = null,
                attempts = maxAttempts,
                detail = err
            ).also { _healthResult.value = it }
        }

    override suspend fun connectWebSocket(contactId: String, authToken: String?): Result<Unit> =
        withContext(Dispatchers.IO) {
            val cfg = _config.value
            if (!cfg.hasMinimumSignalingContract()) {
                _webSocketStatus.value = WebSocketStatus.NOT_CONFIGURED
                val msg = "WebSocket signaling path and event names are not configured. " +
                    "Provide your Render server's exact WSS route and event contract in Connection Diagnostics."
                _lastError.value = msg
                return@withContext Result.failure(ProtocolNotConfiguredException(msg))
            }

            val wssUrl = cfg.buildWssUrl()
                ?: return@withContext Result.failure(IllegalArgumentException("Only WSS URLs are permitted."))

            disconnectWebSocket()
            _webSocketStatus.value = WebSocketStatus.CONNECTING

            val requestBuilder = Request.Builder().url(wssUrl)
            val token = authToken ?: authTokenProvider()
            if (!token.isNullOrBlank() && cfg.authHeaderName.isNotBlank()) {
                requestBuilder.header(cfg.authHeaderName, token)
            }

            activeWebSocket = okHttpClient.newWebSocket(requestBuilder.build(), object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    _webSocketStatus.value = WebSocketStatus.CONNECTED
                    _lastConnectedAt.value = System.currentTimeMillis()
                    _lastError.value = null
                    // Announce peer identity using configured presence event only if specified
                    if (cfg.presenceEventName.isNotBlank()) {
                        val hello = JSONObject().apply {
                            put("event", cfg.presenceEventName)
                            put("contactId", contactId)
                            put("online", true)
                        }
                        webSocket.send(hello.toString())
                    }
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    handleIncomingFrame(cfg, text)
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    val msg = t.message ?: "WebSocket connection failed (HTTP ${response?.code})"
                    _webSocketStatus.value = WebSocketStatus.ERROR
                    _lastError.value = msg
                    _events.tryEmit(SignalingEvent.ProtocolError(msg, response?.code))
                }

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    _webSocketStatus.value = WebSocketStatus.DISCONNECTED
                }
            })

            Result.success(Unit)
        }

    override fun disconnectWebSocket() {
        activeWebSocket?.close(1000, "Client closing")
        activeWebSocket = null
        if (_config.value.hasMinimumSignalingContract()) {
            _webSocketStatus.value = WebSocketStatus.DISCONNECTED
        }
    }

    override suspend fun registerIdentity(
        publicBundle: SignalProtocolManager.PublicKeyBundleDto,
        displayName: String
    ): Result<String?> = executeConfiguredPost(
        pathSelector = { it.registerPath },
        missingLabel = "registration endpoint",
        body = JSONObject().apply {
            put("contactId", publicBundle.contactId)
            put("displayName", displayName)
            put("registrationId", publicBundle.registrationId)
            put("deviceId", publicBundle.deviceId)
            put("identityKey", publicBundle.identityKeyB64)
            put("signedPreKeyId", publicBundle.signedPreKeyId)
            put("signedPreKeyPublic", publicBundle.signedPreKeyPublicB64)
            put("signedPreKeySignature", publicBundle.signedPreKeySignatureB64)
            put("kyberPreKeyId", publicBundle.kyberPreKeyId)
            put("kyberPreKeyPublic", publicBundle.kyberPreKeyPublicB64)
            put("kyberPreKeySignature", publicBundle.kyberPreKeySignatureB64)
        }
    ).map { json -> json.optString("token").takeIf { it.isNotBlank() } }

    override suspend fun lookupContact(contactId: String): Result<ContactLookupResult> {
        val cfg = _config.value
        if (!cfg.isProtocolConfigured || cfg.lookupPath.isBlank()) {
            return unconfiguredResult("contact lookup endpoint")
        }
        val path = cfg.lookupPath.replace("{contactId}", contactId)
        val url = cfg.buildHttpsUrl(path)
            ?: return Result.failure(IllegalArgumentException("Invalid HTTPS lookup URL"))
        return withContext(Dispatchers.IO) {
            runCatching {
                val req = attachAuth(Request.Builder().url(url).get(), cfg).build()
                okHttpClient.newCall(req).execute().use { resp ->
                    if (resp.code == 404) {
                        return@use ContactLookupResult(contactId = contactId, exists = false)
                    }
                    if (!resp.isSuccessful) {
                        throw IOException("Lookup failed with HTTP ${resp.code}")
                    }
                    val json = JSONObject(resp.body?.string().orEmpty())
                    ContactLookupResult(
                        contactId = contactId,
                        exists = json.optBoolean("exists", true),
                        isOnline = json.optBoolean("online", false),
                        displayName = json.optString("displayName").takeIf { it.isNotBlank() },
                        publicKeyBundle = parseBundle(contactId, json)
                    )
                }
            }
        }
    }

    override suspend fun fetchPreKeyBundle(contactId: String): Result<SignalProtocolManager.PublicKeyBundleDto> {
        val cfg = _config.value
        if (!cfg.isProtocolConfigured || cfg.preKeyBundlePath.isBlank()) {
            return unconfiguredResult("pre-key bundle endpoint")
        }
        val path = cfg.preKeyBundlePath.replace("{contactId}", contactId)
        val url = cfg.buildHttpsUrl(path)
            ?: return Result.failure(IllegalArgumentException("Invalid HTTPS pre-key URL"))
        return withContext(Dispatchers.IO) {
            runCatching {
                val req = attachAuth(Request.Builder().url(url).get(), cfg).build()
                okHttpClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) throw IOException("Pre-key fetch failed: HTTP ${resp.code}")
                    val json = JSONObject(resp.body?.string().orEmpty())
                    parseBundle(contactId, json) ?: throw IOException("Server response missing public pre-key bundle fields")
                }
            }
        }
    }

    override suspend fun sendChatRequest(
        fromId: String,
        toId: String,
        publicKeyB64: String
    ): Result<Unit> = executeConfiguredPost(
        pathSelector = { it.chatRequestPath },
        missingLabel = "chat request endpoint",
        body = JSONObject().apply {
            put("from", fromId)
            put("to", toId)
            put("identityKey", publicKeyB64)
            put("timestamp", System.currentTimeMillis())
        }
    ).map { }

    override suspend fun respondToChatRequest(
        fromId: String,
        toId: String,
        accepted: Boolean
    ): Result<Unit> = executeConfiguredPost(
        pathSelector = { it.respondRequestPath },
        missingLabel = "chat request response endpoint",
        body = JSONObject().apply {
            put("from", fromId)
            put("to", toId)
            put("accepted", accepted)
            put("timestamp", System.currentTimeMillis())
        }
    ).map { }

    override suspend fun blockContact(fromId: String, blockedId: String): Result<Unit> =
        executeConfiguredPost(
            pathSelector = { it.blockPath },
            missingLabel = "block contact endpoint",
            body = JSONObject().apply {
                put("from", fromId)
                put("blockedId", blockedId)
                put("timestamp", System.currentTimeMillis())
            }
        ).map { }

    override suspend fun sendSdpOffer(fromId: String, toId: String, sdp: String): Result<Unit> =
        sendWsSignal(
            eventSelector = { it.offerEventName },
            missingLabel = "SDP offer event name",
            payload = JSONObject().apply {
                put("from", fromId)
                put("to", toId)
                put("sdp", sdp)
                put("type", "offer")
            }
        )

    override suspend fun sendSdpAnswer(fromId: String, toId: String, sdp: String): Result<Unit> =
        sendWsSignal(
            eventSelector = { it.answerEventName },
            missingLabel = "SDP answer event name",
            payload = JSONObject().apply {
                put("from", fromId)
                put("to", toId)
                put("sdp", sdp)
                put("type", "answer")
            }
        )

    override suspend fun sendIceCandidate(
        fromId: String,
        toId: String,
        sdpMid: String?,
        sdpMLineIndex: Int,
        candidate: String
    ): Result<Unit> = sendWsSignal(
        eventSelector = { it.iceEventName },
        missingLabel = "ICE candidate event name",
        payload = JSONObject().apply {
            put("from", fromId)
            put("to", toId)
            put("sdpMid", sdpMid ?: "")
            put("sdpMLineIndex", sdpMLineIndex)
            put("candidate", candidate)
        }
    )

    private fun sendWsSignal(
        eventSelector: (ServerProtocolConfig) -> String,
        missingLabel: String,
        payload: JSONObject
    ): Result<Unit> {
        val cfg = _config.value
        val eventName = eventSelector(cfg)
        if (!cfg.hasMinimumSignalingContract() || eventName.isBlank()) {
            return unconfiguredResult(missingLabel)
        }
        val socket = activeWebSocket
            ?: return Result.failure(IOException("Signaling WebSocket is not connected"))
        val envelope = JSONObject(payload.toString()).put("event", eventName)
        return if (socket.send(envelope.toString())) {
            Result.success(Unit)
        } else {
            Result.failure(IOException("Failed to enqueue signaling frame"))
        }
    }

    private suspend fun executeConfiguredPost(
        pathSelector: (ServerProtocolConfig) -> String,
        missingLabel: String,
        body: JSONObject
    ): Result<JSONObject> {
        val cfg = _config.value
        val path = pathSelector(cfg)
        if (!cfg.isProtocolConfigured || path.isBlank()) {
            return unconfiguredResult(missingLabel)
        }
        val url = cfg.buildHttpsUrl(path)
            ?: return Result.failure(IllegalArgumentException("Only HTTPS URLs are permitted"))
        return withContext(Dispatchers.IO) {
            runCatching {
                val request = attachAuth(
                    Request.Builder()
                        .url(url)
                        .post(body.toString().toRequestBody(jsonMediaType)),
                    cfg
                ).build()
                okHttpClient.newCall(request).execute().use { resp ->
                    if (!resp.isSuccessful) {
                        throw IOException("Signaling request failed: HTTP ${resp.code}")
                    }
                    val text = resp.body?.string().orEmpty()
                    if (text.isBlank()) JSONObject() else JSONObject(text)
                }
            }
        }
    }

    private fun attachAuth(builder: Request.Builder, cfg: ServerProtocolConfig): Request.Builder {
        val token = authTokenProvider()
        if (!token.isNullOrBlank() && cfg.authHeaderName.isNotBlank()) {
            builder.header(cfg.authHeaderName, token)
        }
        return builder
    }

    private fun handleIncomingFrame(cfg: ServerProtocolConfig, raw: String) {
        runCatching {
            val json = JSONObject(raw)
            val event = json.optString("event", json.optString("type", ""))
            val from = json.optString("from", json.optString("contactId", ""))
            when {
                event == cfg.offerEventName && from.isNotBlank() -> {
                    _events.tryEmit(SignalingEvent.SdpOfferReceived(from, json.optString("sdp")))
                }
                event == cfg.answerEventName && from.isNotBlank() -> {
                    _events.tryEmit(SignalingEvent.SdpAnswerReceived(from, json.optString("sdp")))
                }
                event == cfg.iceEventName && from.isNotBlank() -> {
                    _events.tryEmit(
                        SignalingEvent.IceCandidateReceived(
                            fromContactId = from,
                            sdpMid = json.optString("sdpMid").takeIf { it.isNotBlank() },
                            sdpMLineIndex = json.optInt("sdpMLineIndex", 0),
                            candidate = json.optString("candidate")
                        )
                    )
                }
                cfg.chatRequestEventName.isNotBlank() && event == cfg.chatRequestEventName && from.isNotBlank() -> {
                    _events.tryEmit(
                        SignalingEvent.ChatRequestReceived(
                            fromContactId = from,
                            displayName = json.optString("displayName").takeIf { it.isNotBlank() },
                            publicKeyBundle = parseBundle(from, json),
                            timestamp = json.optLong("timestamp", System.currentTimeMillis())
                        )
                    )
                }
                cfg.presenceEventName.isNotBlank() && event == cfg.presenceEventName && from.isNotBlank() -> {
                    _events.tryEmit(
                        SignalingEvent.PresenceChanged(
                            contactId = from,
                            online = json.optBoolean("online", false),
                            timestamp = System.currentTimeMillis()
                        )
                    )
                }
            }
        }.onFailure {
            _lastError.value = "Malformed signaling frame received"
        }
    }

    private fun parseBundle(contactId: String, json: JSONObject): SignalProtocolManager.PublicKeyBundleDto? {
        val identityKey = json.optString("identityKey")
        val signedPreKeyPublic = json.optString("signedPreKeyPublic")
        val signedPreKeySig = json.optString("signedPreKeySignature")
        val kyberPublic = json.optString("kyberPreKeyPublic")
        val kyberSig = json.optString("kyberPreKeySignature")
        if (identityKey.isBlank() || signedPreKeyPublic.isBlank() || signedPreKeySig.isBlank()) {
            return null
        }
        return SignalProtocolManager.PublicKeyBundleDto(
            contactId = contactId,
            registrationId = json.optInt("registrationId", 1),
            deviceId = json.optInt("deviceId", 1),
            identityKeyB64 = identityKey,
            signedPreKeyId = json.optInt("signedPreKeyId", 1),
            signedPreKeyPublicB64 = signedPreKeyPublic,
            signedPreKeySignatureB64 = signedPreKeySig,
            kyberPreKeyId = json.optInt("kyberPreKeyId", 1),
            kyberPreKeyPublicB64 = kyberPublic,
            kyberPreKeySignatureB64 = kyberSig,
            oneTimePreKeyId = if (json.has("oneTimePreKeyId")) json.optInt("oneTimePreKeyId") else null,
            oneTimePreKeyPublicB64 = json.optString("oneTimePreKeyPublic").takeIf { it.isNotBlank() }
        )
    }

    private fun <T> unconfiguredResult(label: String): Result<T> {
        val msg = "Missing Render server $label. Configure your server protocol contract in Connection Diagnostics."
        _lastError.value = msg
        return Result.failure(ProtocolNotConfiguredException(msg))
    }

    class ProtocolNotConfiguredException(message: String) : IllegalStateException(message)
}
