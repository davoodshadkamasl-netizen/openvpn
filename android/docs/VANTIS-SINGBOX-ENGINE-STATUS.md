# VANTIS sing-box integration: engineering record

**Status date:** 2026-12-19  
**Repository:** `davoodshadkamasl-netizen/openvpn`  
**Branch:** `feature/vantis-libbox-bootstrap`  
**Initial recorded branch head:** `2a1081cf21c93f308c7e49355c71d2e5dcb482ca`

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

The latest source commit at the time of the initial record was `2a1081cf21c93f308c7e49355c71d2e5dcb482ca`. Later source commits are listed in the follow-up sections below.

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

**Recorded result:** Gradle reported `BUILD SUCCESSFUL` for `:app:compileDebugKotlin`, with no Kotlin compilation error in the supplied output. All seven actionable tasks were reported `UP-TO-DATE`; Gradle reused existing task outputs rather than demonstrating a clean, forced recompilation. The exact local checkout commit was not included in the output, so this result is not cryptographically tied to the branch head at the time of this update.

## Follow-up source audit: StringIterator length contract

On 2026-12-19, a source audit found that the Kotlin `StringArray` adapter returned `0` from `len()` for every collection while still exposing elements through `hasNext()/next()`. The libbox `StringIterator` contract includes a length method; reporting zero for non-empty lists violates that contract and can cause consumers to treat package, address, DNS, or gateway collections as empty.

Fixed in commit `79b7700dcf55abb8774bda137477125efa4ef599`:
- The adapter now receives a materialized `List<String>` and reports the number of elements remaining from `len()`.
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


## Follow-up audit: callback dispatch and service lifecycle (2026-12-19)

The service implementation was located at:

`android/app/src/main/java/com/smhasnan/openvpn/vpn/MyVpnService.kt`

The current source was reviewed together with `SingBoxTunnel.kt`. This is an initial source audit, not a completed API-contract audit.

### Findings requiring resolution

1. **Synchronous reload callback re-entry:** the `CommandServerHandler.serviceReload` proxy currently calls `reconnect()` inline. `reconnect()` calls back into `CommandServer.startOrReloadService(...)`. This creates a re-entrant native/API call from a Libbox callback. The exact callback threading/re-entry contract for the pinned 1.14.10 binding has not yet been established, so this is a high-priority risk, not a confirmed defect. Do not label it fixed until the generated 1.14.10 callback contract is checked.
2. **CommandServer publication order:** `start()` publishes `commandServer` only after `server.start()` and `server.startOrReloadService()` return. If Libbox invokes `serviceReload` during startup, the callback's `reconnect()` sees a null `commandServer`. Whether that callback can occur in this window must be checked against the pinned binding/runtime contract.
3. **Stop callback and teardown race:** `serviceStop` sets `serviceStopped` and invokes `onStopped()` immediately. The service then schedules cleanup on `serviceScope`; `SingBoxTunnel.close()` may close the same command server and TUN descriptor while startup/reload or another callback is still unwinding. The ownership and serialization guarantees are not yet proven.
4. **Service-level lifecycle:** `MyVpnService` has a session lock, `starting` and `finishing` atomics, and clears the active session before asynchronous disconnect. `onDestroy()` cancels the scope and closes both engines. These guards are useful, but the interaction between a callback-triggered stop, a concurrent start, and `onDestroy()` still needs a race-focused review.
5. **Network change path:** the network monitor calls `singBoxSession?.onNetworkChanged()`; that updates the default interface through reflection. The reflected listener method is selected by name and parameter count (four), and invocation failures are logged. The exact callback method signature and the meaning/order of its four arguments must be verified against the pinned binding before considering this path audited.

### Confirmed scope of this pass

- Located and read the actual `MyVpnService.kt` file; previous guesses at its path were incorrect and are superseded by the path above.
- Traced the sing-box connect path, stop/disconnect path, unexpected `serviceStop` callback, reconnect action, network-change path, and `onDestroy()` cleanup.
- Identified the above re-entry, publication-order, and teardown-serialization questions.
- Compared the platform adapter shape with the SagerNet Android platform wrapper. That comparison is useful architectural reference only; it does not replace checking the generated Java API for the pinned `1.14.10` AAR.

### Not yet complete

- Exact method-by-method audit of every `CommandServerHandler` and `PlatformInterface` callback against the generated 1.14.10 API.
- Proof of callback thread affinity, re-entrancy rules, nullability, and ownership semantics.
- A serialized lifecycle design and targeted fixes for any confirmed races.
- Local compile after the latest source commits and real-device tunnel/traffic tests.

No code change is claimed by this audit entry. **Correction:** the branch-head SHA recorded in the previous version of this section was stale. The verified branch head after that audit was `6cd3c286760b12e96de3554dfed2a0039129ba95`.


## Follow-up source fixes: callback publication and typed network listener (2026-12-19)

Source commit: `6dde920273c628c30886b58f2e75838da199e5d5`

The following changes were made in `android/app/src/main/java/com/smhasnan/openvpn/nativevpn/SingBoxTunnel.kt`:

