# CustoMIUIzer A14 — Changelog

English | [简体中文](CHANGELOG.md)

## Unreleased

## r2612.1 — 2026-12-02

versionCode 317. Changes since r14.27.13:

### User changes

- Adjusting volume manually cancels a pending per-app volume restore. Switching audio outputs discards stale readings.
- Fixed the Dynamic Island window handoff when returning Home during picture-in-picture entry. The music spectrum follows its current capture settings, and Wi-Fi and Bluetooth lists group aliases by address.
- Fixed status bar network sampling at zero counters and display rebinding during cleanup.

### Engineering notes

- Release names now use the release month and a monthly sequence. Android upgrades continue to use an increasing version code and the original signer.
- Develop and Release share their R8 and resource shrinking configuration. Gradle can restore generated settings files from the build cache.

## r14.27.13 — 2026-12-01

versionCode 316. Changes since r14.27.11-313:

### Release summary

- The dual-row status bar restores notification icons on cutout screens and battery readings when the view reattaches. Detailed network speed now accounts for delayed updates and network switches.
- Lowering notification shade blur preserves the Control Center theme's native opacity. Enter 0 for a transparent side volume bar, then restart System UI to apply the setting.
- Restarting system components from settings no longer hangs on large command output. Appearance settings also handle invalid animation scale readings.

### User changes

- Adjusting notification shade blur now preserves Control Center theme opacity and panel transitions.
- Fixed missing notification icons in the dual-row cutout layout and stale or empty battery readings after status-bar views reattach.
- The side-volume blur setting labels its default “Follow system”. Enter 0 to select a transparent background.
- Fixed spikes in the detailed status-bar network speed after delayed updates or changes to the measured interfaces or traffic counters.
- Fixed a hang when restarting the launcher, System UI, or Security Center from settings if the root tool produced a large volume of diagnostics. Failure messages now name the affected action.
- Appearance settings show 1× for a non-finite system animation scale. All three scales can still be adjusted independently.

### Engineering notes

- Battery views reuse the latest reading when they reattach. Network speed samples use elapsed time for comparable counters and establish a new baseline when the source changes.
- The app icon loader owns its cache. Partial source hazard scans preserve the scope of the full review baseline.
- Updated the Android SDK, Compose and Python build tools. The runtime target remains HyperOS 1 on Android 14.
- Fast CI reports JVM test and Android lint counts in the job summary and keeps additional compiler diagnostics in expandable log groups. Develop and signed candidate artifacts use the repository’s 14-day retention limit.
- Release verification reads the V2 certificate report from Build Tools 37 and checks that the sole signer uses the same certificate as previous releases.

## r14.27.11-313 — 2026-11-28

versionCode 313. Changes since r14.27.11:

### User changes

- Corrective release. Fixed distorted backgrounds and excessive vertical offsets on themed text toasts.

### Engineering notes

- Preserve the themed nine-patch on layout and use the ordinary toast offset for the current configuration.

## r14.27.11 — 2026-11-28

versionCode 312. Changes since r14.27.10:

### Release summary

- **Text toasts**. Use the current system theme's background and text colors.
- **Side volume bar**. Adjust the collapsed background blur separately. Set it to 0% for transparency or 100% for the native material.
- **App picker**. Filter for system or third-party apps below the search field.
- **Notification shade media**. Remove the experimental iOS-style media card and return to the system card.

Restart System UI after changing the toast or side volume bar settings.

### User changes

- Enable **Standard toasts follow the system theme** in Toast settings to apply the current theme's background and text colors to text toasts that use system blur.
- Set a separate background blur level for the collapsed side volume bar in Volume panel settings. At 0%, the slider and shortcut backgrounds are transparent. Default and 100% use the native material.
- Filter the app picker by All, System apps or Third-party apps and search by name at the same time. Selecting an app keeps the filter and scroll position.
- The experimental iOS-style media card in the notification shade has been retired. The obsolete switch is cleared on upgrade, and media playback continues through the system card.

### Engineering notes

