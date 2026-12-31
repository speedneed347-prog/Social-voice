# PrivateLink — Existing Render Signaling Server Integration

## Server Target
- **Base URL**: `https://private-server-bh2t.onrender.com` (configurable via Gradle property `SIGNALING_SERVER_URL` or Connection Diagnostics)
- **Transport**: HTTPS and WSS only (`cleartextTrafficPermitted="false"`, system TLS trust anchors enforced)
- **Media / Chat / File Relay**: **Disabled**
- **TURN Servers**: **Disabled** (`TURN_ENABLED = false`, `RELAY_ENABLED = false`)

## Honest Integration Status
Because the source code and API specification for `https://private-server-bh2t.onrender.com` were not included in this project workspace, PrivateLink **does not invent** unknown endpoints (`/ws`, `/socket`, `/signal`, `/health`, etc.) or fabricated JSON event names.

Instead, the app implements a strictly isolated **`ServerProtocolAdapter`** (`com.example.network.ServerProtocolAdapter`) and **`RenderSignalingAdapter`**:
1. Root URL health check & Render cold-start wake-up uses **exponential backoff** strictly against `https://private-server-bh2t.onrender.com`.
2. Until the verified server protocol contract is entered in **Connection Diagnostics -> Configure Verified Server Protocol** (or compiled into `ServerProtocolConfig`), all WebSocket/registration/lookup/SDP/ICE calls fail honestly with `ProtocolNotConfiguredException`.

## Required Information From Your Render Server
To complete live two-device signaling without changing your existing server, please supply:
1. Exact **HTTP health check path** (e.g., exact route returning `200 OK`).
2. Exact **WebSocket endpoint path** (e.g., exact WSS path or Socket.IO namespace).
3. **Authentication mechanism** (header name, token format, challenge-response/signature auth).
4. **Contact ID registration** route, HTTP method, request JSON, collision status code, and response JSON.
5. **Contact ID lookup** route and response schema.
6. **Public identity key & pre-key bundle** upload/fetch routes (supporting X3DH/PQXDH signed + Kyber pre-keys).
7. **Chat request / accept / decline / block** metadata routes or WebSocket event names & payloads.
8. **WebRTC signaling event names** and payload schemas for:
   - SDP Offer
   - SDP Answer
   - ICE Candidate
   - Presence Online/Offline

## Zero-Knowledge Server Boundary
Even after live signaling is configured, the Render server **must never receive or store**:
- Plaintext or encrypted chat message payloads
- Images, videos, audio recordings, PDFs, or file chunks
- Private identity keys, signed pre-key private keys, or Kyber private keys
- Local chat history
