# CustoMIUIzer A14 — Changelog

English | [简体中文](CHANGELOG.md)

## Unreleased

## r2612.1 — 2026-12-02

versionCode 700.

### Release summary

- Customize the status bar, Dynamic Island, notifications and Control Center on HyperOS 1 / Android 14. Dual-row notification icons, battery readings and network speed indicators are more reliable.
- Customize the launcher layout, Dock, DECK recents and full-screen gestures. Dynamic Island and picture-in-picture hand off their windows more reliably.
- Save media volume per app, customize the side volume bar, and configure buttons, fingerprint actions and network automation. Manual volume changes cancel a pending restore, and switching audio outputs discards stale readings.
- Install over your existing version to keep your settings. If Dynamic Island fails to display or return, check its mode, app lists and return settings, then restart the affected processes.

### User changes

- Adjusting volume manually cancels a pending per-app volume restore. Switching audio outputs discards stale readings.
- Fixed the Dynamic Island window handoff when returning Home during picture-in-picture entry. The music spectrum follows its current capture settings, and Wi-Fi and Bluetooth lists group aliases by address.
- Fixed status bar network sampling at zero counters and display rebinding during cleanup.

### Engineering notes

- The two repositories publish the same official APK under the new release naming scheme. Android upgrades continue to use an increasing version code and the original signer.
