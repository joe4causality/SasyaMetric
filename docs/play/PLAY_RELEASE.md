# Publishing SasyaMetric on Google Play

Checklist from nothing to a public listing. Files referred to are in `docs/play/`. Requirements checked
November 2026; Play changes its rules often, so follow Play Console where it differs.

## What is already in place
- **Package name** `com.sasyametric.app` (permanent once published). Development builds keep `com.plantsplat.app`
  and show as "SasyaMetric (dev)", so both can be installed and the PC scripts keep working with the dev build.
- **Target API 36** (Play requires API 36 for new apps and updates since 31 Aug 2026).
- **16 KB page size**: the training library is 16 KB aligned; `tools/build_release.sh` checks every native library.
- **Size**: about 100 MB download (training library about 55 MB compressed, help videos 31 MB); Play's limit is 200 MB.
- **ARCore Required**: Play shows the app only to ARCore-supported phones.
- **ARCore disclosure** on first start and on the About tab; full **privacy policy** in the app (About › Privacy policy).
- **Share results (ZIP)** on the Traits screen, because Play builds can't be read with `adb run-as`.

## 1. Choose the developer account type
| | Personal | Organization (for example Texas A&M) |
|---|---|---|
| Fee | US$25, once | US$25, once |
| Verification | Government ID; prove access to an Android phone with the Play Console app | D-U-N-S number, details must match the organization's Dun & Bradstreet record; the university's approval |
| Before production | **Closed test: at least 12 testers opted in for 14 days in a row**, then apply for production | No test requirement |
| Listed as | Your name | The organization |

Testers need an ARCore-supported Android phone (Android 11+, 64-bit) or Play will not let them install it. Recruit
15–20 so you stay above 12 for the whole 14 days.

## 2. Build the signed bundle
```
bash tools/build_release.sh
```
The first run creates your **upload key** (`~/.sasyametric/upload-key.jks`, you choose the password) and
`android/keystore.properties` (git-ignored). **Back up both the .jks file and the password.** The script writes
`data/release/SasyaMetric-<version>-<build>.aab` and checks the signature, package name, permissions (no INTERNET)
and 16 KB alignment. For every later update, raise `versionCode` (and `versionName`) in `android/app/build.gradle.kts`.

## 3. Post the privacy policy
Put `privacy_policy.html` on any public web address, for example:
- GitHub Pages: a public repository with the file as `index.html`, Settings › Pages → `https://<you>.github.io/<repo>/`
- Google Sites, or a Texas A&M web page.
If you change it, change `ui/Privacy.kt` the same way, so the app and the web copy agree.

## 4. Create the app in Play Console
All apps › Create app: name **SasyaMetric**, default language English (United States), App, Free. Accept the
declarations. On the first upload, accept **Play App Signing** (Google keeps the app-signing key, you keep the upload key).

## 5. App content (Monitor and improve › App content)
| Section | Answer |
|---|---|
| Privacy policy | Your address from step 3 |
| App access | All functionality is available without special access |
| Ads | No |
| Content rating | Questionnaire: utility/tool app, none of the sensitive content (expect the lowest rating, such as Everyone / PEGI 3) |
| Target audience | 18 and over (research tool, not designed for children) |
| Data safety | `data_safety.md` |
| Foreground service permissions | `fgs_declaration.md` + a 1-minute demo video |
| Government app / Financial features / Health / News | No / none / No / No |

## 6. Store listing
Grow users › Store presence › Main store listing: texts and graphics from `store_listing.md` and `graphics/`.

## 7. Release
- **Personal account:** Test and release › Closed testing › create a track, upload the .aab, add testers (an email
  list or a Google Group), send them the opt-in link. After 14 days with at least 12 testers opted in, Dashboard ›
  **Apply for production**, answer the questions about your test, then create a Production release.
- **Organization account:** Production › Create release, upload the .aab (an internal test first is still wise).

Review can take several days. Play's pre-launch report runs the app on Google test devices; it may show camera or
ARCore errors on devices without ARCore. Read them, but they are expected for an AR-only app.

## Testing outside Play
`bash tools/build_release.sh --apk` builds a test APK ("SasyaMetric (test)", package `com.sasyametric.app.test`) that
friends install from a Google Drive link. How to share it and a ready message for testers: `TESTERS.md`. This does not
count towards the 12-tester closed test, which must run through Play Console.

## Later updates
Raise `versionCode`, run `bash tools/build_release.sh`, upload the new .aab to the same track. Keep the upload key.