1. **Publish CommandServer before starting the managed service.** `commandServer` is now assigned immediately after `server.start()` and before `server.startOrReloadService(...)`. The previous ordering left the field null throughout the managed-service startup call, even though the `serviceReload` callback delegates to `reconnect()` and requires that field. Failure cleanup clears the field only when it still refers to the same server, then closes the server.
2. **Replace reflective InterfaceUpdateListenerRef calls with the typed binding.** The listener is now stored as `InterfaceUpdateListenerRef?`; updates call `updateDefaultInterface(name, index, false, false)` directly and teardown calls `close()`. This removes method-name/parameter-count reflection and makes Kotlin compilation validate the callback method signature.

### API/reference evidence and scope

- The SagerNet Android reference implementation exposes the same typed listener and calls `updateDefaultInterface(name, interfaceIndex, false, false)` directly in its `DefaultNetworkMonitor`: https://raw.githubusercontent.com/SagerNet/sing-box-for-android/dev/app/src/main/java/io/nekohasekai/sfa/bg/DefaultNetworkMonitor.kt
- Its `PlatformInterfaceWrapper` uses the same five-argument `findConnectionOwner` shape and typed `InterfaceUpdateListenerRef`: https://raw.githubusercontent.com/SagerNet/sing-box-for-android/dev/app/src/main/java/io/nekohasekai/sfa/bg/PlatformInterfaceWrapper.kt
- Its `BoxService.serviceReload()` calls the managed-service reload synchronously, and `serviceReload0()` calls `startOrReloadService` on the existing server: https://raw.githubusercontent.com/SagerNet/sing-box-for-android/dev/app/src/main/java/io/nekohasekai/sfa/bg/BoxService.kt
- The upstream Android service stores the started `CommandServer` before invoking the managed-service start path. VANTIS now follows that ordering.

These reference files are from the SagerNet Android `dev` branch, not a byte-for-byte source extraction from the pinned 1.14.10 AAR. They are strong implementation references, but they do not prove every callback threading or ownership guarantee of the exact AAR. The typed listener call is now compile-checked only when the project owner next builds this updated source locally.

### Remaining lifecycle audit

- Stop-callback timing relative to the final `startOrReloadService` return and the subsequent UI CONNECTED state still needs race analysis.
- Teardown ordering for the TUN descriptor, listener, and command server still needs a focused ownership review.
- The complete generated API surface and callback thread-affinity of the exact pinned AAR have not been independently extracted and audited.
- No local compile has been run against commit `6dde920273c628c30886b58f2e75838da199e5d5`; the previously supplied compile result predates this patch.
- No APK build, Actions run, device connection, or protocol traffic test was performed.

**Current verified source head before this documentation update:** `6dde920273c628c30886b58f2e75838da199e5d5`.


## Pinned 1.14.10 API contract audit (source-level) (2026-12-19)

The exact upstream sing-box source tag `v1.14.10` was inspected, rather than inferring the API from a moving branch:

- `experimental/libbox/platform.go`: https://github.com/SagerNet/sing-box/blob/v1.14.10/experimental/libbox/platform.go
- `experimental/libbox/command_server.go`: https://github.com/SagerNet/sing-box/blob/v1.14.10/experimental/libbox/command_server.go
- `experimental/libbox/tun.go`: https://github.com/SagerNet/sing-box/blob/v1.14.10/experimental/libbox/tun.go
- `experimental/libbox/iterator.go`: https://github.com/SagerNet/sing-box/blob/v1.14.10/experimental/libbox/iterator.go
- `experimental/libbox/service.go`: https://github.com/SagerNet/sing-box/blob/v1.14.10/experimental/libbox/service.go

### Confirmed interface contracts

1. `CommandServerHandler` in the pinned source declares `ServiceStop() error`, `ServiceReload() error`, `GetSystemProxyStatus() (*SystemProxyStatus, error)`, `SetSystemProxyEnabled(bool) error`, `TriggerNativeCrash() error`, `WriteDebugMessage(string)`, and `ConnectSSHAgent() (int32, error)`. VANTIS's proxy branches cover these callbacks; the two system-proxy status flags are deliberately false.
2. `PlatformInterface` in the pinned source declares the expected callbacks for TUN creation, socket protection, connection-owner lookup, default-interface monitoring, interface enumeration, Wi-Fi state, DNS cache, notifications, neighbor monitoring, shell, bridge, and Tailscale hostname. The VANTIS proxy handles the core tunnel/network callbacks and rejects unavailable shell/bridge/neighbor operations.
3. `InterfaceUpdateListener` has both `UpdateDefaultInterface(string, int32, bool, bool)` and `UpdateNetworkPath(string)`. VANTIS only sends the default-interface update; network-path reporting remains unused because power-report integration is disabled.
4. `TunOptions` exposes route-prefix iterators and DNS/package iterators. `StringIterator` explicitly requires `Len() int32`, `HasNext()`, and `Next()`. This confirms why the earlier zero-length adapter was incorrect and why the sized adapter is required.
5. The pinned `service.go` obtains the TUN FD from `OpenTun`, queries its interface name, registers that name with the interface monitor and platform interface, duplicates the FD for the core TUN, and retains the original ownership with the platform. VANTIS retains the `ParcelFileDescriptor` and returns its FD, matching the reference Android service ownership pattern.
6. The pinned `CommandServer.Start()` starts the local gRPC server; `StartOrReloadService` starts/reloads the managed service. The upstream Android service publishes the command server before invoking the managed-service start path. VANTIS now follows that order.

