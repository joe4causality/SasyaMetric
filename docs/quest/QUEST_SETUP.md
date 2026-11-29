# SasyaARmetric on Meta Quest 3S: setup and step 1 test

Step 1 of SasyaARmetric does three things:

- It adds a second phone app, **SasyaARmetric**, next to **SasyaMetric**. Both come from the same project, and SasyaMetric is unchanged.
- It moves the shared measuring code into its own module, so the headset can use it too.
- It adds a first **Quest app** that shows a plant model in your room on a small green stand. You can walk around it, make it bigger or smaller, turn it and grab it to move it.

The phone–Quest link (step 2), the printed QR anchor card (step 3) and crop, scale, segment and measure with the controllers (steps 4–5) come next.

| App | Device | Package | Label in the launcher |
|---|---|---|---|
| SasyaMetric | phone | `com.sasyametric.app` (dev: `com.plantsplat.app`) | SasyaMetric / SasyaMetric (dev) |
| SasyaARmetric | phone | `com.sasyaarmetric.app` (dev: `com.sasyaarmetric.app.dev`) | SasyaARmetric / SasyaARmetric (dev) |
| SasyaARmetric | Quest 3 / 3S | `com.sasyaarmetric.quest` | SasyaARmetric |

## 1. Update the project (once, on the PC)

```bash
cd ~/3D_reconstn_plant_morphological_trait_mobile_app
bash tools/migrate_step1_core.sh            # moves android/app/.../core to android/core (and its tests)
bash tools/build_android.sh                 # SasyaMetric (dev) still builds; the :core unit tests pass
APP=ar bash tools/build_android.sh --install   # optional: SasyaARmetric (dev) on the phone
```

In Android Studio, run **File → Sync Project with Gradle Files**. The *Build Variants* panel now lists `metricDebug`, `arDebug` and the other variants for `:app`. The project also has two new modules, `:core` and `:quest`.

## 2. Put the headset in developer mode (once)

1. **Developer account.** Sign in at developers.meta.com with the Meta account the headset uses. Create an organization (a team) and complete **account verification** in the Developer Dashboard. Developer mode can't be turned on without a verified organization.
2. **Developer mode.** On your phone, open the **Meta Horizon** app. Tap the headset icon, then your Quest 3S, then **Headset settings → Developer mode**, and turn it on. Restart the headset if the app asks you to.
3. **Cable.** Connect the headset to the PC with a USB-C **data** cable. A charge-only cable won't work.
4. **Allow USB debugging.** Put the headset on. When it asks *Allow USB debugging?*, tick **Always allow from this computer** and choose **Allow**.
5. **Linux: adb permission.** If `adb devices -l` lists the Quest as `no permissions`, add a udev rule for Meta's USB id and reconnect the cable:

   ```bash
   echo 'SUBSYSTEM=="usb", ATTR{idVendor}=="2833", MODE="0666", GROUP="plugdev"' | sudo tee /etc/udev/rules.d/51-meta-quest.rules
   sudo udevadm control --reload-rules && sudo udevadm trigger
   adb kill-server && adb devices -l        # the Quest shows as "device", model Quest_3S
   ```

## 3. Build, install and start the Quest app

```bash
bash tools/build_quest.sh --install
```

The first build downloads Meta Spatial SDK 0.15.0 from Maven Central, which takes a few minutes. The script then installs the app on the headset and starts it. It finds the headset by its model name, so the phone can stay plugged in too. The log is saved in `data/build_logs/latest_quest.log`.

To start the app again later, open it from the headset's app **Library**: choose **Unknown sources** in the filter at the top. You can also run `adb shell am start -n com.sasyaarmetric.quest/.QuestActivity`.

## 4. What to try, and what to tell me

The demo plant is the 23 Nov 2026 test scan, cropped and scaled to true size (pot diameter 147 mm, 20.5 cm from the table to the top of the plant). It appears about 65 cm in front of you on the green stand, with the panel to your left.

1. **Upright or upside down?** If the plant hangs down from the stand, turn on **Upside down? Flip the model**. Tell me which way was right; I'll then make it the default. This depends on how Meta's loader reads PLY files.
2. **Life size.** Is the pot about the size of the real one (14.7 cm across)?
3. **Walk around it** and look closely. Then try **5×** and **10×**, and the right stick: up/down for size, left/right to turn.
4. **Move it.** Point at the green stand and hold the **grip** button, or pinch with your hand, to carry it. Try **On floor** with **10×**: the plant then stands about 2 m tall.
5. **Room view.** Turn passthrough off and on. Does the plant look the same over the room as on black?
6. **Smoothness.** Does it stay smooth while you move? Tell me if it stutters.
7. **Your own models.** Copy a scaled model from the PC and tap **Refresh list** on the panel:

   ```bash
   bash tools/quest_push_model.sh data/results/scan_20261123_225517/app_20261124_004218/
   bash tools/quest_push_model.sh data/results/scan_20261123_225517/app_20261124_004218/seg_01_test_plant_1.ply plant_only
   ```

| Control | Does |
|---|---|
| Grip on the stand (or pinch) | move the model |
| Right stick ↑ / ↓ | bigger / smaller (2× per second) |
| Right stick ← / → | turn the model |
| Left stick ↑ / ↓ | raise / lower the model |
| A | bring the panel in front of you |
| B | bring the model in front of you |
| X | back to life size |
| Panel | model list, size presets, turn, up/down, on floor, room view, show stand, flip |

## 5. If something goes wrong

- **The build stops at `com.meta.spatial:…`:** the PC needs internet access to Maven Central for the first build.
- **The build stops at `migrate_step1_core.sh`:** run that script once (section 1).
- **No Quest found:** check the cable (it must carry data), developer mode, and the *Allow USB debugging* prompt inside the headset. On Linux, add the udev rule. Then run `adb devices -l`.
- **The app starts, but there is no plant:** wait up to 45 s. The panel then says whether loading timed out. Send me the log:

  ```bash
  adb logcat -d -t 3000 > data/build_logs/quest_logcat.txt    # the last 3000 lines of the headset log
  ```

  If the phone is plugged in too, add `-s <serial>` after `adb`, using the Quest's serial from `adb devices -l`.

- **Black screen or no panel:** send the same log. Also press the Meta button and reopen the app.

## Notes

- Gaussian splats are an *experimental* Spatial SDK feature. That is why the app works only on Quest 3 and 3S, shows one model at a time, and can't be published on the Horizon Store yet. Until then, the app is installed with adb, which is the same as sideloading.
- The Quest app keeps its settings (model, size, flip, room view) between runs.
- The design is in `docs/ARCHITECTURE.md`, section 9.
