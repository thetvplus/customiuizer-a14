# CustoMIUIzer A14 — Changelog

English | [简体中文](CHANGELOG.md)

## Unreleased

## r2612.10 — 2026-12-25

versionCode 709. Changes since r2612.9:

### Release summary

- iOS Deck now stays stacked when a floating window opens. Cards use the correct positions after rotation and need fewer layout passes as they settle.
- Turning off screenshot customization restores system defaults for new screenshots. Custom quality applies only to the screenshot being saved.
- The music visualizer stops requesting frames sooner when idle. The hidden apps page requests the list again if the launcher has yet to respond when the page is recreated.

### User changes

- Fixed iOS Deck losing its stacked layout when a floating window was open.
- Fixed an issue where rotating the screen while entering iOS Deck could interrupt the gesture or reuse card positions from the previous orientation.
- Reduced repeated scroll calculations and header layout work as Deck cards settle.
- Simplified app selection for the clock and calendar. The hidden apps page requests the list again if the view is recreated before the launcher replies.
- Turning off screenshot customization restores the system format, quality and folder for subsequent saves. The quality slider now works with the default JPEG selection. Changing formats preserves extension-like text inside file names.
- The music visualizer stops requesting frames once the bars reach their targets. Reapplying the same color interval preserves the current timer.

### Engineering notes

- Deck follows the launcher's active layout and the task list supplied during the gesture. It hands off animations as orientation and window state change. Split-screen and grouped tasks keep their native layout.
- Screenshot hooks now target specific method signatures. The quality override applies only when the native saver synchronously compresses the same bitmap. References are released even if saving fails.
- Updated AndroidX Core to 1.20.0 and Lifecycle to 2.11.1. Platform and module API requirements stay the same.

## r2612.9 — 2026-12-22

versionCode 708. Changes since r2612.8:

### Release summary

- If System update stopped opening after you disabled services in an earlier version, use “Restore update service defaults” to review restrictions and confirm the reset. It works without a saved record and keeps Updater data.
- Choose which system and third-party apps open web links in your default browser. Search by app or package name. Xiaomi quick cards can also turn NFC on temporarily. Both options are off by default. Restart the device after first enabling them.
- Fixed floating windows opened from notifications and tiles, and multi-window controls in Recents. Turning off orientation lock or removing its tile returns rotation control to the system.

### User changes

- Under Apps & tools, enable opening external links in the default browser and select the source apps. Filter by system or third-party apps. Existing selections are preserved. Standard web requests and some in-app web screens are supported. Pages loaded directly within the current screen stay in the app.
- Xiaomi quick cards can now turn NFC on temporarily. The module only turns off NFC it enabled and leaves your default wallet unchanged. Both features are off by default and require a device restart after first enabling.
- “Restore update service defaults” lets you review services even when the switch is off or the original record is missing. Confirming the reset also removes changes other tools made to the listed services. Clearing the reminder removes only the version shown in Settings. The option to erase Updater data has been removed.
- When turning off restrictions on Daemon cloud sync and uploads, Security marketing or virus scans, you can confirm a reset of disabled components in that group if the original record is unavailable. Valid records still restore the saved states.
- Fixed notification swipe-down rules on devices with fixed-size app lists. Turning the switch off restores the system’s own rules.
- Multi-window now updates the split-screen and floating window buttons as the Recents menu opens on Xiaomi and POCO launchers. App sharing lists no longer override long-press tile settings. Turning off the tile option discards pending requests.
- Disabling orientation lock stops the tile’s saved choice from affecting rotation. Removing the tile clears that choice. Apps that request a specific orientation keep it.

### Engineering notes

- Reused system activity launches and card screen lifecycle events with caller and target checks. Only the web address goes to the default browser. NFC state monitoring lasts only for the automatic activation.
- Removed unnecessary Dock animation listeners and ignored queued blur policy updates while hidden. The shared overscroll hooks preserve native initialization exceptions.
- Checked rotation, Recents and floating window interfaces across five Android 14 ROMs. Added regression coverage for component recovery, switch deactivation and native failures. Static checks do not measure transitions or power use on a device.

