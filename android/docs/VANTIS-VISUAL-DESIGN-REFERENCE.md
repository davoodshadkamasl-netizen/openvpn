# VANTIS Visual Design Reference

**Status:** User-approved mandatory visual target  
**Approved:** 2026-12-19  
**Scope:** Android VANTIS application UI  
**Reference:** The six-screen VANTIS design image supplied by the project owner in the conversation on 2026-12-19. This document records the approved reference; it does not claim that the image binary is stored in this repository.

## Binding requirement

The supplied six-screen design is the definitive visual reference for the Android app. The implementation must reproduce its visual language and screen composition as closely as the real application architecture and available data permit. Do not replace it with a generic OpenVPN Client appearance, a simplified redesign, or a materially different visual concept. Do not omit visual elements merely for convenience.

## Required screens and visual direction

1. **Home / disconnected:** VANTIS brand header, dark navy background, restrained blue/cyan world-map treatment, prominent circular connect control, clear disconnected state, selected profile/server card, and four compact navigation actions for link import, protocols, settings, and more.
2. **Home / connected:** Same composition and brand system, with a restrained green connection state, real elapsed connection duration, selected profile, and real traffic counters where available; clear disconnect action.
3. **Server selection:** Dark navy list screen with search, category filters, selected row treatment, country/region identity, and latency/signal only when measured from real endpoints. Do not fabricate server inventory, flags, ping, or availability.
4. **Protocols:** Four-card visual grid matching the reference's VLESS, VMess, Trojan, and Shadowsocks presentation. Only show protocols as available when their actual import and runtime support has been implemented and verified; otherwise distinguish unavailable/incomplete states honestly.
5. **Settings:** Compact dark cards, clear toggles and rows, Persian language as the default where localization infrastructure supports it, and a restrained accent palette.
6. **About:** Centered VANTIS identity, app name, actual build/version identity, and concise privacy/product information.

## Visual system

- Primary surfaces: deep navy / midnight blue.
- Accents: controlled electric blue and cyan; green reserved for connected/success states. Purple may be used sparingly as shown in the reference.
- Use restrained gradients, soft glass-like cards, subtle borders, rounded corners, and disciplined glow around primary status/control elements.
- Typography must remain legible and polished. Avoid oversized decorative text, excessive glow, loud saturated color blocks, clutter, and emoji-based interface decoration.
- Preserve the reference's overall spacing, hierarchy, icon placement, card proportions, and bottom navigation structure as closely as practical on Android screen sizes.

## Accuracy and implementation constraints

- The reference image is a visual target, not evidence that backend capabilities exist.
- Never display sample countries, server names, flags, ping values, download/upload speeds, IP addresses, connection duration, or protocol availability as if they were live data.
- Connection state, counters, server identity, and diagnostics must be driven by actual app state. If a value is unavailable, omit it or show an explicit unavailable state.
- Do not claim that the visual target is implemented until the actual Android source has been changed and reviewed. A mockup or screenshot alone is not implementation.
- Preserve existing VPN lifecycle, security, import, and profile behavior while implementing the UI.
- No paid services, assets, libraries, fonts, or licenses without explicit owner approval. Prefer locally bundled, license-compatible assets and existing project dependencies.
- Keep the project owner's zero-budget constraint.
- This is a mandatory product design requirement, not permission to fabricate protocol/server functionality or to weaken security.

## Acceptance gate

The next UI milestone is acceptable only after the actual app source implements the approved visual language across the listed screens, the app has a distinguishable version/build identity, and the result has been built and inspected. Do not ask the owner to install a build that only changes labels or app name while retaining the generic OpenVPN Client UI.
