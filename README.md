# PrivateLink — 100% Serverless Peer-to-Peer Encrypted Messenger

PrivateLink is a lean, WhatsApp-style Android messenger with **zero servers, zero relays, and zero phone-number accounts**.

## Key Changes (Lean Build + Serverless P2P)
- **Dramatically smaller APK**: Removed `libsignal-android` (~720 MB bloat), `sqlcipher-android` (~8 MB), `material-icons-extended` (~35 MB), CameraX, and Retrofit/Moshi/OkHttp. Enabled `jniLibs.useLegacyPackaging = true` and compressed bundled image assets.
- **100% Serverless Dual Transports**:
  1. **Same Wi-Fi / Mobile Hotspot / LAN**: Automatic peer discovery via Android `NsdManager` (`_privatelink._tcp.`) and direct phone-to-phone TCP sockets.
  2. **Across the Internet**: Serverless WebRTC DataChannel (STUN-only, zero TURN/relay) using compressed `PL-OFFER1:` / `PL-ANSWER1:` Invite & Answer codes (text or QR).
- **WhatsApp-Style Experience**: Chats list with unread counts & online dots, Discover tab for nearby peers & internet invites, typing indicator, single tick (`SENT`), double tick (`DELIVERED`), highlighted double tick (`READ`), offline encrypted queue, reply/copy/delete, and 64 KB chunked direct P2P file transfers with SHA-256 verification.

## Honest No-Server Note
Without a central server, automatic discovery works on the same Wi-Fi network or hotspot. To reach someone on a different internet network, both users exchange a one-time P2P Invite/Answer code (or QR) directly. Some strict symmetric NATs/firewalls may block direct connections because TURN relays are disabled.
