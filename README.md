# IconGen

Create a translucent Android icon pack for launchers that support standard third-party icon packs. IconGen generates app icons locally, follows the wallpaper with Material You colors, and lets you adjust the plate opacity globally or for individual launcher activities.


## Screenshots

| IconGen app | Light theme | Dark theme |
|:---:|:---:|:---:|
| <a href="screenshots/app-ui-2.png"><img src="screenshots/app-ui-2.png" alt="IconGen app" width="230"></a> | <a href="screenshots/light-theme.png"><img src="screenshots/light-theme.png" alt="Icon pack in light theme" width="230"></a> | <a href="screenshots/dark-theme.png"><img src="screenshots/dark-theme.png" alt="Icon pack in dark theme" width="230"></a> |

## Install IconGen

Build this source and install `app/build/outputs/apk/debug/app-debug.apk`. IconGen targets SDK 22, so Android blocks installation through the normal system installer. Use ADB or InstallerX Revived with Shizuku to bypass the low-target block.

The local build is signed with a development key and cannot update the official IconGen release in place. If the official build is installed, uninstall it before installing this build; this removes IconGen’s private setup data but does not change your launcher or other apps. Do not update this source build from the upstream Nothing IconGen release.

Release APKs are signed by the GitHub Actions workflow using a private signing key stored in repository secrets; signing keys must never be committed to source control. For a fresh repository, configure `ICONGEN_KEYSTORE_BASE64`, `ICONGEN_KEYSTORE_PASSWORD`, and `ICONGEN_KEY_PASSWORD` as Actions secrets, and `ICONGEN_KEY_ALIAS` as a repository variable. Keep a secure backup of the keystore and passwords; losing them prevents future app updates. Android controls Play Protect scans and installation confirmations, so signing does not let IconGen disable or bypass those system checks.

### Requirements

- An **arm64** Android phone running **Android 16 (API 36) or newer**.
- A launcher that supports standard third-party icon packs. Launchers without icon-pack support cannot apply externally generated packs.
- For **Method 1**, a PC with `adb`. For **Method 2**, InstallerX Revived and Shizuku on the phone, plus Wi-Fi for wireless debugging.

### Method 1: PC with ADB

Enable USB debugging, connect the phone to your PC, and authorize the PC when Android asks.

Install it with the low-target bypass:

```sh
adb install --bypass-low-target-sdk-block app-debug.apk
```

### Method 2: on the phone with InstallerX Revived and Shizuku

This alternative needs **no PC and no root**, but it still requires privileged installation through Shizuku. Installing InstallerX Revived alone is not enough.

