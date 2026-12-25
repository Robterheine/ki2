# Ki2 (Karoo 3 Community Fork)

Ki2 is an extension for Hammerhead Karoo cycling computers. It is a companion app for electronic shifting groupsets produced by a Japanese company.

This repository (`Robterheine/ki2`) is a GPL-3.0 fork of [valterc/ki2](https://github.com/valterc/ki2) focused on Hammerhead Karoo 3 ergonomics, extra Di2 hood-switch integrations (media controls, Rain Lock, direct ANT+ Bike Lights, and Karoo extension bridging), and comprehensive reliability and security hardening.

[![Validate workflow](https://github.com/Robterheine/ki2/actions/workflows/android-validate.yml/badge.svg?branch=main)](https://github.com/Robterheine/ki2/actions/workflows/android-validate.yml) [![Latest Release](https://img.shields.io/github/v/release/Robterheine/ki2?label=Latest%20Release)](https://github.com/Robterheine/ki2/releases/latest/)

## What's Changed & Improved vs. Original `valterc/ki2`

Compared to the upstream [valterc/ki2](https://github.com/valterc/ki2) repository, this fork includes all upstream shifting and wireless switch telemetry features (synced through `17.0-preview.1` / `#388`, `#392`, `#394`) plus the following additions and improvements:

### 1. Native Karoo 3 Dark UI & Ergonomics
- **Karoo 3 Carbon Dark Theme**: Redesigned activities, fragments, cards, dialogs, switches, and pill-style edge tabs using a high-contrast dark surface palette aligned with the native Karoo 3 interface and `IBM Plex Sans` / `IBM Plex Sans Condensed` typography.
- **Glove-Friendly Touch Targets**: Standardized 56dp row/action targets across device management, settings, and dialogs, refined dark-theme battery color thresholds, and fixed the Update banner button height so it renders cleanly at 480×800 without clipping.
- **Full Localization Parity**: All new features, alerts, and settings are translated in **English, Spanish, and Portuguese**.

### 2. Di2 Media Controls (Bluetooth HID Smartphone Remote + Local Fallback)
- **Control Music & Podcasts from the Hoods**: Map any Di2 switch gesture (single press, double press, hold) to **Play/Pause**, **Next Track**, **Previous Track**, **Volume Up**, or **Volume Down**.
- **Bluetooth HID Phone Remote**: Emulates a standard Bluetooth HID Consumer Control remote (`SUBCLASS2_REMOTE_CONTROL` with 5 media keys only — cannot inject typed text) to control a paired smartphone directly from the Karoo, with silent local Karoo volume fallback when no Bluetooth phone is connected.
- **Target Phone Selection & Safety**: Choose a specific paired phone or **Auto** (round-robin across bonded phones/computers, ignoring BLE-only sensors) under `Settings` > `Switches`; flushes key-up (`0x00`) on stop with 3× retry on failed key release and spaces repeated presses by 70 ms to prevent stuck volume keys. Includes a direct App Settings link if `BLUETOOTH_CONNECT` permission is permanently denied.

### 3. Rain Lock (Touchscreen Lockout Shield)
- **Block Accidental Rain Touches**: Toggle a full-screen transparent touch shield from a Di2 hood switch or Karoo Control Center (`BonusAction`) so water droplets cannot trigger accidental swipes or screen taps.
- **Multitouch-Safe Unlock**: Routes all touch pointers (`ACTION_POINTER_DOWN`, active slider pointer tracking, and dp-scaled touch slop) through the overlay root so water resting on the screen cannot prevent tapping the top **Rain Lock** badge (`40dp` top margin, `48dp` target) or dragging the unlock slider.
- **Unified Foreground Lifecycle**: Shares a single reference-counted foreground notification (`PROPERTY_SPECIAL_USE_FGS_SUBTYPE`) with the shifting overlay so unlocking Rain Lock cleanly removes the notification and exits foreground mode.

> [!IMPORTANT]
> **How to unlock Rain Lock (including without touch):**
>
> - Press your configured Di2 hood switch assigned to **Rain Lock**, or
> - Toggle **Rain Lock** in Karoo Control Center / BonusActions, or
> - Tap the **Rain Lock** badge at the top of the screen and drag the unlock slider (multitouch-safe even when water droplets sit on the display), or
> - End the ride (Rain Lock automatically unlocks when the ride returns to Idle).

### 4. Direct ANT+ Bike Light Control & Karoo Extension Bridge
- **Direct ANT+ Bike Light Pairing & Commands**: Pair ANT+ Bike Light sensors directly in Ki2 and map Di2 hood buttons to **Toggle**, **Steady High**, **Steady Low**, **Flash**, **Cycle Mode**, and **Off**.
- **Synchronized Multi-Light Group Toggle**: Pressing **Toggle** with multiple connected lights (e.g., front + rear) turns all lights **Off** if any light is currently on, or turns all **On** (`TURN_ON`) if all are off — avoiding out-of-phase front/rear flipping.
- **Safe Coexistence with Karoo Light Networks**: Stops sending unsolicited passive Page 33 Connect packets; holds early button presses until the first Page 1 status page arrives; targets the light's existing network index without renumbering it; and ignores secondary sub-light status pages.
- **Confirmed Light-Status Alerts**: Waits up to 2.5 s for an echoed Page 1 sequence confirmation from the light(s) before showing the confirmed mode alert, and clearly notifies when a command is unconfirmed or only partially confirmed across multiple lights.
- **Karoo Extension & `LightONKaroo` Bridge**: Map Di2 hood buttons to installed `karoo-ext` BonusActions or allowlisted `LightONKaroo` broadcast actions, backed by cached async extension discovery (exported/enabled verification), idle auto-unbind, and one-shot rebind on disconnect.

### 5. Reliability, ANT+ Transport & Ride-Safety Hardening
- **No Dropped ANT+ Light Commands**: Fixed `TransportHandler` acknowledged-transfer handling so rapid button presses, send exceptions, and radio failures preserve queued commands cleanly; added a 2.5 s in-flight ACK watchdog timeout so stalled transfers never wedge subsequent commands.
- **Shifting-First ANT+ Channel Priority & Recovery**: Connects Di2/shifting channels before ANT+ Bike Lights (with immediate trigger once shifting settles and a 5 s fallback); pressing a light button immediately retries disconnected enabled lights, and closed ANT+ devices probe periodically every 60 s.
- **ANT+ Scanner & Debug Recorder Fixes**: Confined `AntScanner` state to the main looper with targeted callback removal so back-to-back stop/start works reliably; added `AntBikeLightProfileHandler` to `AntDebugRecorder` tags, replaced shared `SimpleDateFormat` with `DateTimeFormatter`, and pinned the recording preference listener.
- **Data Fields, Overlays & Lifecycle Stability**:
  - Eliminated unbounded `RemoteViews` bitmap action accumulation in `RenderedVisualDataType` during long rides.
  - Converted gearing text data fields (`GearsIndex`, `GearsSize`, `GearRatio`, `Front/Rear Gear`, `ShiftingMode`) to cancelled `MutableStateFlow` pipelines so updates cannot arrive out of order.
  - Cleared cached gear state at ride end in `ShiftCountHandler` to prevent phantom shift counts on the next ride.
  - Decoupled overlay views from `Ki2ExtensionContext`, null-guarded overlay window refreshes, fixed `ServiceClient` scan teardown and rebind deduplication, cleared `currentDeviceId` when no devices remain, and standardized `onStart`/`onStop` service binding across device fragments.
  - Made Switch Settings non-intrusive by moving Rain Lock overlay prompts and audio previews to change listeners and sharing one service connection + async extension lookup across all switch rows.
  - Fixed thread-safety races across `ShiftingDevice`, `KarooSensorDeviceTracking`, `AntDeviceConnection`, `AntConnectionManager`, preference stores, and device ViewModels.

### 6. Security, In-App Updater & Build Supply-Chain Hardening
- **IPC & Manifest Lockdown**: Marked `Ki2Service`, `SettingsActivity`, and `ChangeShiftModeReceiver` non-exported; enforced same-UID checks on `IKi2Service` Binder calls and system/Hammerhead caller verification on `onBonusAction()`; replaced spoofable `RIDE_STOP` broadcasts with Karoo `RideState.Idle` and rate-limited reconnect broadcasts; gated mock shifting behind `BuildConfig.DEBUG`; disabled `allowBackup` and removed unused `RECEIVE_BOOT_COMPLETED`.
- **Hardened In-App Updater**: Separated `PackageInstaller` callbacks into a non-exported `UpdateStatusActivity` that verifies the active session ID and resolves confirmation Intents strictly to system activities (stripping URI grant flags); ignored untrusted Intent extras in `UpdateActivity`; restricted `DownloadPackageTask` to HTTPS `github.com/Robterheine/ki2/releases/download/` (with validated `*.githubusercontent.com` redirects), connect/read timeouts, a 50 MB size limit, fixed internal cache filename, and partial-file cleanup; fixed `UpdateStateStore.updateFailed()` persistence and shut down updater ViewModel executors in `onCleared()`.
- **CI, Supply Chain & Automated Tests**: Pinned GitHub Actions to commit SHAs, added verified Gradle wrapper SHA-256 checksum (`distributionSha256Sum`), removed unused JitPack repository, stripped signing/ANT secrets from pull-request validation builds, fixed release workflow tag checkout and shell/XML quoting, and added **22 new JVM JUnit 5 unit tests** covering ANT+ bike-light transport scenarios, multi-light group toggle, updater URL validation, installer verification, and Karoo sensor tracking.

---

## Screenshots

![Ki2 main application](media/image_1.png?raw=true "Ki2 main application")
![Device information](media/image_2.png?raw=true "Device information")
![Device information](media/image_3.png?raw=true "Device information")
![Ki2 settings](media/image_4.png?raw=true "Ki2 settings")
![Ride elements](media/image_5.png?raw=true "Ride elements")
![Overlay](media/overlay.gif?raw=true "Overlay")

## Core Ki2 Features (from upstream [valterc/ki2](https://github.com/valterc/ki2))

- Pair and connect to electronic shifting groupsets
- Integrate shifting information and wireless switch batteries with native Karoo elements (`TYPE_DI2`)
- Control Karoo screens and trigger actions from the shifting buttons
- Change shifting mode
- Overlay shifting information (including wireless switch battery levels) on top of the ride display
- Receive notifications when shifting battery is low
- Audio alerts before upcoming synchro shift, when reaching shifting limits or when shifting into a specific rear gear

> [!NOTE]
> The following features require the Ki2 shifting devices to be added to Karoo as extension sensors:
>
> - Use of native Karoo ride elements
> - Recording of gear shifts to the ride FIT file

## How can I install the app?

1. Download `ki2-release.apk` from the latest [release page](https://github.com/Robterheine/ki2/releases/latest/)
2. [Sideload Ki2 into Karoo](https://support.hammerhead.io/hc/en-us/articles/31576497036827-Companion-App-Sideloading) (For Karoo 2 follow this [video](https://www.youtube.com/watch?v=qp7H_ZPQEJY))
   - Because this fork is signed with its own release key, uninstall any existing upstream `valterc/ki2` APK first before installing this fork for the first time.
3. [Connect to shifting devices from Ki2](https://user-images.githubusercontent.com/1299179/204136334-c8a5a395-c6b5-4d16-a8d5-ff1fa2dd726d.mp4)
   - Open Ki2
   - Press the `+` button
   - Make sure a wireless shifting device (or ANT+ bike light) is nearby and that it is active (perform a shift, press a hood button, or turn on the light)
   - Press the `Add` button in Ki2 to add a device once it is found
4. Configure the shifting device from Karoo (for example: rename the device - optional)
5. Add the Ki2 devices to Karoo (important for all features to work)
   - Open Karoo sensors
   - Press the `+` button to add a new sensor
   - Choose the `Extensions` sensor type (the icon with the puzzle piece)
   - Select all shifting connections that were previously added in Ki2 (no scan for new devices is possible here, you must add the device first in Ki2)
   - Configure gearing information in Karoo sensors
6. Use default Karoo shifting elements or Ki2 elements in your ride profile
7. Customize battery alerts, shifting audio alerts, button controls (media, Rain Lock, ANT+ bike lights, extension actions), overlays and other features from Ki2

> [!NOTE]
> It is important that the gearing configuration is correctly set in Ki2, and that the order of shifting sensors in the Karoo sensors list matches with the order of shifting devices in Ki2. The first shifting device (from the top of the list) that is connected, will be used as the main source for the shifting data.

### Supported Karoo software versions

For best experience please use the latest Karoo software and the [latest Ki2 version](https://github.com/Robterheine/ki2/releases/latest/). Please report any issues if you experience problems after updating your Karoo.

Ki2 requires Karoo version `1.527.2014` or later.

## Battery usage

While the implementation is fairly tidy and optimized, this app will be yet another process running on the Karoo. This means that there is _some_ battery impact. Upstream non-scientific testing:

| Setup                                             |
|---------------------------------------------------|
| Karoo 2 (Early 2021) Software Version: 1.297.1231 |
| Garmin HR                                         |
| Varia Radar + Light                               |
| Built-in GPS                                      |
| Audio alerts on (navigation + radar)              |

| Setup         | Distance | Ride Duration | Avg Temperature | Total Shifts | Battery Usage                                           |
|---------------|----------|---------------|-----------------|--------------|---------------------------------------------------------|
| Karoo 2       | 52.6km   | 2:06:03       | 25C             | 410          | **18%**<br> **8.5% / hour**<br> (Start: 98% - End: 80%) |
| Karoo 2 + Ki2 | 52.6km   | 1:58:21       | 21C             | 368          | **15%**<br> **7.5% / hour**<br> (Start: 97% - End: 82%) |

Tested in the same route in different days. Similar profile in Karoo with the original shifting data elements and then the equivalent ones from Ki2.

Battery gain/loss is marginal and negligible for this particular test given the differences in temperature, ride duration, radar alerts and the number of shifts. It is encouraging that the battery consumption did not _noticeably_ increase.

## Support & Upstream Credit

Ki2 was originally created by Valter C. ([valterc/ki2](https://github.com/valterc/ki2)). If you find Ki2 useful, consider supporting the original author: [Buy me a coffee](https://www.paypal.com/donate/?business=N6PWH859NY7W6&no_recurring=1&item_name=Buy+me+a+coffee&currency_code=EUR).

This fork is maintained on a best-effort basis without guarantees. Please report fork-specific issues on [Robterheine/ki2](https://github.com/Robterheine/ki2/issues), not on the upstream repository.

## FAQ

### Can you add a new feature?

Open an issue on [Robterheine/ki2](https://github.com/Robterheine/ki2/issues) describing your use case, keeping in mind that Karoo extensions and wireless shifting protocols have technical limitations.

### I tried cloning the repo but the build fails on my machine

Yes, this is by design. `app/src/main/res/values/secrets.xml` (containing the ANT+ network key) is not committed to the repository.

### How to configure hood buttons/switches?

Typically _Channel 1_ is used for the left hood button and _Channel 2_ for the right hood button. Set the channels via the manufacturer official shifting app available on smartphones. You can use the device details in Ki2, by pressing on a device name, to verify the channel actions.

### The app disconnects from the shifting unit while riding

Make sure you are using the [latest Ki2 version](https://github.com/Robterheine/ki2/releases/latest/). It could be a signal issue, verify the signal between the wireless unit and Karoo. To do that, tap on the shifting device on the list of devices in Ki2. The signal value is displayed on the top when the shifting unit is connected. Signal values between -30 to -60dBm offer best and stable connectivity while a signal in range of -75 to -90dBm is degraded and can cause connectivity issues. There is nothing that can be done in the app/software to improve the signal. Recommendation is to move or rotate the shifting wireless unit, perhaps moving it a small amount could be enough or in some cases it may require relocating the wireless unit to another location in the bicycle closer to Karoo.

### Gear size (teeth count) or gear ratio unknown or not correct

The gear size (teeth count) is automatically obtained from the shifting unit, when supported. If the shifting unit is misconfigured then the wrong information will be displayed in Ki2. Please use the official mobile application from the shifting unit manufacturer to configure the correct chainring information. This might not be supported in all bicycles or shifting systems. It is also possible to use custom gearing information, open the device details in Ki2 to edit custom gearing. You should also configure the Karoo sensor with the same gearing information - this has to be done manually.

### Preview updates

Ki2 releases use the version format `MAJOR.MINOR`, for example `16.4`. Preview releases add a preview suffix to the version, for example `16.4-preview.1`, and are published as GitHub pre-releases.

Preview versions contain the newest features but may be unstable. By default Ki2 only updates to stable versions. To receive preview versions, enable `Preview updates` in `Ki2` > `Settings` > `Update`. While the setting is enabled, Ki2 always notifies and updates to the latest available version, whether it is a preview version or a stable version.

### It does not work or I have a problem

Please diagnose/troubleshoot the problem from your end first. If you exhausted all troubleshooting steps and still cannot find a solution, please open an issue in [Robterheine/ki2](https://github.com/Robterheine/ki2/issues). Explain what you are trying to achieve, explain the problem in detail and explain what you've tried so far. Keep in mind that there is no official support for this project.

## License and notices

Please review the LICENSE.txt and NOTICES.txt files.
