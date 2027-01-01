# Server Integration Removed

PrivateLink now operates in **100% serverless peer-to-peer mode**.
The previous Render signaling server integration (`RenderSignalingAdapter` and `ServerProtocolAdapter`) has been removed completely.

- Local Wi-Fi / Hotspot discovery uses Android `NsdManager` (`_privatelink._tcp.`) + direct TCP sockets.
- Cross-network internet connections use serverless WebRTC DataChannel Invite/Answer codes (`PL-OFFER1:` / `PL-ANSWER1:`) with STUN-only NAT traversal and zero TURN/relay servers.