- Toast material changes preserve the native presentation queue. Side volume blur controls the local background of the collapsed panel independently.
- App filtering uses Android package flags, so updated system apps still count as system apps. The retired media card preference is filtered on upgrade and backup restore.
- Update Gradle, Android Gradle Plugin, DexKit, and Robolectric to their latest patch releases.
- The toast and volume plugin call paths were checked on A14 samples and covered by targeted regressions. Foreground UI was checked in a local trial. Theme changes and volume panel transitions are tracked in the [refinement roadmap](docs/maintenance/A14_REFINEMENT_ROADMAP.md#待实机验收).

## r14.27.10 — 2026-11-18

versionCode 311. Changes since r14.27.9:

### Release summary

- **Control Center**. Fix swapped pull-down gestures and refine custom tile columns and panel layout in portrait and landscape.
- **Status bar**. Dual-row signal indicators refresh the second SIM independently. Network speed follows the system refresh and reset.
- **Volume and brightness**. Percentages follow native slider progress, and the extended Do Not Disturb timer uses the system control.
- **Home screen**. Refine icon titles, folder layout and double-tap handling in the native launcher.

Restart Launcher and System UI after upgrading.

### User changes

- With notification shade and Control Center gestures swapped, the notification shade can continue a pull-down when Control Center declines it.
- Custom Control Center tile columns adapt to portrait and landscape. If the tile layout hook is unavailable, the system panel layout and column count are retained. The edit entry and security notice can still be hidden independently.
- The Control Center carrier text follows system visibility. Step counts start refreshing when the header attaches, move as it expands and follow the system privacy indicator's visibility rules.
- Dual-row indicators update the second SIM when the primary SIM state is unchanged and restore the single-SIM display after switching back. Detailed network speed uses the system refresh and reset, and battery styles use the system battery state.
- Volume and brightness percentages use native slider progress. Extended timer intervals and labels line up with the native slider in portrait and landscape.
- Refine the native entry points for home-screen icon title size, folder width and double-tap gestures on the verified MiuiHome and POCO Launcher versions.

### Engineering notes

- Control Center tile layout hooks install as a group and bind spans per panel instance. Step-count observers are released when the last view detaches. Build and test dependencies were updated.
- Device verification of layouts, SIMs, theme changes and host performance is pending. See the [refinement roadmap](docs/maintenance/A14_REFINEMENT_ROADMAP.md) for checked ROMs and remaining scenarios.

## r14.27.9 — 2026-11-16

versionCode 310. A stable milestone for HyperOS 1 / Android 14.

### Release summary

- **Home and navigation**. DECK, Dock and the iOS gesture indicator integrate with native windows and gestures.
- **System experience**. Dynamic Island brings activities and alerts together, with optional styles for the status bar, notification-shade media and volume.
- **Automation and settings**. Configure rules for location, Wi-Fi, VPN and app behavior. Existing preferences and backups remain usable.

Restart Launcher and System UI after upgrading.

### User changes

- DECK keeps native scrolling, task dismissal and quick switching. Card size and window animation are adjustable. Landscape openings use native window coordinates, and Dock blur is restored on return to Home.
- The iOS gesture indicator follows native visibility and color. Keep the system handle visible with full-screen gestures and restart Launcher and System UI after changing the setting.
- Dynamic Island offers adjustable absorption width and leaves room for native landscape alarm and timer windows. Check mode, app lists and the return toggle if notifications or return animations stop working.
- The status bar offers Duo, iOS battery and five-dot cellular styles. The notification-shade media card uses native media sessions and playback controls.
- Use a narrow default with side volume, or adjust center volume placement and expand it to access native mute and Do Not Disturb. Both styles use native volume and routing. Show percentage in an overlay, Toast or Dynamic Island.
- Configure location automation under Apps and Tools and reboot Android after first enabling it. The allow list can enable location for a matching app. With auto-close enabled, removing the last matching card can turn off module-enabled location. The block list can turn location off when a matching app enters the foreground. Both support a 0–30 second delay.
- Settings categories and search paths are aligned. Existing preferences and backups remain usable, and an update with the same signature preserves app data.

### Engineering notes

- Consolidated Hook installation and fallback, preference publication and window material ownership. Delayed location shutoff retains its originating task and checks current tasks and persisted ownership before acting.
- The official APK source and signature are bound to the release tag. Device, animation and performance coverage are tracked in the [refinement roadmap](docs/maintenance/A14_REFINEMENT_ROADMAP.md#待实机验收).