## r2612.8 — 2026-12-20

versionCode 707. Changes since r2612.7:

### Release summary

- Added “Always show battery percentage” under System → Control Center. It is off by default. Restart System UI after enabling it. The status bar and lock screen keep their own settings.
- Fixed maintenance switches getting stuck after system app upgrades. Restores preserve later manual changes. “Open system update” checks the daily job service first.
- Fixed VPN reconnections after manual disconnects, Wi-Fi rules disconnecting a new session, and stale location rules changing location settings.
- Fixed battery exemptions being lost after sleep and audio capture continuing after the visualizer was turned off. Reboot after upgrading.

### User changes

- The new Control Center can display the battery percentage beside the icon independently. Restart System UI after changing this option. Duo uses its own battery settings.
- Restoring Updater services and other components preserves later manual changes. If services are already restored, the module verifies them and clears the local records. Failed saves can be retried. “Open system update” warns if the daily job service is unavailable.
- After System apps updater, Daemon or Security is upgraded, confirm a restore once the system, user, signer and original targets have been verified. If only the System apps updater entry was hidden, it can be unhidden even if the app is gone.
- Changing VPN targets after a manual disconnect no longer reconnects immediately. Wi-Fi rules release the old connection when switching targets and preserve a manually reconnected system VPN when turned off.
- Returning to Wi-Fi automatic settings rechecks newly granted permissions on the same network. Ringer and rotation notifications no longer trigger VPN connections. Changes to the location list, mode or switches invalidate pending actions.
- Fixed battery optimization exemptions being lost after sleep. Combining restriction controls with “Clear all data” preserves system app identity. Security keeps Wi-Fi rules on reload and PowerKeeper retains its original app groups. Restart the device after changing restriction or battery exemption persistence settings.
- Turning off the visualizer stops audio capture. The spectrum uses the actual sample rate. Silence no longer restarts rendering and hidden views skip artwork and wallpaper reads.
- Updated the WeChat donation code in About and the project documentation.

### Engineering notes

- Verified battery style callbacks in four HyperOS 1 ROMs with DexSQL. Both Control Center and its closing animation use the native percentage without polling. Animation and power impact still need device checks.
- Daemon restart checks use the correct Android user. Settings pages avoid duplicate manifest reads and unrelated package queries. VPN rules check session identity before disconnecting.
- Updated Gradle Actions to 6.5.0 for CI and signing.

## r2612.7 — 2026-12-18

versionCode 706. Changes since r2612.6:

### Release summary

- Added an option to replace “Manage space” with the system's “Clear all data” confirmation. Enable it under App management and restart Security. Enabling it does not delete data.
- Fixed a problem restoring Xiaomi updater services. Reboot after upgrading, then select “Open system update” to check the services. If the original record is missing, review the list before confirming a reset.
- Hold Power again to turn off Quick flashlight without changing raise-to-wake settings. Double-pressing Volume Down for the flashlight leaves the camera key unchanged.
- Reduced redundant battery and temperature polling. Fixed readings that failed to resume, missing lock screen icons and incorrect second-row network speed tint.

### User changes

