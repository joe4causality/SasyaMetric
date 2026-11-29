# SasyaMetric test version: sharing and installing

The test APK is built with `bash tools/build_release.sh --apk` → `data/release/SasyaMetric-<version>-<build>-test.apk`
(this file is copied next to it as `HOW_TO_INSTALL.md`). It is the same code as the Play release, named
"SasyaMetric (test)", with its own package name (`com.sasyametric.app.test`), so it can sit next to the Play version
or the development build on the same phone.

## For you: how to share it
1. Upload the .apk to Google Drive → Share → General access: **Anyone with the link** → copy the link.
   (About 160 MB, too big for email attachments.)
2. Send testers the link with the message below.
3. For a new test version: raise `versionCode` in `android/app/build.gradle.kts`, build again, share the new file.
   Testers install it over the old one; their scans stay. Always sign with the same upload key (the script does).

Notes:
- Testing this way does **not** count towards Google Play's 12-tester closed test (personal accounts); that test must
  run through Play Console.
- Once you have a Play Console account, **Internal app sharing** (Play Console › Internal app sharing) gives testers
  an install link from the Play Store without review, as an alternative to the file.
- Android developer verification: from 30 September 2026, apps installed on certified phones in Brazil, Indonesia,
  Singapore and Thailand must be registered by a verified developer; Google plans to extend this worldwide in 2027.
  Register the app when you set up your Play Console (or Android Developer Console) account. Until then, testers in
  those countries need Android's "advanced flow" for unregistered apps, or `adb install`.

## Message for testers (copy and send)

> Hi! Thanks for helping test **SasyaMetric**, an app that builds a 3D model of a potted plant on your phone and
> measures it (height, volume, surface area, leaf area).
>
> 1. **Check your phone:** Android 11 or later, and listed by Google as supporting ARCore:
>    https://developers.google.com/ar/devices. A recent high-end phone works best; leave about 1 GB free.
> 2. **On the phone**, open this link and download the file: LINK
> 3. **Open the downloaded file.** If Android asks, allow your browser or Files app to *install unknown apps*, then
>    tap **Install**. If Google Play Protect says the app is from an unknown developer, tap *More details › Install
>    anyway*.
> 4. **Open "SasyaMetric (test)".** Tap OK on the welcome notice and allow the camera. If the app asks to install
>    *Google Play Services for AR*, accept (it comes from the Play Store).
> 5. **Watch the tutorial** on the Help tab, then scan a plant: you need a potted plant and a ruler. Training the
>    3D model takes about 30 minutes on a recent phone (longer on older ones); keep the phone charging.
>
> Your scans stay on your phone; the app uploads nothing. Please send feedback to joe4robotics@gmail.com: your
> phone model, what you did and what went wrong (screenshots help). On the Traits screen, *Share results (ZIP)*
> can send me your results.
>
> Updates: install a newer file over this one; your scans are kept. Uninstalling the app deletes them.

## If something goes wrong
| What the tester sees | Meaning |
|---|---|
| "App not installed" / "package appears to be invalid" | Phone is not 64-bit, Android older than 11, or the download is incomplete (download again). |
| "App not installed as package conflicts" | A test version signed with a different key is installed: uninstall it first (this deletes its scans). |
| The app says the phone does not support AR | The phone is not on Google's ARCore list; it cannot run SasyaMetric. |
| Training stops or is very slow | Not enough GPU or memory: try the Quick profile, close other apps, keep the phone cool and charging. |