1. Install [Shizuku](https://shizuku.rikka.app/download/) and the [latest stable InstallerX Revived APK](https://github.com/wxxsfxyzm/InstallerX-Revived/releases/latest). Allow installation from your browser/file manager if Android asks when installing these helper apps.
2. Connect to trusted Wi-Fi and enable **Developer options → USB debugging** and **Wireless debugging**.
3. In Shizuku, use **Start via Wireless debugging → Pairing**. Open Android's **Wireless debugging → Pair device with pairing code**, then enter the code through Shizuku's pairing notification. Return to Shizuku and tap **Start**. Confirm that Shizuku is running. See its [wireless-start guide](https://shizuku.rikka.app/guide/setup/#start-via-wireless-debugging) for details.
4. Open InstallerX Revived. On **Home**, select **Shizuku** as the authorizer, and grant InstallerX permission when Shizuku asks. Allow file access if prompted.
5. Under **Profiles**, edit the default profile. Select **Shizuku** as its authorizer (or **Follow global** with Shizuku selected on Home), choose **Dialog** install mode, and enable **Install Options → Bypass Low Target SDK Block**. Save the profile. If your browser/file manager already has a scoped profile, configure that matching profile instead.
6. Open the downloaded `IconGen.apk` **with InstallerX Revived**, not Android's stock installer. Confirm the install in InstallerX. If it reports `INSTALL_FAILED_DEPRECATED_SDK_VERSION`, check that the profile actually used has **Bypass Low Target SDK Block** enabled and that Shizuku is still running and authorized.
7. Open IconGen and complete its setup. For an entirely on-phone setup, follow [Settings access: wireless](#settings-access-wireless) below. **InstallerX/Shizuku installation does not replace IconGen's own Settings-access setup.**

Shizuku's wireless-start service must be started again after a reboot before using this installation method again. IconGen does not need Shizuku to remain running after installation and its own setup are complete. Once finished, turn Wireless debugging off; enable it again when needed.

## Create your pack

1. Follow the guided setup and allow pack installation. Settings access is not needed to create or select a standard icon pack.
2. Tap **Create icon pack** (or **Update icon pack**). IconGen automatically signs each generated pack with its persistent app-private key so later packs can update it. Android may still show a Play Protect scan or installation confirmation; review and complete that system prompt on the device.
3. Open your launcher's icon/theme settings and select **IconGen Translucent Icons**. IconGen leaves pack selection under launcher control. If you reinstalled IconGen and the old pack has a different signing key, **Replace old icon pack** asks Android to remove just that pack before installing the new one.

After updating IconGen, update the pack once. Generated artwork is mapped to launcher activities; package-level system icons keep their original artwork.

Open **Customize icon appearance** to choose Nothing translucent or Material You wallpaper color, set a global plate opacity, and override opacity for individual launcher activities. A 100% plate is solid; changing these settings takes effect after the next pack build.

If Android hides some launchable apps from IconGen, use either **Scan with Shizuku** or **Scan with Wireless ADB** on the home screen. Shizuku must be installed, running, and explicitly authorize IconGen; starting Shizuku through Wireless debugging does not require root. Wireless ADB uses IconGen's own pairing and does not grant Settings access. Both scans are read-only and add the discovered app icons to customization and the next pack build. Wireless ADB scanning requires Android 11 or later; Shizuku scanning requires Android 7.0 or later.

IconGen emits standard `appfilter.xml` mappings and theme intents used by common icon-pack-compatible launchers. Compatibility varies by launcher; select the pack in the launcher's own settings. IconGen cannot add icon-pack support to launchers that do not provide it.

Generated packs include light and dark artwork. Compatible launchers decide how and when to load those variants. The optional theme-refresh monitor is launcher-specific; it is not required for pack generation or selection.

Automatic pack updates wait 5 seconds for app changes to settle, or 30 seconds during a burst. Manual generation skips the quiet period, but both wait out Android’s silent-install cooldown after a successful pack update. Pending work recovers after restart. New app updates can supersede generation, not an installation already in progress.

Rebuilds reuse cached, post-processed day/night PNGs and compiled resources. Changed apps' icons are prepared during the quiet period, then IconGen builds a complete pack from the current app inventory. Source-app or rendering-configuration changes invalidate the relevant cache entries. If Android clears the cache, the next rebuild regenerates it.

Uninstalled apps' cached icons are swept by a separate daily job, scheduled 24 hours after the previous successful cleanup, independently of automatic pack updates. Its deadline survives restarts; interrupted or failed cleanup stays overdue. Android can defer execution during Doze or force-stop; reopen IconGen after force-stop. Pack generation also removes stale entries.

The generated pack includes light and dark artwork. Launchers that support night-qualified icon resources can load the matching variant when their configuration changes.

## Settings access: PC

Connect the phone to your authorized PC and run both commands:

```sh
adb shell pm grant space.linuxct.nothing.icongen android.permission.WRITE_SECURE_SETTINGS
adb shell appops set space.linuxct.nothing.icongen WRITE_SETTINGS allow
```

Return to IconGen and check that both grants are confirmed.

## Settings access: wireless

1. Choose **Wireless · on this phone → Wireless setup** during setup. Later, use **Setup → Settings access**. Allow pairing notifications if asked.
2. Tap **Start pairing**. In Settings, enable Wireless debugging on trusted Wi-Fi, then open **Pair device with pairing code**. Enable Developer options if needed.
3. **Keep the pairing dialog open and Settings in front. Do not switch apps or use split screen.**
4. Expand IconGen's notification and reply with the dialog's **six-digit code**. No address or port is needed.
5. Wait for setup to finish, then return to IconGen. Check that **both Settings grants** are confirmed; pairing alone is not enough.
6. Turn Wireless debugging off when done. Use **Stop setup** to cancel if needed.

Optional background refresh uses Android's **Display over other apps** permission; IconGen draws no overlay. It is not required for standard icon-pack use. Only enabled theme monitoring and active wireless setup require silent notifications.

After a force-stop, open IconGen again to resume automation.
