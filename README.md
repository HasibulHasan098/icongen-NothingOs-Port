# IconGen NothingOS Port

IconGen creates a translucent icon pack on your Android device. It is designed for **any launcher that supports standard third-party icon packs**. Artwork is generated locally, can follow your wallpaper's Material You colors, and can be customized per app.

This is a community source port, not an official Nothing OS application.

## Features

- Builds a standard icon pack with light and dark artwork.
- Uses wallpaper-derived color or the Nothing-style translucent appearance.
- Lets you change plate opacity globally or for individual apps.
- Finds launchable apps through the normal Android app list, Shizuku, or read-only Wireless ADB scanning.
- Keeps launcher selection under your launcher's own icon-pack settings.
- Checks releases from this repository when update checking is enabled. Installation always requires an explicit user action.

## Screenshots

| IconGen | Light theme | Dark theme |
|:---:|:---:|:---:|
| <a href="screenshots/app-ui-2.png"><img src="screenshots/app-ui-2.png" alt="IconGen app" width="230"></a> | <a href="screenshots/light-theme.png"><img src="screenshots/light-theme.png" alt="Light icon pack" width="230"></a> | <a href="screenshots/dark-theme.png"><img src="screenshots/dark-theme.png" alt="Dark icon pack" width="230"></a> |

## Requirements

- Android 5.1 or later (minimum SDK 22).
- A launcher with standard icon-pack support.
- Shizuku scanning: Android 7.0 or later, with Shizuku installed and running.
- Wireless ADB scanning: Android 11 or later, with Wireless debugging enabled during pairing.

## Install

Download `IconGen.apk` from the [latest release](https://github.com/HasibulHasan098/icongen-NothingOs-Port/releases/latest). Android may show a Play Protect scan or installation confirmation. These are Android system controls; the app cannot disable or bypass them. Review prompts on the device.

This repository uses a new release signing key. Apps signed by the upstream project, a debug build, or an older key cannot update to this release in place. For a different signer, uninstall the old IconGen app first, then install this release. This only removes IconGen's private data; it does not remove other apps or change launcher settings. Generated icon packs have their own persistent on-device signing key.

### Build a debug APK

On Windows:

```powershell
.\gradlew.bat :app:assembleDebug
```

The APK is at `app/build/outputs/apk/debug/app-debug.apk`. Because this app targets an older Android SDK for compatibility, Android 14 and later may block normal installation. With USB debugging enabled and the device authorized:

```powershell
adb install --bypass-low-target-sdk-block app/build/outputs/apk/debug/app-debug.apk
```

A debug APK uses a development signing key and cannot self-update to the release APK.

## Create and select an icon pack

1. Open IconGen and complete setup. Settings access is not required to create or select a standard icon pack.
2. Tap **Create icon pack** or **Update icon pack**. IconGen signs generated packs automatically with a persistent app-private key.
3. If Android presents an installation or Play Protect prompt, review and finish it on the phone.
4. Open your launcher's icon or theme settings and select **IconGen Translucent Icons**.

If IconGen was reinstalled and the installed pack has a different signer, use **Replace old icon pack**. Android will remove only that icon pack before installing its replacement.

Open **Customize icon appearance** to choose the Nothing-style or wallpaper color, set the default plate opacity, and override opacity per app. Changes appear in the next pack build.

If an app is missing, use **Scan with Shizuku** or **Scan with Wireless ADB** on the home screen. Both are read-only inventory scans; they add discovered apps to customization and the next pack. The Shizuku scan needs explicit Shizuku authorization. Wireless ADB uses IconGen's pairing flow and does not grant Settings access. Wireless debugging can be turned off after scanning.

Pack mappings use standard `appfilter.xml` resources. Compatibility depends on the launcher; a launcher without icon-pack support cannot apply the pack.

## App updates

When enabled in IconGen, update checks look at the releases in this repository. Checks may notify you when a newer release is available, but never install it automatically. The updater verifies the release URL, APK signature, package, and version, and only accepts a newer APK signed with the same certificate as the installed app.

Release APKs are signed by the [GitHub Actions workflow](.github/workflows/publish-apk.yml). Configure these repository **Actions secrets**:

- `ICONGEN_KEYSTORE_BASE64`
- `ICONGEN_KEYSTORE_PASSWORD`
- `ICONGEN_KEY_PASSWORD`

Also configure `ICONGEN_KEY_ALIAS` as a repository variable. Keep a secure backup of the keystore and passwords. Never commit signing material; losing the key prevents future in-place app updates. The initial release version code follows the source baseline, then later builds increment from published release tags.

## Optional Settings access

Settings access is only needed for optional automation, such as monitoring selected system theme changes. It is not required for icon generation, app scanning, or pack selection.

### With an authorized PC

```powershell
adb shell pm grant space.linuxct.nothing.icongen android.permission.WRITE_SECURE_SETTINGS
adb shell appops set space.linuxct.nothing.icongen WRITE_SETTINGS allow
```

### Wireless setup on the phone

1. In IconGen, open **Wireless · on this phone → Wireless setup** (or **Setup → Settings access**).
2. Enable Developer options and Wireless debugging on a trusted Wi-Fi network. Tap **Start pairing**.
3. In Android's Wireless debugging settings, choose **Pair device with pairing code**. Keep the dialog and Settings in front.
4. Reply to IconGen's pairing notification with the six-digit code.
5. Return to IconGen and confirm both Settings grants. Pairing alone does not grant them.
6. Turn Wireless debugging off when finished. Use **Stop setup** to cancel a pending setup.

Shizuku must be started again after a reboot before using Shizuku-based scans. Android may defer background work after force-stop or during Doze; reopen IconGen to resume it.

## License

This project is distributed under the GNU Affero General Public License v3.0. See [LICENSE](LICENSE).