### Additional explicit-failure correction

Source commit: `7e176cb79ec651bc3e9e24eab6d482435acf206e`

The proxy previously returned null for operations whose pinned API reports errors even though VANTIS did not implement them. It now throws `UnsupportedOperationException` for system-proxy control, shell checks/sessions, bridge creation, neighbor-monitor start/close, and platform notification send/cancel. This prevents those unsupported requests from being reported as successful no-ops. `registerMyInterface` and `clearDNSCache` remain no-ops; the official Android reference also leaves `registerMyInterface` empty, and VANTIS does not provide a platform-local DNS cache.

### Audit boundary

This verifies the Go API contract at the exact upstream `v1.14.10` tag and compares VANTIS's callback mapping to the Android binding usage. It does **not** independently extract the generated Java classes from the distributed AAR, establish callback thread affinity for every runtime path, or replace a compile against the updated branch. Runtime lifecycle races and real tunnel traffic remain unverified.

**Source commits in this pass:** `6dde920273c628c30886b58f2e75838da199e5d5`, `7e176cb79ec651bc3e9e24eab6d482435acf206e`.


## Follow-up lifecycle race fix: unexpected stop vs CONNECTED publication (2026-12-19)

Source commit: `1d9c9a957410671abdcd7c14f962fbafae546b1a`

A race was identified in `MyVpnService`:

- `SingBoxTunnel.start()` can return and the service can publish `CONNECTED` while the asynchronous cleanup launched by `serviceStop` is still pending.
- Previously, `onSingBoxServiceStopped()` checked `finishing` without claiming the shutdown under `sessionLock`. The startup path could therefore publish `CONNECTED` after the stop callback had already begun handling the unexpected stop.

Correction:
1. The sing-box startup path now publishes connection details and the `CONNECTED` state while holding `sessionLock`, and only if the service is not destroyed/finishing and `singBoxSession` still points to that tunnel.
2. `onSingBoxServiceStopped()` now claims the shutdown by setting `finishing` under the same `sessionLock` before scheduling asynchronous teardown.

This establishes an ordering between the success-state publication and the unexpected-stop callback. It does not prove every native teardown race is eliminated; concurrent reconnect, network handover, service destruction, and callback completion still require runtime validation.

No local compile or device test has been run against this source commit.


## Follow-up network-listener ownership fix (2026-12-19)

Source commit: `cb46adeee3bde1cc4f0e29b7e66e228b0d1e3126`

The default-interface callback could be invoked by the network monitor while libbox was closing that listener. A plain reference plus direct `close()` allowed an update/close race. VANTIS now wraps `InterfaceUpdateListenerRef` in a closeable lease:
- New listeners replace the old lease under a dedicated lock.
- Each callback acquires a lease use before invoking `updateDefaultInterface`.
- Closing marks the lease unavailable immediately, but defers the underlying `close()` until in-flight callbacks leave.
- Service teardown and libbox's `closeDefaultInterfaceMonitor` use the same lease path.

This follows the ownership pattern in the SagerNet Android reference `DefaultNetworkMonitor.kt` and prevents a callback from using a listener after its native reference has been closed. It remains a source-level fix pending compilation and runtime network-handover tests.


A follow-up edge case was corrected in source commit `922ef1d6107808f7622f5c4bfb548579e871558c`: if libbox registers the exact same `InterfaceUpdateListenerRef` instance again, VANTIS now retains the existing lease instead of closing the object and wrapping the already-closed reference in a new lease.


## StringIterator remaining-length semantics correction (2026-12-19)

Source commit: `4eb4eb57377cd1fb41c8ea2aa641761dab8570bc`

A deeper comparison with the exact pinned upstream `experimental/libbox/iterator.go` showed that `Len()` returns the **remaining** number of elements, not the original collection size: the upstream iterator removes each element as `Next()` consumes it. VANTIS's prior sized adapter returned a constant initial size. It now tracks an index and implements:
- `len() = values.size - index`
- `hasNext() = index < values.size`
- `next() = values[index++]`

This corrects the adapter to match the pinned iterator semantics throughout consumption, not only before the first element is read.


The same iterator comparison also confirmed that upstream `Next()` returns the type's zero value when exhausted. Source commit `503a77baa9a0f20c1cbfc3016865d0afea3d1339` makes VANTIS's `StringArray.next()` return an empty string after exhaustion instead of throwing an index exception.


The same exhaustion audit covered `NetworkInterfaceIterator`: the pinned Go iterator returns a nil pointer when `Next()` is called after exhaustion. Source commit `f74b7020f211b42393eec9a80cde84ed35b0961c` makes the VANTIS dynamic proxy return null in that case instead of throwing from Kotlin's iterator.



## Follow-up generated-listener binding compatibility fix (2026-12-19)

Source commit: `9005b399de8e2ae86dc1922ce880bc142810c9d9`

The first local compile on the pinned VANTIS source commit `3237fe3a0dc4d3dedae3499826054b3b84113fe4` failed because the resolved `libbox:1.14.10` dependency did not expose the statically imported Kotlin symbol `InterfaceUpdateListenerRef`.

