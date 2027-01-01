# PrivateLink Security Architecture (Serverless v2)

## End-to-End Encryption (Pure Android JCA, 0 KB Overhead)
- **Identity Keys**: EC P-256 (`secp256r1`) key pair generated on-device with `SecureRandom`; private key wrapped at rest with hardware-backed **Android Keystore AES-256-GCM**.
- **Authenticated Handshake**: Each peer sends a fresh ephemeral EC P-256 public key signed with its static ECDSA (`SHA256withECDSA`) identity key. Invalid signatures abort session setup (MITM protection).
- **Key Agreement**: Static + ephemeral ECDH secrets combined through **HKDF-SHA256** salted with canonical sorted Contact IDs to derive independent directional send/receive chain keys.
- **Per-Message Ratchet**: Symmetric HMAC-SHA256 hash ratchet derives a unique 256-bit AES-GCM message key per frame with replay sequence checking and AAD bound to `senderId|receiverId|messageId|ratchetIndex`.
- **Verification**: Canonical 60-digit Safety Number computed identically on both devices + TOFU key-change warnings.

## At-Rest Local Storage
- Local SQLite/Room database stores message bodies, reply previews, last-message previews, pending offline payloads, session chain keys, private identity keys, and file transfer keys encrypted with **Android Keystore AES-256-GCM**.
- Zero broad storage permissions (`PickVisualMedia` & `OpenDocument` only) and `android:allowBackup="false"`.

## File Transfers
- 64 KB streaming chunks encrypted with per-file random 256-bit AES-256-GCM keys, chunk-index AAD, and per-chunk + whole-file SHA-256 verification.