- Added an optional switch under App management to replace “Manage space” with “Clear all data”. Restart Security after changing the switch. App info and Storage then use the system confirmation for eligible apps. Turning the switch on does not delete data. Clearing the cache remains a separate action. See [#169](https://github.com/thetvplus/customiuizer-a14/issues/169).
- Fixed a case where “Disable Xiaomi updater services” stayed on after the original states were lost. Reboot after upgrading the module, then turn off the switch or tap “Open system update”. A valid record restores each service to its previous state. If the record is unavailable, you can review the disabled services and reset them to system defaults. This can undo restrictions set by other tools. Updater data is preserved.
- A warning now explains that Updater may crash while its services are disabled. After restoring them, check for updates in Updater. There is no need to clear the reminder or reset the app.
- Hold Power again to turn off Quick flashlight. Waking the screen or disabling the feature only turns off a light started this way. Your raise-to-wake setting stays intact. Double-pressing Volume Down for the flashlight leaves the camera key unchanged.
- Status bar sensors now follow the attached icons, settings and screen state. Re-enabling a reading restores updates, and turning it off preserves the second-row network speed tint. When you only display battery temperature, voltage or both, polling stops if system broadcasts supply the requested values.
- Fixed icons moved to the left disappearing from the lock screen when the status bar was rebuilt.

### Engineering notes

- Traced job scheduling at startup and the system service lookup. Recovery checks the current user, system package identity, declared services and disabled states before writing, then verifies the result before removing the record.
- Updater recovery rejects states that apply only to entire packages. The new clear-data option is confined to App info and Storage, preserving Security's system app and device policy checks.
- Skip switching to the previous app when Android cannot identify the foreground task. Updated AndroidX Activity Compose to 1.13.1.
- Checked key dispatch, flashlight control and battery broadcasts in four HyperOS 1 ROMs. Removed the CPU wake lock that Quick flashlight could hold for ten minutes. Battery life impact still needs device measurements.

## r2612.6 — 2026-12-17

versionCode 705. Changes since r2612.5:

### Release summary

- Added “Remove extra wallpaper dimming” for still wallpapers on the Home and Lock screens. Include Xiaomi Wallpaper in the module scope and reboot after enabling the option.
- Fixed the portrait status bar appearing beside landscape iOS Deck cards. The bar returns when you leave Recents or rotate back to portrait.
- Auto VPN can retry a failed connection when you return to an app. Manual disconnections still pause automation.
- Fixed backups failing to restore immediately after an overwrite. Only CUI2 backups from A14 are supported.
- Fixed options that could keep affecting wallpaper zoom, blur, brightness and app choosers after being turned off.

### User changes

- iOS Deck temporarily hides the status bar only when landscape cards appear inside a portrait window. A bar that was already hidden stays hidden. Card layout and gestures are unchanged.
- Saving a shorter backup over an existing file now removes leftover bytes. Complete CUI2 backups still work. Imports of upstream Java serialization files have been removed. A separate warning now identifies launcher icon failures after a successful restore.
- Fixed wallpaper zoom staying disabled on unlock after turning off the launcher option. POCO Launcher now supports wallpaper zoom controls too. Restart your phone after first enabling the launcher option. For the Recents option alone, restart the launcher.
- Added “Remove extra wallpaper dimming” in Launcher settings. Enable it and restart your phone to preserve highlights in still wallpapers on the Home and Lock screens. The system’s dark mode dimming setting still applies.
- Fixed “Disable window-level blur” sometimes failing to apply at startup or staying active after a change in Developer options. Turning the switch off lets the system recalculate blur using its current settings and device state.
- Fixed background blur reverting to the system level when switching between the notification shade and Control center. Choose 0% to remove blur or Default to restore the system level on the next draw. Notification pop-ups keep their own blur.
- Resetting wallpaper zoom restores the system scale on the next zoom. Reopening Dark mode after toggling the user app controls refreshes the list and preserves your per-app choices.
- Fixed screen-off animation timing and the percentage of the timeout spent dimmed. Selecting the default restores system timing on the next animation or timeout calculation.
- Brightness limits now apply only to automatic suggestions. Manual brightness, doze and thermal limits stay under system control. Turning the feature off also restores native response times. The separate reset option waits for the screen to turn off.
- Hiding the charging animation preserves unplug and sleep cleanup. Choosing the default duration restores the timeout the system selects for each charging session.
- Turning off either menu filter restores the system results the next time you open that menu. Explicit app targets and work profile queries are left alone.
- The Dual Apps chooser now supports the main Xiaomi Security Core process (`com.miui.securitycore`). Enable this scope in your framework to use it. The chooser keeps the remaining option available for confirmation and never automatically opens the clone if both copies are hidden.
- Cancelling the file type dialog in Open with no longer adds the app to the hidden list.
- After the initial restart, editing per-app rotation or brightness lists or disabling a rule refreshes the current window. Turning off the rotation allowlist lets Android read the foreground app’s requested orientation again.
- When an app requests its own brightness, a per-app level or cap now respects manual brightness adjustments that HyperOS remembers for the task.
- The brightness editor and Android now use the same list of up to 256 apps. When all slots are full, saving a new level replaces one entry for an app outside the current list.
- Switching audio outputs during a player handoff preserves the new output’s volume. Disabling volume memory or removing the app from its list cancels pending restores.
- If Auto VPN cannot read the connection state, the client rejects a start, or the request times out, switching back to the same trigger app retries the connection. A manual disconnect still pauses automation until you remove all trigger apps from Recents and reopen one.
- A temporary failure to read VPN state preserves the existing connection and disconnection deadlines. Client mode keeps working if the system VPN profile store is unavailable.
- When Android reports an IKEv2 failure, Auto VPN releases its own failed session. Return to a trigger app to retry. Changing targets after a manual disconnect keeps automation paused.
- After you disable Auto VPN, a different session, a protected VPN or turning off automatic disconnection cancels pending cleanup. Wi-Fi rules leave pre-existing failed sessions alone on both entry and exit.
- Wi-Fi rules recognize manual VPN disconnections and switches on the same network. If the first state check fails, a VPN notification alone cannot trigger a reconnect.
- Auto Location counts time already elapsed when you change a pending delay. Leaving a blocklisted app or disabling automation cancels a pending location shutdown.
- The Launcher page now groups Compatibility & fixes under a heading with consistent spacing. Turning off the animation or app info fix restores normal launcher handling. The launcher also handles the click if both app info screens fail to open.
- Disable analytics now follows its displayed default on Xiaomi Launcher. Restart the launcher after changing it. POCO Launcher users can opt into the animation and app info fixes independently.

### Engineering notes

- Added DexSQL queries for foreground transitions, task removal, VPN sessions, location settings, network callbacks and launcher call sites. Auto VPN releases its runtime listener once there are no tasks or sessions to manage.
- Aligned the Kotlin language and API levels with 2.5. Updated Gradle to 9.9.4, Python to 3.15.3 and PyYAML to 6.0.5. Fixed Windows tests dropping empty Git environment variables during cleanup.
- Updated Fragment and Fragment KTX to 1.9.2 for fixes to crashes and lingering views after interrupted predictive back transitions.

## r2612.5 — 2026-12-15

versionCode 704. Changes since r2612.4:

### Release summary

- Clearing the HyperOS update reminder now keeps Updater data. Reboot after upgrading the module. To check for updates again, turn off “Disable Xiaomi updater services” and tap “Open system update”.
- Fixed switches that could keep affecting lock screen tiles, permission prompts and Settings after being turned off.

### User changes

- “Clear HyperOS update reminder” now clears only the version shown in Settings by default. “Reset Updater” requires separate confirmation. Previously erased data cannot be recovered.
- Turning off “Disable Xiaomi updater services” restores each service to its original state. Tap “Open system update” to check for updates in the system app.
- Component recovery records stay on the device through settings imports and resets. You can retry a failed restore.
- Once the host receives the change, disabling lock screen tile protection stops interception and cancels pending panel reopens. Permission prompt suppression, Settings entry hiding and Wi-Fi password display also stop handling new requests when disabled.

### Engineering notes

- Apply component changes in one system batch and verify the results. Register the lock screen tile listener before reading preferences to catch changes during startup.
- Validate both sides of DexSQL comparisons and cache origins. Verify dependency checksums for DexKit, cxx and FlatBuffers.

## r2612.4 — 2026-12-09

versionCode 703. Changes since r2612.3:

### Release summary

- Added Arabic with a right-to-left layout. Choose العربية under Settings → Interface language, save, and reopen the app to apply it.
- The left-side status bar group now checks icons added by System UI later and displays only the icons configured to move left.

### User changes

- The language picker displays Arabic in its native script. Regional Arabic system locales also match the Arabic resources.
- Arabic page transitions follow the right-to-left layout. Exact-value settings accept Arabic-Indic digits and the Arabic decimal separator.
- If the left-side icon group fails to register, the module removes its view to avoid leaving an empty container.

### Engineering notes

- Updated the Kotlin Gradle plugin, standard library and Compose compiler to 2.5.0. Added regression coverage for Arabic resources and dynamically added status bar slots.

## r2612.3 — 2026-12-05

versionCode 702. Changes since r2612.2:

### Release summary

- Fixed a System UI startup crash loop on affected HyperOS devices when Show brightness percentage is enabled.

### User changes

- Control Center reads the brightness range on the first slider drag and continues to show the percentage as you drag.

### Engineering notes

- Added regression coverage for hook installation before System UI resources are ready and aligned the security policy and issue links.

## r2612.2 — 2026-12-04

versionCode 701. Changes since r2612.1:

### Release summary

- Reworked the dual-row status bar. Set the row heights and gap separately, and choose a row for the clock, notifications, battery readings and network speed. Restart System UI after switching between single and dual rows.
- Choose System, Duo, iOS or Custom under System → Status bar → Battery icon style. Battery readings shrink to fit narrow lanes while leaving room for a notification icon in the same lane.
- System → Screen adds Smallest width and a system contrast entry. The network speed page can toggle the native indicator and keeps your detailed formatting settings when it is off.
- Enable weather in the notification shade independently. Control Center can show the actual state after toggling a tile. Fixed a theme-font reset after changing the lock screen wallpaper from some third-party apps.
- Install over your existing version to keep your settings. If Dynamic Island fails to appear or return, check its mode, app lists and return settings, then restart the affected processes.

### User changes

- Single and dual rows save their heights and vertical offsets separately. Single-row mode defaults to the ROM height. Dual-row size controls preview changes to the total height, rows and gap together. Apps and the launcher use the same top boundary.
- The upper row retains the native cutout space, and the lower row has an independent left/right width split. Battery and temperature readings use one line in dual-row mode and return to their regular text size when the reading gets shorter.
- The iOS battery style aligns the actual digit shapes and follows the native light and dark tint and battery display mode. The five-dot signal style supports scaling and vertical adjustment.
- Battery and CPU temperatures can display independently when one source is unavailable. With charging-only battery readings and no other temperature display, polling stops when charging ends and resumes when charging starts.
- Clock appearance changes keep the system time format. Seconds and leading-zero options follow the current system hour format. Weather can refresh when enabled only in the notification shade.
- Detailed network speed uses separate default text sizes for single-line and stacked layouts. Turning off the system indicator preserves its formatting for the next time you enable it.
- Adjust or reset Smallest width from the Display settings. The same page can open the native contrast panel on ROMs that provide it.
- Regrouped settings cards and search entries for the screen, status bar, share menu, Open with, location automation and Dynamic Island feedback. Existing settings still apply.
- DECK aligns surrounding cards to the opening window and reuses that alignment within the same frame.

### Engineering notes

- Battery and temperature share a sample and one main-thread update. The first weather refresh can use the minute tick and waits for the screen to turn back on after sleep. The settings home page enumerates installed packages only when there are saved app selections to check.
- DECK checks the gesture event type first. Position-only Toasts skip copying the icon. Updated the Compose BOM and the jose4j constraint for Host tests.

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