Correction:
- Removed the compile-time import and type dependency from `SingBoxTunnel.kt`.
- The dynamic `PlatformInterface` proxy now retains the callback argument as `Any`.
- Listener update and close operations are invoked through checked method lookup, while preserving the existing lease and deferred-close synchronization.

This removes the unresolved static symbol without silently skipping the listener operations: a missing runtime method fails explicitly. The change is a compile-compatibility correction, not proof that the listener bridge works at runtime. It still requires a fresh local compile and device tests covering listener registration, network changes, replacement, and close races.



## Follow-up Kotlin nested-class receiver fix (2026-12-19)

Source commit: `a2248cfd7eaf6926b299b16dd795338e77fbaaaa`

The first compile after the listener binding compatibility change exposed two Kotlin errors: the nested `InterfaceListenerLease` class attempted to call private helper functions on its enclosing `SingBoxTunnel` instance, which a non-inner nested class cannot access implicitly.

Correction:
- Injected the listener-close operation into `InterfaceListenerLease` as a function parameter.
- The lease now invokes that supplied operation when the final active callback exits or when an idle lease is closed.
- The outer class supplies the callback, preserving the existing deferred-close behavior without an implicit outer-instance reference.

This is a source-level Kotlin compile correction. It has not yet been locally compiled or runtime-tested.


## Local compile, unit-test, and APK assembly verification (2026-12-19)

The project owner supplied terminal output from the local Windows/Android Gradle build.

**Exact tested source commit:** `a2248cfd7eaf6926b299b16dd795338e77fbaaaa`

### Kotlin compile

Command:

```powershell
.\gradlew.bat --no-configuration-cache --no-build-cache :app:compileDebugKotlin
```

Result: `BUILD SUCCESSFUL` (14 seconds; 7 actionable tasks, 1 executed and 6 up-to-date).

Warnings reported:
- `ConnectivityManager.allNetworks` usage is deprecated.
- Kotlin/Java nullable type mismatch warning at `SingBoxTunnel.kt:435`.

No Kotlin compile errors were reported.

### Unit tests and APK assembly

Command:

```powershell
.\gradlew.bat --no-configuration-cache --no-build-cache :app:testDebugUnitTest :app:assembleDebug
```

Result: `BUILD SUCCESSFUL` (23 seconds; 49 actionable tasks, 13 executed and 36 up-to-date). The owner confirmed that the expected debug APK exists at:

`android/app/build/outputs/apk/debug/app-debug.apk`

Reported SHA-256:

```text
777BCD93BA6B8E2920F13F570B85DD320427C8274E9C6CDE4F79C125BC6DEF47
```

The owner also reported:
- `git rev-parse HEAD` = `a2248cfd7eaf6926b299b16dd795338e77fbaaaa`
- `git status --short` returned no entries (clean working tree).

### Verification boundary

This establishes that the exact source commit above compiled, the configured unit-test task completed successfully, and a debug APK was assembled locally with the stated hash. The supplied Gradle summary does not include individual test counts, so it is not evidence of test coverage or that every test meaningfully exercised the sing-box integration.

Still **not verified**:
- Installation and launch on a physical Android device.
- Successful sing-box service startup and sustained tunnel operation.
- Actual traffic routing, DNS behavior, leak resistance, reconnect, or network handover.
- Working connections for any individual protocol or import format.

Do not describe the protocols as operational until real-device connection and traffic tests are completed. No GitHub Actions build, merge, root submodule update, or release was performed.


## Follow-up warning cleanup after successful local APK build (2026-12-19)

Source commit: `8378242aa4397221a3f5f62ef34d6ef16d1e0ec3`

The project owner's successful compile reported two warnings in `SingBoxTunnel.kt`:

1. `ConnectivityManager.allNetworks` is deprecated on newer Android releases. The synchronous `getInterfaces` callback still needs a current snapshot of available networks; replacing it with an asynchronous `NetworkCallback` would change the callback contract and cannot be treated as a drop-in replacement. The method now has a narrowly scoped `@Suppress("DEPRECATION")` annotation and a comment explaining this constraint. This suppresses the warning; it does not make the Android API non-deprecated.
2. Kotlin reported a nullable Java type mismatch at the dynamic proxy factory return. The result of `Class.cast` is now checked explicitly and throws a clear error if the proxy instance is unexpectedly null.

These are small source-level warning/defensive-correctness changes. **They have not yet been compiled locally.** The previously recorded successful compile and APK hash apply to commit `a2248cfd7eaf6926b299b16dd795338e77fbaaaa`, not this newer commit.

The next local verification must use commit `8378242aa4397221a3f5f62ef34d6ef16d1e0ec3` (or a later descendant) before any APK from it is treated as build-verified.


## Follow-up unexpected-stop cleanup race correction (2026-12-19)

Source commit: `f8007c9a0c05e882cd57eb3fac2b0f4cbf710d43`

A concrete startup-failure race was found in `MyVpnService.onSingBoxServiceStopped()`:

- The libbox `serviceStop` callback could claim `finishing` and schedule cleanup.
- Before that coroutine read `singBoxSession`, the startup failure path could clear the field and close the tunnel.
- The callback coroutine then returned early because the session field was null. Since `finishing` was already true, the ordinary `fail() -> onSessionFinished()` path could also skip its terminal cleanup, potentially leaving the foreground service running without a tunnel.

