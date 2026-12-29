# CustoMIUIzer A14 — Changelog

English | [简体中文](CHANGELOG.md)

## Unreleased

- Automatic VPN can now exclude selected networks or run only on them. Choose specific Wi-Fi networks, all Wi-Fi, or mobile data. When you leave an allowed network, automatic disconnection closes only a connection the module has already identified as its own. New connections of uncertain origin during a network change are preserved. Automatic connection resumes on an allowed network if a trigger app is still in Recents.

## r2612 — 2026-12-27

versionCode 710. Monthly release r2612.

### Release summary

- Choose the new Vintage theme or Arabic interface. Updating in place keeps your settings. Restore supports A14 CUI2 backups only.
- iOS Deck stays stacked with a floating window and discards stale card positions on rotation. Improved multi-window controls, launcher gestures and Dock behavior.
- Adjust status bar rows, spacing and contents independently. Control Center can show its own battery percentage. Fixed a SystemUI crash when showing brightness percentages on some devices.
- If System Update fails to open, inspect the updater services and restore their defaults without an old record or loss of updater data.
- Open links from selected apps in the default browser, enable NFC for Xiaomi card use, reach the system clear-data prompt directly or remove static wallpaper dimming.
- Automatic VPN retries failed connections and respects manual disconnects. Improved per-app volume restoration and fixed screenshot, location and audio capture rules that could outlive their switches. Restart the device after upgrading.

### User changes

- Select Default or Vintage under About → Theme → Interface style independently of light or dark mode. Improved back gestures, dialogs, slider previews and search groups. Updated the donation code. Arabic supports right-to-left transitions and localized numbers.
- Overwriting a backup with a shorter file no longer prevents immediate restore. Import accepts complete CUI2 files only. Local maintenance records survive import and settings resets. Authorize Tasker again on a new device.
- Floating windows no longer flatten the Deck. Cards align with the current window during rotation and launch, with fewer layout passes when settling. Only a landscape Deck in a portrait window temporarily hides the status bar. Leaving recents or returning to portrait restores it. Blur stays within the recents window.
- Fixed notification and tile shortcuts to floating windows and reloading the hidden apps list. Xiaomi and POCO launchers refresh split-screen and floating controls. Turning off orientation lock or removing its tile releases the restriction. Disabled launcher fixes return control to the system.
- Remove static home and lock wallpaper dimming under Launcher → Layout and animations → Animations and wallpaper. Dark mode dimming still applies. Enable the Xiaomi Wallpaper scope and reboot. Zoom settings support POCO Launcher and restore native animations at default.
- Single and dual rows save separate heights and offsets. Adjust spacing, lower-row width and item placement, then restart SystemUI after switching row count. Choose system, Duo, iOS or custom battery styles. Fixed missing left-side icons on the lock screen, network speed sampling and tinting. Weather can appear in the notification shade alone.
- The new Control Center can show the battery percentage independently after restarting SystemUI. Duo retains its own setting. Brightness limits load on first drag. Battery and temperature readings follow display and charging state and remain independent when one is unavailable.
- Call rules respect their switch and avoid reopening an existing call screen. Fixed stale custom tiles after recreation or failed initialization. Turning off lock-screen tile, permission prompt, settings entry and Wi-Fi password overrides restores native behavior.
- After upgrading and rebooting, turn off Disable Xiaomi system update services and open System Update. If restrictions remain, review and confirm Restore update service defaults. This also clears overrides by other tools on the listed services. Clearing the reminder removes only the version notice.
- Maintenance switches restore recorded states while preserving components enabled later. App identity is rechecked after upgrades. Missing Daemon or Security records allow a confirmed reset of disabled components in that group.
- Under Apps and tools → App management, optionally replace Manage space with Clear all data. Restart Security to apply. Enabling it deletes nothing and the system still asks for confirmation. Fixed battery optimization exceptions lost after sleep. Reboot after changing persistence or full restriction.
- Under Apps and tools, route web requests from selected apps to the default browser. Inline navigation is left alone. Xiaomi card use can turn on NFC and only turn it back off if it enabled it. The default wallet stays unchanged. Both features are off by default. Reboot after first enabling them.
- Share and Open with filters release the next menu when disabled. Canceling file type selection no longer hides an app. Dual app selection requires the Xiaomi Security Core scope and never auto-opens a clone when both choices are hidden.
- Return to a trigger app to retry after a VPN startup error, timeout or IKEv2 failure. A manual disconnect pauses automation even if the target changes. Remove all trigger apps from recents and reopen one to resume. Wi-Fi rules preserve connections taken over manually.
- Wi-Fi rules recheck permission on return. Changing location rules or switching automation off cancels obsolete actions. Delay edits count elapsed time.
- Manual volume changes, output switches and list removal cancel stale restores. Disabling visualization stops capture and idle spectra stop requesting frames. Fixed a window conflict between Dynamic Island and picture-in-picture. If the island or return action is missing, check the mode, app lists and return switch, then restart affected processes.
- Disabling screenshot customization restores the system format, quality and directory. Long-press Power again to turn off the quick flashlight. Raise to wake and camera shortcuts are preserved.
- System → Display provides minimum width and the contrast panel where supported. Per-app brightness and rotation rules refresh the current window and respect manual brightness and thermal limits. Default blur, screen-off and charging animations follow the system.

### Engineering notes

- Cross-checked launcher, SystemUI, volume plugin and service interfaces across six HyperOS 1 samples. Hooks follow host lifecycles, avoiding duplicate Deck lookups, argument copies and unnecessary Dock animation listeners. Split and grouped tasks retain native layout.
- Screenshot quality applies only while the native save path compresses the same bitmap. NFC and VPN listeners follow the card page and session lifetimes. Battery and temperature share samples. Weather updates reuse minute broadcasts.
- Maintenance checks user, package identity and component declarations, distinguishes package and component states and reads back batch writes. Data removal respects device policy.
- Java and Kotlin now target JVM 27. Updated AndroidX, Kotlin, Gradle and Python tooling and verified lint and test results. DexSQL validates sources and reuses indexes. Monthly releases retire old listings only after both repositories verify the build, retaining the signing identity and increasing version codes.
