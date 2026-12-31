# PrivateLink — Security Architecture

## Cryptographic Layers
1. **Application-Layer E2EE (`org.signal:libsignal-android:0.86.5`)**
   - CSPRNG 10-digit Contact ID (`java.security.SecureRandom` with rejection sampling)
   - Identity Key Pair, Registration ID, Signed Pre-Key, 100 One-Time Pre-Keys, and post-quantum Kyber-1024 Last-Resort Pre-Key
   - PQXDH / X3DH session establishment via `SessionBuilder`
   - Double Ratchet forward secrecy & replay protection via `SessionCipher`
   - 60-digit Safety Numbers via `NumericFingerprintGenerator` (version 2)
   - Trust-On-First-Use (TOFU) with immediate **Identity Key Changed!** warning flag
2. **Transport-Layer Security (WebRTC DTLS + TLS)**
   - WebRTC DataChannel (`privatelink-e2ee`, reliable & ordered) uses DTLS encryption
   - Signaling uses strict HTTPS/WSS with `network_security_config.xml` forbidding cleartext traffic
3. **Encrypted Local Storage at Rest**
   - Room Database backed by **SQLCipher (`net.zetetic:sqlcipher-android:4.22.0`)**
   - 256-bit random database passphrase generated with `SecureRandom` and wrapped inside **Android Keystore (AES-256-GCM)**
   - Signal private identity key pairs additionally wrapped inside Android Keystore before storage
   - Android Auto Backup and cloud/device transfer **disabled** (`android:allowBackup="false"` + exclusion rules)
4. **Encrypted P2P Chunked File Transfer**
   - Files streamed in 64 KB chunks from `ContentResolver` (no full-file RAM buffering)
   - Per-file random 256-bit key transmitted exclusively inside a Signal-encrypted `FILE_META` message
   - Each chunk encrypted with **AES-256-GCM** using a unique 12-byte nonce and chunk index AAD binding
   - Per-chunk and full-file **SHA-256** integrity verification

## Policy Guarantees
- Zero TURN servers or relay fallbacks configured (`iceServers` filter strictly allows only `stun:` URLs).
- Zero media permissions (`READ_EXTERNAL_STORAGE`, `READ_MEDIA_IMAGES`, `READ_MEDIA_VIDEO`) requested — uses Android Photo Picker & SAF.
- Zero plaintext message or key logging.
- Optional **Always Connected Mode** uses a `remoteMessaging` foreground service with explicit user disclosure regarding Android Doze/battery restrictions.

## Honest Limitations
- Symmetric NATs or restrictive carrier/corporate firewalls may prevent direct P2P connectivity; because TURN is disabled by policy, PrivateLink reports **Direct Connection Failed** and keeps messages queued locally.
- Pending offline messages are held solely on the sender's device; uninstalling the app or wiping data permanently deletes unsent items.
- Background sockets may still be throttled by Android Doze mode or OEM battery managers.
- Contact IDs are lookup identifiers, not proof of identity — always verify Safety Numbers out-of-band.
