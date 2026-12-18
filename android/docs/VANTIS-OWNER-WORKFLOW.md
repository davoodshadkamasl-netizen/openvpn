# VANTIS owner workflow and recovery policy

**Effective date:** 2026-12-19  
**Repository:** `davoodshadkamasl-netizen/openvpn`  
**Branch:** `fix/vantis-libbox-listener-api`

This file records the project owner's operating requirements. It is part of the VANTIS project record and must be consulted before requesting work from the owner or changing the project.

## Owner's technical role

- The owner is not expected to understand source code, Git, commits, build systems, checksums, or Android internals.
- The owner will not edit source code, modify technical settings, resolve Git conflicts, or perform technical diagnosis.
- The owner is not expected to memorize, store, compare, or manually verify commit IDs or file hashes.
- The assistant is responsible for tracking the technical state end-to-end: repository, branch, source commit, build provenance, artifact identity, test evidence, known limitations, and recovery point.
- Do not ask the owner to repeat technical identifiers that are already available in repository records or conversation context.
- When owner-side action is unavoidable, provide one exact, minimal, copy-pasteable instruction in plain language and explain only the required result. Never imply that the assistant has access to the owner's PC, Android Studio, phone, or USB connection.

## Traceability and recovery requirements

For every material source or build milestone, record in the repository:
1. Date and exact repository/branch.
2. Exact source commit used.
3. Files or components changed and the reason.
4. Verification actually performed and its result.
5. APK version/build variant, exact source commit, file size if available, and SHA-256 when the APK is actually available for hashing.
6. Device and runtime tests performed, with observed results.
7. Known unverified areas and outstanding defects.
8. A safe rollback point and the exact Git operation or commit to restore, without rewriting shared history.

Never invent a checksum, build result, APK, device test, or recovery point. Keep source commit, documentation commit, APK build, and device validation distinct. Store artifact hashes in this repository record so the owner does not have to retain them.

## Backup and change-control rules

- Before a risky source change, identify the current branch head and preserve a named recovery reference or equivalent immutable commit reference.
- Prefer additive commits and reversible changes. Do not force-push or rewrite shared history as a routine recovery method.
- Keep the last known-good source commit and its matching APK identity recorded.
- Do not overwrite or ambiguously rename deliverables. Use versioned artifact names and keep provenance beside each artifact.
- Do not claim a change is safely recoverable until the recovery reference has actually been created and checked.
- Do not mix VANTIS with Wave or any other project.

## APK and device boundary

- The assistant may maintain and test source through the authorized GitHub workflow.
- APK assembly is performed locally by the owner in Android Studio under the established project workflow. Do not run GitHub Actions to build APKs.
- The assistant cannot install an APK over USB or inspect the owner's phone unless an actual device-control capability is explicitly available in the session. Never claim an installation or device test that did not happen.
- Before asking the owner to install, ensure the candidate APK is a real available file, identify its exact source commit and verified SHA-256, and state the implemented features and known limitations.
- Do not ask the owner to calculate or compare hashes. The assistant must do that whenever the APK file is accessible; otherwise clearly state that the hash could not be independently checked.
- A successful compile, unit-test task, or APK assembly is not proof of a working VPN tunnel. Protocol support requires actual import, connection, and traffic validation.

## Zero-cost constraint

No paid servers, domains, APIs, subscriptions, tools, licenses, or publishing fees may be introduced unless the owner explicitly approves the specific cost in advance.

## Current recorded APK baseline (as of this entry)

The latest owner-confirmed locally assembled Android debug APK recorded in the project history is associated with source commit:

`fa7e0e6c250f7828c6e5eb08828abf96992038d7`

Owner-reported build command:

```powershell
.\gradlew.bat --no-configuration-cache --no-build-cache :app:compileDebugKotlin :app:testDebugUnitTest :app:assembleDebug
```

Owner-reported result: `BUILD SUCCESSFUL`; 49 actionable tasks, 6 executed and 43 up-to-date.

Owner-reported APK path on the owner's PC:
`android/app/build/outputs/apk/debug/app-debug.apk`

Owner-reported SHA-256:
`01BE8F0CBB1408986B6F135A223F6C33C0B2DDE11A3ABC33970F68ACE8499701`

This is a historical owner-supplied identity record. It does not mean the assistant currently possesses the APK bytes or can provide a download from this repository. It also does not prove installation, live tunnel operation, DNS privacy, or successful protocol traffic on the owner's Samsung A31.

## Mandatory assistant behavior

At the start of each VANTIS work session, verify the correct repository and branch, consult this policy and the engineering status record, identify the latest known-good baseline, and continue from the current project state. Do not ask the owner to act as the project's technical memory or checksum archive. Report only verified outcomes and concrete blockers.


## Owner-reported APK mismatch and installation outcome (2026-12-19)

The owner installed the locally available `app-debug.apk` through ADB; Android returned `Success`. The owner then removed the app and reported that the installed build was the oldest-looking version and did not expose the expected VANTIS feature/UI milestone. The installation was therefore not accepted as a successful product milestone. No runtime protocol test was completed.

The source inspection confirms that `HomeScreen.kt` still labels the header eyebrow `OpenVPN Client` and the screen title `Home`; the visible UI remains the existing client UI with explanatory import text, not the promised redesigned VANTIS experience. The share-link parser/importer is source implementation, not proof that the installed binary contained or exposed working features.

The Android Gradle configuration still defaults to `versionName = 1.0.0` and `versionCode = 1` (debug adds `-debug` and the package suffix `.debug`). This is inadequate for distinguishing successive engineering builds. Before the next APK handoff, introduce a unique, monotonic app version/build identity and a visible About/build-details screen, then tie the APK to the exact source commit and independently verify its SHA-256 when the bytes are available.

**Current device state:** VANTIS has been uninstalled by the owner. USB ADB previously enumerated Samsung device serial `R58N512E58T`; this proves that ADB worked at that moment, not that the assistant has direct PC/device control. Do not claim remote installation. The owner must not be asked to retain or compare technical hashes.

**Handoff gate:** do not ask the owner to install another APK until there is a material visible VANTIS UI milestone, the new version identity is set, the exact source commit is recorded, local build/test/assembly succeeds, and the APK identity is verified. Do not describe parser source as proven protocol support before device import, connection, and traffic tests.