Correction:
- Claim the unexpected stop and detach the current `singBoxSession` in the same `sessionLock` critical section.
- The cleanup coroutine now proceeds even if no session object was present, ensuring it still clears the desired connection, reports the unexpected stop, updates the notification, and stops the service.
- Closing the detached session remains safe against a concurrent startup cleanup because `SingBoxTunnel.close()` is idempotent.

This is a source-level race correction based on the observed lock/field ordering. It has **not yet been locally compiled or exercised on a device**.

## Current local verification target

The latest source branch now includes:
- `8378242aa4397221a3f5f62ef34d6ef16d1e0ec3`: explicit non-null dynamic proxy result and documented suppression of the deprecated synchronous network snapshot API.
- `f8007c9a0c05e882cd57eb3fac2b0f4cbf710d43`: atomic detach and guaranteed terminal cleanup for an unexpected libbox stop.

The previously verified APK hash belongs to `a2248cfd7eaf6926b299b16dd795338e77fbaaaa`. It does **not** identify the newer source. Re-run local compile, unit tests, and APK assembly on the current branch head before installing a new build.


## Follow-up fail-closed handling for unknown libbox callbacks (2026-12-19)

Source commit: `788872d14a4e69325b3dc0bb3971b6ea28bda034`

The dynamic proxies for `CommandServerHandler`, `PlatformInterface`, and `NetworkInterfaceIterator` previously returned Java primitive defaults or null for any callback name not explicitly handled. That could silently make an unexpected API callback look like a successful no-op.

Correction:
- Unknown callback names now throw `UnsupportedOperationException` with the interface and method name.
- Removed the generic default-value helper.
- Explicitly supported callbacks and intentionally unsupported optional platform operations retain their existing behavior.

This is fail-closed compatibility behavior. It makes an unexpected binding/API change visible instead of silently fabricating a default result. It is source-level only and requires a local compile and runtime callback exercise.


## Local verification of fail-closed callback and lifecycle fixes (2026-12-19)

The project owner supplied a successful local Gradle run on exact commit:

`bab5238a3066df1f47fa79d2c85cf7c70e646ef0`

Command:

```powershell
.\gradlew.bat --no-configuration-cache --no-build-cache :app:compileDebugKotlin :app:testDebugUnitTest :app:assembleDebug
```

Result: `BUILD SUCCESSFUL` (18 seconds; 49 actionable tasks, 12 executed and 37 up-to-date).

The owner confirmed:
- `git rev-parse HEAD` = `bab5238a3066df1f47fa79d2c85cf7c70e646ef0`
- `git status --short` returned no entries.
- Debug APK exists at `android/app/build/outputs/apk/debug/app-debug.apk`.
- APK SHA-256: `DFF32F6B08A4F2C309AD8B23652F4D6C3C10303DB2EF7CA77292BF09D71627BC`.

This verifies compilation, completion of the configured unit-test task, and APK assembly for the recorded commit. The Gradle summary does not expose individual test counts or prove coverage of the changed lifecycle and proxy behavior.

Physical-device installation, sing-box startup, tunnel traffic, DNS, reconnect, network handover, and individual protocol operation remain unverified.


## Follow-up fail-closed TUN option decoding (2026-12-19)

Source commit: `4c89908efe777132eae7efa088174e6aa2c91d5d`

A static review found that the reflection adapters used while constructing Android's TUN could silently convert API mismatches into plausible but incorrect network settings:

- A missing list getter or missing iterator methods was treated as an empty list.
- A missing string getter was converted to an empty string.
- A missing or non-numeric integer getter was converted to zero.

For route-prefix data, a zero prefix or an empty list can materially change routing behavior. The adapter now fails explicitly when a required getter is missing, a required iterator is null or malformed, an iterator returns null before exhaustion, or a required string/integer has the wrong type. It no longer fabricates empty strings or numeric zero values for these failures.

This is a defensive source correction only. No compile, unit-test, APK assembly, device install, or traffic test has been run against this commit. The latest locally verified APK remains tied to `bab5238a3066df1f47fa79d2c85cf7c70e646ef0`, not this newer source.



## Android TUN adapter fail-closed follow-up (2026-12-19)

Source commits:
- `d4dad208f008370281a1442636c319dea4b2d103`
- `e836570e19cc351cfc26605b4a3384f09ba17318`

A review of the exact `libbox:1.14.10` pin and the Android TUN adapter found three cases where a local platform failure could be converted into a plausible but incomplete network state:

1. `VpnService.Builder.addDisallowedApplication()` failures were caught and ignored. That could leave an application inside the VPN even though libbox explicitly requested its exclusion. The exception now aborts TUN establishment instead of silently weakening the package policy.
2. `NetworkInterface.getNetworkInterfaces()` failures were converted into an empty interface list. The adapter now propagates enumeration failure. It also no longer fabricates a down interface, zero MTU, or no-multicast flag when the corresponding Java interface query throws.
3. The collection adapters previously removed null elements from Iterable/Array values. They now reject null entries with the property name and index, matching the fail-closed behavior already used for reflected iterators.

