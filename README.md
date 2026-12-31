# PrivateLink

Private, direct peer-to-peer end-to-end encrypted Android messenger built with Kotlin, Jetpack Compose, Material 3, Signal Protocol (`libsignal-android`), native WebRTC DataChannel (STUN only, zero TURN), and SQLCipher encrypted Room storage.

## Minimum Android Version
- **Android 8.0 (API 26)** or higher (`minSdk = 26`).

## Build & Installation
### Debug APK
```bash
./gradlew :app:assembleDebug
```
Output: `app/build/outputs/apk/debug/app-debug.apk`

### Release APK
Set keystore environment variables (`KEYSTORE_PATH`, `STORE_PASSWORD`, `KEY_PASSWORD`) and run:
```bash
./gradlew :app:assembleRelease
```

### Overriding Signaling Server URL
Pass `-PSIGNALING_SERVER_URL=https://your-server.onrender.com` to Gradle, or edit it in **Connection Diagnostics -> Configure Verified Server Protocol**.

## Testing
Run local JVM unit tests:
```bash
./gradlew :app:testDebugUnitTest
```

### Physical Two-Device Verification Checklist
1. New account registration & 10-digit Contact ID uniqueness
2. Add contact via ID & QR photo import
3. Request to Chat, Accept, Decline, Block
4. First-time X3DH/PQXDH key exchange & Safety Number verification
5. Direct P2P text messaging & delivery acknowledgements
6. Offline pending queue & automatic flush on reconnect
7. Wi-Fi <-> cellular network switching & ICE restart
8. Render server cold-start wake-up retry
9. Chunked E2EE file transfer, pause/resume & SHA-256 verification
10. Direct P2P failure reporting without TURN fallback
