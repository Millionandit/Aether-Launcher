# Project Aether - Custom Launcher & Light Sandbox

## Target Device & Environment
- Device: Huawei Nova Y90 (EMUI 13 / Android 12-13, Snapdragon 680, 6GB RAM, non-rooted).
- Privileges: Dual privilege engine supporting Dhizuku (Device Owner API, reboot-persistent) and Shizuku (ADB shell permissions).
- Constraint: Ultra-low RAM footprint and zero persistent background services. Strictly NO floating side panels, NO overlay windows, NO GPU blur shaders, and NO FPS/GPU telemetry.

## Design System
- Aesthetic: Minimalist "Liquid Glass" UI.
- Styling: Semi-transparent dark tints (#0D0D0D with alpha driven by GLASS_OPACITY) with subtle 1dp light borders (#26FFFFFF) and user-adjustable alpha transparency sliders.

## Roadmap
- Phase 1 (Completed): Rebranded to com.aether.launcher (Aether Launcher), applied Liquid Glass theme to dock/drawer/folders with real-time opacity slider, fixed EMUI 13 folder creation, and added lightweight animations.
- Phase 2 (Completed): Integrated Dhizuku + Shizuku PrivilegeManager, Boosted Games selector, one-shot pre-launch RAM cleaner, and Phase 1 leak/performance audit.
- Phase 3 (Current - Lightweight User-Space Sandbox, Minimal microG & gplayapi Store Bridge):
  1. Modular Architecture: Create clean separation via Gradle modules/packages:
     - :virtual-core: Lightweight user-space app virtualization engine (BlackBox/VirtualApp-style Binder IPC & PackageManager hook supporting Android 12/13 & EMUI 13, both arm64-v8a and armeabi-v7a) with built-in virtual signature spoofing.
     - SmartServiceManager: On-demand lifecycle manager that spins up minimal virtualized microG (GmsCore + Services Framework Proxy) ONLY when a virtualized game is active, shares a single virtual user instance across all sandboxed games, and cleanly stops virtual background services when the last sandboxed game exits.
     - :store-bridge: Lightweight Play Store client powered by gplayapi (Aurora Store API) allowing Google OAuth / anonymous login, game search, and direct split-APK/XAPK downloading straight into :virtual-core (no heavy official Google Play Store APK).
  2. Unified App Drawer & Launcher Integration:
     - Merge sandboxed games from :virtual-core directly into Neo Launcher's main App Drawer and Home Screen alongside native apps (no separate "virtual box" home screen).
     - Add a "Clone Native App to Sandbox" option and an "Aether Store (Play Bridge)" entry in Launcher Settings / Drawer.
     - Tapping a sandboxed game triggers the Phase 2 pre-launch RAM boost (with a brief, non-intrusive Toast confirming apps cleared), starts SmartServiceManager, and launches the game straight into full screen.