The pinned upstream `v1.14.10` source contract confirms:
- `TunOptions.GetDNSMode()` returns `*StringBox`.
- `TunOptions.GetDNSServerAddress()` returns `StringIterator` plus an error.
- `RoutePrefix.Address()` returns a string and `RoutePrefix.Prefix()` returns `int32`.
- `RoutePrefixIterator` exposes `HasNext()` and `Next()`.

The generated Java bridge from the exact AAR has not yet been independently decompiled; Go source signatures do not by themselves prove every gomobile-generated Java method name or nullability annotation. The AAR release is pinned as `1.14.10`, SHA-256 `31151e3600f6a5844d50cde7b8e5c0b45a45aa0cb4592532898f23f76b0b2326`.

**Verification boundary:** these are source-level corrections only. No local compile, unit-test run, APK assembly, device install, or traffic test has been performed against these commits. The last owner-confirmed successful local build remains commit `bab5238a3066df1f47fa79d2c85cf7c70e646ef0`. No Actions run, merge, root submodule update, or release was performed.


## Owner local verification: commit ca624426 (2026-12-19)

The project owner ran the following command successfully from the Android project directory while the checkout was detached at `ca62442640890e3d93803f0f515df242faa2a83f`:

```powershell
.\gradlew.bat --no-configuration-cache --no-build-cache :app:compileDebugKotlin :app:testDebugUnitTest :app:assembleDebug
```

Observed result: `BUILD SUCCESSFUL in 20s`; 49 actionable tasks, 12 executed and 37 up-to-date. The produced debug APK is `android/app/build/outputs/apk/debug/app-debug.apk` with SHA-256:

`32F48B3B1EB2384E6CDCFFE61409DE87EC263B3A2222F4B13886C04B82327035`

The owner also ran `git -C .. status --short` and reported no output, indicating no reported working-tree changes in the Android repository.

This verifies Kotlin compilation, the configured debug unit-test task, and debug APK assembly for this exact source commit. It does not establish test coverage, successful installation, VPN runtime behavior, DNS privacy, protocol interoperability, or real traffic routing. No device test has yet been reported.

## Follow-up Android TUN and split-tunnel audit (2026-12-19)

Source commits:
- `87bf96f7819854cb50da409400eaba9fda6aa3d5`
- `5a4bed9537042a5e9ea5cf0d602e537daa560ad8`
- `39f20b1467bcc2a45d11161ab5c08ebaa58b0200`
- `501c0a9e1ffdee7e0c57301ac00c09563eb8c802`

### Corrections applied

1. **Package inventory is no longer queried when split tunneling is off.** When include/exclude mode is active, a PackageManager exception is now distinguished from a genuinely empty installed-app set. The service stops with a specific error instead of passing an empty set into policy validation and misreporting the cause.
2. **Exclude-list application is now all-or-nothing.** If Android refuses any `addDisallowedApplication()` call, the connection stops. The previous warning-only path left the selected app inside the tunnel, which was the safer traffic direction, but the requested split policy was only partially applied and the later generic warning could incorrectly claim that every selected app bypassed the VPN.
3. **Enabled sing-box DNS must provide at least one usable DNS address.** When `autoRoute` is enabled and DNS mode is not `DNSModeDisabled`, blank-only or empty DNS iterator output now aborts TUN establishment. This avoids creating a routed VPN with no DNS server configured in Android, which could otherwise fall back to the underlying network's resolver.
4. Pure Kotlin tests cover package-inventory exceptions in both split modes, successful inventory loading, and the no-query behavior when split tunneling is off.

### Audit findings retained without speculative changes

- The manifest declares `QUERY_ALL_PACKAGES`, with a comment documenting the Android 11+ package-visibility requirement and the separate Google Play declaration. The permission is present in the source; Play approval is a separate distribution-policy question.
- `getInterfaces()` uses a synchronous `allNetworks` snapshot because libbox's callback is synchronous. A network may disappear between enumeration and querying its `LinkProperties` or `NetworkCapabilities`; null results and missing interface matches are skipped as stale/unavailable entries. Java interface-enumeration failure itself remains fatal. No evidence currently justifies converting transient per-network nulls into a fatal error.
- The IPv4/IPv6 default-route fallback is retained. The pinned sing-box TUN documentation states that `inet4_route_address` / `inet6_route_address` provide custom routes **instead of the default** when `auto_route` is enabled. An empty custom route list therefore does not mean “route no traffic”; adding the family default route is consistent with that contract when the TUN has an address for that family.
- The TUN descriptor remains owned by the Android platform adapter. The pinned libbox service duplicates the returned FD for core packet I/O; closing the retained `ParcelFileDescriptor` during idempotent tunnel teardown is consistent with that ownership split. No lifecycle ordering change was justified by the source reviewed.
- DNS mode disabled intentionally does not add an Android DNS server. Non-disabled DNS mode now fails if no usable server is exposed.

### Verification boundary

These changes are source edits and pure Kotlin tests only. They have **not** been compiled or run locally. The last owner-confirmed successful local build remains commit `ca62442640890e3d93803f0f515df242faa2a83f`; it does not cover any of the source commits listed above. No GitHub Actions build, APK build, device install, merge, root submodule update, or release was performed.

## Owner local verification: commit d85dc2e (2026-12-19)

The project owner fetched `origin/fix/vantis-libbox-listener-api`, detached the Android repository at `d85dc2eb580e2c99675dbef0ac41de988e69a1a9`, and ran from the Android project directory:

