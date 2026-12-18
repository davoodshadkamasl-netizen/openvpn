# VANTIS sing-box integration: engineering record

**Status date:** 2026-12-19  
**Repository:** `davoodshadkamasl-netizen/openvpn`  
**Branch:** `feature/vantis-libbox-bootstrap`  
**Recorded branch head before this documentation commit:** `2a1081cf21c93f308c7e49355c71d2e5dcb482ca`

This document is the durable engineering record for the current VANTIS sing-box integration work. It prevents completed investigations and fixes from being repeated as if they had never happened. It does not claim protocol or device-runtime validation that has not been performed.

## Completed source changes

The following work is present on this branch:

1. Added the sing-box Android runtime dependency `com.github.singbox-android:libbox:1.14.10` and its JitPack repository configuration.
2. Added process-level Libbox initialization using `SetupOptions` and `Libbox.setup(options)`.
3. Added a separate `SING_BOX` profile engine while preserving the existing OpenVPN engine and v1 profile-store migration.
4. Added structural sing-box JSON validation and engine-level `Libbox.checkConfig(config)` validation before a JSON profile is stored.
5. Added encrypted profile persistence for sing-box JSON configurations through the existing profile repository.
6. Added Android `VpnService` tunnel integration through `CommandServer`, a TUN file descriptor, network-interface discovery, DNS/routes, socket protection, and network-change handling.
7. Corrected the Libbox API usage against the Android binding/source corresponding to the pinned 1.14.10 line, including setup/check-config entry points, command-server lifecycle, iterator handling, interface types, mutable option objects, and network-interface handling.
8. Normalized IP address text with `InetAddress.getByAddress(address.address).hostAddress` to remove IPv6 interface scope suffixes before passing interface prefixes to Libbox.
9. Implemented `findConnectionOwner` on Android 10+ with `ConnectivityManager.getConnectionOwnerUid`, mapping the UID and package names to `ConnectionOwner`; older Android versions use the Libbox fallback.
10. Kept optional platform facilities that VANTIS does not implement explicitly unsupported rather than silently pretending they work.

## Source commits

- `44f44340a0146d62c0e92e76223756fd37632fa9`: Libbox API compatibility corrections and runtime/tunnel integration fixes.
- `a344f3f1a4c2b50554735884cf7520b69933f206`: normalize interface IP address strings before passing them to Libbox.
- `2a1081cf21c93f308c7e49355c71d2e5dcb482ca`: implement Android connection-owner lookup for the platform callback.

The latest source commit before this record was `2a1081cf21c93f308c7e49355c71d2e5dcb482ca`.

## Dependency provenance record

The app declares `com.github.singbox-android:libbox:1.14.10`. The corresponding public distribution repository has a `1.14.10` release and a release asset named `libbox.aar`. The release metadata reports:

- Asset size: `119938903` bytes
- Published SHA-256: `31151e3600f6a5844d50cde7b8e5c0b45a45aa0cb4592532898f23f76b0b2326`
- Release: https://github.com/singbox-android/libbox/releases/tag/1.14.10
- Distribution source: https://github.com/singbox-android/libbox

The release metadata and version alignment were inspected. The AAR bytes were **not independently downloaded and hashed** in this work; therefore the published digest is recorded as upstream release metadata, not as an independently reproduced verification. The distribution repository must not be described as the SagerNet upstream source repository.

## Local Kotlin compile result supplied by the project owner

Command:

```powershell
.\gradlew.bat :app:compileDebugKotlin
```

Reported output:

```
Starting a Gradle Daemon, 1 incompatible Daemon could not be reused, use --status for details
Calculating task graph as no cached configuration is available for tasks: :app:compileDebugKotlin

BUILD SUCCESSFUL in 19s
7 actionable tasks: 7 up-to-date
Configuration cache entry stored.
```

**Recorded result:** Gradle reported `BUILD SUCCESSFUL` for `:app:compileDebugKotlin`, with no Kotlin compilation error in the supplied output. All seven actionable tasks were reported `UP-TO-DATE`; Gradle reused existing task outputs rather than demonstrating a clean, forced recompilation. The exact local checkout commit was not included in the output, so this result is not yet cryptographically tied to branch head `2a1081c...`.

## Follow-up source audit: StringIterator length contract

On 2026-12-19, a source audit found that the Kotlin `StringArray` adapter returned `0` from `len()` for every collection while still exposing elements through `hasNext()/next()`. The libbox `StringIterator` contract includes a length method; reporting zero for non-empty lists violates that contract and can cause consumers to treat package, address, DNS, or gateway collections as empty.

Fixed in commit `79b7700dcf55abb8774bda137477125efa4ef599`:
- The adapter now receives a materialized `List<String>`, records its actual size, and returns that size from `len()`.
- All VANTIS call sites now pass lists rather than iterators, including package names, TUN addresses, DNS servers, gateways, and empty include/exclude package lists.
- The previous hard-coded zero length and iterator-only constructor are removed.

This is a source-level correctness fix, not evidence of runtime connection. The exact pinned AAR must still be exercised by the local Android build and device tests.

A follow-up diff review found one remaining `excludePackage` call site still constructing the adapter from an iterator. It was corrected in commit `7b97e048f02c9ebfbd9f45a13ad7a7c1cad1b23b`; all `StringArray` call sites now pass sized lists.

## Explicitly not verified

The following must not be represented as completed:

- A clean compile forced against the exact branch head above.
- Full Gradle build, APK assembly, R8/minification, packaging, or release signing.
- Installation and real tunnel connection on the Samsung A31 or any other device.
- Traffic validation for any individual protocol.
- URI/link import, subscription parsing/refresh, or protocol-specific import UX.
- Runtime correctness under network handover, process death, reconnect races, or sustained traffic.
- Security audit of the integrated third-party engine and its complete transitive/native supply chain.
- Independent download and SHA-256 reproduction of the published AAR.

The current JSON validator recognizes endpoint types including Shadowsocks, VMess, VLESS, Trojan, Hysteria, Hysteria2, TUIC, SOCKS, HTTP, SSH, and WireGuard. Recognition and structural validation are **not proof** that each protocol can establish a working tunnel in VANTIS. Each requires valid configuration fixtures and real connection/traffic testing.

## Workflow and change-control rules

- Continue source engineering on this branch; do not restart the integration from scratch.
- Do not re-run completed investigations without a concrete new failure or changed dependency/API.
- Do not trigger GitHub Actions or create APK artifacts. APK builds remain a local Android Studio responsibility under the project owner's standing workflow decision.
- Do not merge the root VANTIS PR, move the root submodule pointer, or release without the project owner's explicit approval.
- Keep VANTIS separate from Wave and every other project.
- Update this record when a material engineering milestone is verified. Preserve the distinction between source changes, successful compilation, APK creation, and real-device protocol validation.
