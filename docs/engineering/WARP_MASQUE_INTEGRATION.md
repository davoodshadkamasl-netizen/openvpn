# VANTIS Cloudflare WARP MASQUE Integration Record

Status: engineering decision and integration boundary only. No MASQUE engine is integrated by this document.

## Repository and baseline

- Android repository: `davoodshadkamasl-netizen/openvpn`
- Base branch: `fix/vantis-libbox-listener-api`
- Base commit: `bfde53cf4ab5678e72b4204293f196c639932a7d`
- Integration branch: `feat/vantis-warp-masque-usque`
- Existing sing-box dependency: `com.github.singbox-android:libbox:1.14.10`
- Existing VPN owner: `com.smhasnan.openvpn.vpn.MyVpnService`

## Decision

Use the Rust implementation in Usque App as the primary protocol reference and candidate engine:

- Upstream: https://github.com/GeorgeXie2333/usque-app
- Reviewed upstream revision: `f0358c5638929e7ad76565fcbdf3a38270498bda`
- License reported by upstream repository: MIT. Preserve its copyright and license notices if any code is incorporated.
- Relevant reviewed areas: Rust HTTP/3 transport, HTTP/2 fallback, Cloudflare registration, Android JNI/VpnService bridge, Android Keystore identity storage, security policy and Android validation notes.

Do not use the upstream APK. Do not add the upstream app as a runtime service or make VANTIS depend on an author-controlled endpoint. Cloudflare registration and WARP ingress are unavoidable service endpoints when using Cloudflare WARP; that is not a connection to the upstream author.

Do not use Aether as the initial implementation source. The reviewed TLS code has unsafe verification defaults and a pin-verification bypass condition that must be resolved before it could be considered.

## Findings from the VANTIS baseline

1. `MyVpnService` is already the single Android `VpnService` and owns both OpenVPN and sing-box sessions.
2. sing-box profiles currently start through `SingBoxTunnel` and `LibboxRuntime`.
3. Android only permits one active VPN service per user. A second independent Usque `VpnService` must not be started alongside VANTIS.
4. The current parser recognizes a Cloudflare WireGuard endpoint and labels it `WARP`; it still produces a WireGuard endpoint configuration. This is not Cloudflare's consumer MASQUE transport.
5. The current libbox dependency is 1.14.10. Merely upgrading to a generic MASQUE-capable sing-box release is not proof of Cloudflare compatibility: Cloudflare's client flow uses its own CONNECT-IP dialect, registration and endpoint identity handling.
6. No native MASQUE implementation, APK, successful build, or real-device WARP connection is established by the baseline.

## Required integration shape

- Keep `MyVpnService` as the only Android VPN service.
- Introduce an explicit engine type for Cloudflare MASQUE. Do not infer MASQUE from a hostname and silently route it through the WireGuard parser.
- Reuse VANTIS's existing TUN ownership. The Rust engine must receive the already-established TUN file descriptor (or an explicitly designed FD handoff) and must not create a second competing TUN.
- Reuse the service's lifecycle, foreground notification, network-change handling, reconnect and disconnect serialization. A native engine callback must not publish CONNECTED until the tunnel is actually ready.
- Protect transport sockets through the existing `VpnService.protect()` mechanism and bind them to the underlying network so the outer connection cannot route into its own TUN.
- Keep Cloudflare device identity private key material in Android Keystore-backed storage. Never log private keys, registration tokens, certificates, profile contents or raw sensitive responses.
- Vendor and pin the required Rust source and all build dependencies to immutable revisions. Preserve notices. Do not include upstream GUI, updater, geo downloads, optional subscription features or analytics unless separately justified and reviewed.
- No paid component, hosted backend, domain, API subscription or external control server may be added.

## Mandatory security gates

- TLS certificate validation and the enrolled endpoint public-key pin are mandatory and fail closed. No insecure fallback, trust-all mode or silent pin bypass.
- Registration and re-registration must use authenticated Cloudflare endpoints only. Reject unexpected redirects and validate response shape and bounds.
- IPv4 and IPv6 default routes must be carried by the tunnel. DNS must use the tunnel; no direct/system-DNS fallback is acceptable for protected mode.
- Protect and bind the outer transport socket to the physical network.
- On engine crash, pin mismatch, DNS failure, network transition or tunnel startup failure, do not report CONNECTED and do not silently leave traffic unprotected. Document the exact fail-closed behavior.
- Disable split tunneling and bypass routes in the initial WARP implementation.
- Provide an explicit setup note for Android Always-on VPN and Block connections without VPN. App-level behavior alone cannot guarantee system lockdown after process death.
- Pin Cargo dependencies, produce an SBOM, review dependency licenses and audit all network destinations. No telemetry or updater traffic to the upstream author is permitted.

## Required verification before release

1. Compile and unit-test the Rust core and Android JNI bridge for the supported ABIs.
2. Test registration, identity persistence, re-registration, key rotation and pin mismatch.
3. Test on the Samsung A31 / Android 12 target device, not only an emulator.
4. Verify IPv4, IPv6, DNS, WebRTC and direct-route behavior using independent external leak tests and packet capture.
5. Exercise Wi-Fi/mobile handoff, airplane mode, captive portal, screen-off/Doze, reboot, app process kill, service crash, DNS failure and endpoint pin mismatch.
6. Confirm that Android lockdown blocks traffic when the VPN process is unavailable.
7. Record exact device, Android build, test method and results. Never claim "zero leaks" without evidence; report tested conditions and residual limitations.

## Current status

- WARP WireGuard profile detection: present in the baseline.
- Cloudflare MASQUE transport: not integrated.
- Rust source vendoring / JNI bridge: not started.
- Android TUN FD integration: not started.
- Compile / unit tests / APK / physical-device tests: not run.
- Release readiness: no.

This record intentionally prevents the existing WireGuard import label from being mistaken for a working Cloudflare MASQUE implementation.