```powershell
.\gradlew.bat --no-configuration-cache --no-build-cache :app:compileDebugKotlin :app:testDebugUnitTest :app:assembleDebug
```

Observed result: `BUILD SUCCESSFUL in 20s`; 49 actionable tasks, 12 executed and 37 up-to-date. The owner confirmed `git -C .. rev-parse HEAD` equals the commit above and `git -C .. status --short` produced no output.

This verifies Kotlin compilation, successful completion of the configured debug unit-test task, and debug APK assembly for commit `d85dc2e`. It does not establish test coverage, runtime VPN behavior, DNS privacy, split-tunnel correctness on-device, or protocol interoperability. The APK SHA-256 was not provided in this verification report. No device install, traffic test, Actions build, merge, root submodule update, or release was performed.

## Follow-up sing-box TUN descriptor lifecycle correction (2026-12-19)

Source commit: `3afeedca8ce1c45599e4b581fb65b87a55080b4c`

The pinned sing-box `v1.14.10` source confirms that `platformInterfaceWrapper.OpenInterface` calls the Android `OpenTun` callback, then duplicates the returned descriptor with `dup(int(tunFd))` for core packet I/O. The original Android `ParcelFileDescriptor` therefore remains separately owned by the platform adapter.

The pinned `daemon/started_service.go` implementation confirms that `CloseService()` interrupts startup and acquires the lifecycle mutex before stopping the current instance. This means it waits for an in-flight service start/open-TUN callback to leave the lifecycle section.

Corrections:
1. Normal tunnel shutdown now calls `CommandServer.closeService()` before closing the adapter-owned original TUN descriptor. This avoids closing the descriptor while a service startup callback may still be returning it for the core's `dup()`.
2. Startup-failure cleanup now also closes any TUN descriptor and interface-listener lease that may have been created before startup failed. Previously the catch path closed the command server but left the adapter-owned descriptor retained.
3. The managed reload path releases the old adapter-owned descriptor before calling `startOrReloadService()`. The old core instance has its own duplicated descriptor and is stopped by sing-box's lifecycle-serialized reload; the new startup can then establish and retain a replacement TUN instead of failing the adapter's existing single-TUN guard.
4. If reload fails after a replacement descriptor was created, cleanup stops the managed service first and then releases the replacement descriptor and listener lease.

The interface-list enumeration's handling of transient null `LinkProperties` / `NetworkCapabilities` results was compared with the upstream Android implementation at `SagerNet/sing-box-for-android`; that implementation also skips such entries. The VANTIS behavior was retained. The pinned `v1.14.10` `libbox.NetworkInterface` does not expose a DNS search-domain field, so no newer-version property was copied into this pinned AAR integration.

### Verification boundary

This lifecycle correction is a source change only. It has not yet been compiled or tested locally. The last owner-confirmed successful build is commit `d85dc2eb580e2c99675dbef0ac41de988e69a1a9`; it does not include this correction. No Actions build, APK build, device install, merge, root submodule update, or release was performed.


## Owner local verification: commit a66ec0a (2026-12-19)

The project owner fetched `origin/fix/vantis-libbox-listener-api`, detached the Android repository at `a66ec0a11b488e0b6edfb2983b21d627d35e8906`, and ran from the Android project directory:

```powershell
.\gradlew.bat --no-configuration-cache --no-build-cache :app:compileDebugKotlin :app:testDebugUnitTest :app:assembleDebug
```

Observed result: `BUILD SUCCESSFUL in 17s`; 49 actionable tasks, 12 executed and 37 up-to-date. The owner confirmed `git -C .. rev-parse HEAD` equals the commit above and `git -C .. status --short` produced no output. The generated debug APK SHA-256 is `D837F96812FDA5C2D745437A396F47E8E5B664DEC9EDC7E4305D9112240D05BA`.

This verifies Kotlin compilation, successful completion of the configured debug unit-test task, and debug APK assembly for commit `a66ec0a`, including the sing-box TUN descriptor lifecycle correction. It does not establish runtime VPN behavior, DNS privacy, split-tunnel correctness on-device, or protocol interoperability. No device install, traffic test, Actions build, merge, root submodule update, or release was performed.


## Proxy share-link parser implementation (2026-12-19)

Source commits on `fix/vantis-libbox-listener-api` after the owner-verified `a66ec0a` build:
- `ae2887f11cd9db6b4450100085ff28b36334b245`: add a pure Kotlin share-link parser and sing-box 1.14.x TUN config generator.
- `99494e18e2e96c191dd4b051049492aa8521d6b2`: add parser unit tests.
- `e6a291bc2aa3c450a5da8be442279115b0cc192d` and `67a61b276d760705719e8b2da86a8debe32f880b`: recognize proxy-link text documents while preserving non-profile companion files when an OpenVPN profile is selected.
- `c8947d44c6903e826b96e2a2e038d1022bac0455` and `54445399ec009a0e5d8b1e8c46357497ced7d604`: reject insecure VLESS links, use strict Base64 decoding, and preserve literal plus signs in URI credentials.
- `217a68816a52ca9dc4737e56fe855f0d3301f43d` and `96c548fc7d0b5cfa2b4c814176bfce9d254c0508`: add tests for SIP002 credential decoding and import file classification.

Implemented share-link schemes: VLESS, VMess (Base64 JSON), Trojan and Shadowsocks. Supported transports are TCP, WebSocket and gRPC. TLS and REALITY fields are mapped where present. Explicit insecure-TLS flags and unsupported transports / Shadowsocks plugins are rejected. Text inputs with `.txt`, `.uri` or `.subscription` extensions are accepted when no OpenVPN or sing-box JSON profile is selected alongside them. Up to 200 URI entries per local file are supported as separate saved profiles; remote subscription URL fetching is not implemented.

Generated configurations use the sing-box 1.14 TUN inbound schema, a proxy final outbound, and HTTPS DNS sent through the proxy. Resolving a domain-name proxy endpoint uses the Android local/bootstrap resolver before the tunnel is established; this can expose the proxy hostname lookup to the device's configured resolver. No claim of zero DNS leakage is made for that bootstrap step.

### Verification boundary

The parser, importer integration, and tests are committed source changes only. They have **not** yet been compiled, run as unit tests, checked with the exact bundled `Libbox.checkConfig()`, or exercised on a device. The last owner-confirmed build remains `a66ec0a11b488e0b6edfb2983b21d627d35e8906` and does not include these changes. Do not install an APK until the owner builds the new branch tip successfully and the next test milestone is ready. No GitHub Actions build, merge, root submodule update, or release was performed.


### Subscription import follow-up

Commit `ab6e64424366ecc2f818b8c845de7a82d4f650af` extends the text importer to accept up to 200 links in one local subscription file and save each link as a separate profile. Every entry is parsed and passed through the pinned Libbox `checkConfig` validation before any entry from that file is persisted. A malformed entry rejects the file as a whole. Remote subscription URL fetching remains out of scope for this change.


Android compatibility note: the generated TUN inbound intentionally does not set `strict_route`. The sing-box Android client feature matrix documents that option as unsupported in the Android VPNService integration. The generated profile keeps `auto_route` and `route.auto_detect_interface` for Android routing and socket protection.


## Owner local verification: commit fa7e0e6 (2026-12-19)

The project owner fetched `origin/fix/vantis-libbox-listener-api`, detached the Android repository at `fa7e0e6c250f7828c6e5eb08828abf96992038d7`, and ran from the Android project directory:

```powershell
.\gradlew.bat --no-configuration-cache --no-build-cache :app:compileDebugKotlin :app:testDebugUnitTest :app:assembleDebug
```

Observed result supplied by the owner: `BUILD SUCCESSFUL in 14s`; 49 actionable tasks, 6 executed and 43 up-to-date. This confirms Kotlin compilation, successful completion of the configured debug unit-test task, and debug APK assembly for this exact commit. The preceding test compilation failure at `125cdd988c2bac85810debf6d2b1e95b77d283c7` was caused by a duplicate test class declaration; commit `fa7e0e6` renames the newly added test class to avoid that collision.

The owner did not provide the APK SHA-256 or a post-build `git status --short` result in this verification report. Do not infer either value. This build does not establish test coverage, successful installation, sing-box runtime behavior, DNS privacy, or real protocol traffic. Device import and connection tests remain required. No GitHub Actions build, merge, root submodule update, or release was performed.


### APK identity and clean-checkout confirmation for fa7e0e6

The owner subsequently supplied:
- `git rev-parse HEAD`: `fa7e0e6c250f7828c6e5eb08828abf96992038d7`
- `git status --short`: no output (clean working tree).
- Debug APK SHA-256: `01BE8F0CBB1408986B6F135A223F6C33C0B2DDE11A3ABC33970F68ACE8499701`

Together with the successful Gradle result above, this identifies the locally assembled debug APK with the exact source commit. It does not establish installation or runtime protocol connectivity.


## Owner device installation feedback and UI gap (2026-12-19)

The owner installed the locally available debug APK using ADB; the device returned `Success`. The owner removed it and reported that the installed app appeared to be the oldest version and did not show the expected new VANTIS capabilities. No runtime import, VPN connection, or traffic test was completed. Treat the install as a failed product handoff, not as device validation.

Inspection of the active branch head `8ee3c2576ef4d11fde6da0536fd74fa31bdeb58d` confirms that `android/app/src/main/java/com/smhasnan/openvpn/ui/HomeScreen.kt` still presents `OpenVPN Client` / `Home`; the recent share-link work adds explanatory copy but does not deliver the expected VANTIS redesign. The parser/importer implementation is present in source, but the UI and device runtime acceptance gates remain open.

The active branch's `android/app/build.gradle.kts` still defaults to app version name `1.0.0` and version code `1` (debug suffix/package suffix applied). This must be corrected before the next APK handoff with a unique monotonic version/build identity and a visible in-app build-details/About surface. The next candidate must be assembled locally by the owner, then identified by exact source commit and independently reproduced APK SHA-256 where the binary is accessible.

**Next engineering gate:** deliver a material VANTIS-branded UI milestone and explicit build identity; verify compilation, unit tests, and APK assembly on the owner's local Android Studio; then device-test import and connection separately. Do not ask the owner to install the current APK again. Do not claim any proxy protocol operational until its real device connection and traffic are verified.
