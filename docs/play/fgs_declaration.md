# Foreground service declaration (training)

Play Console: **Monitor and improve › App content › Foreground service permissions**. Apps targeting Android 14+
must declare each foreground service type with a description, the user impact and a demo video.

## What is declared in the app
- Service: `.train.TrainingService`, `android:foregroundServiceType="specialUse"`
- Permissions: `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_SPECIAL_USE`, `POST_NOTIFICATIONS`, `WAKE_LOCK`
- Subtype (manifest property `PROPERTY_SPECIAL_USE_FGS_SUBTYPE`): "On-device 3D Gaussian splatting training (3D
  reconstruction) of plant scans for phenotyping"

## Text for the form

**Type:** Special use

**Feature description**
The user opens a plant scan and taps "Train 3D model". SasyaMetric then trains a 3D Gaussian splatting model of
the plant on the phone's GPU. This takes about 10 minutes (Quick), 27 minutes (Standard) or 1.5 hours or more (High)
on a Pixel 9. A notification shows the progress and has a Cancel button. Training happens only on the phone; nothing
is uploaded.

**Why a foreground service**
The job is started by the user, is long, GPU-bound and must not stop when the screen turns off or the user switches
apps. It keeps the training state in GPU memory, so an interruption loses all progress. It is not a data transfer, so
user-initiated data transfer jobs do not fit, and WorkManager's background limits would stop it. None of the other
types fit. (`mediaProcessing`, for converting media, comes closest; it is time-limited on Android 15+.)

**User impact if the task is deferred or interrupted**
The 3D model is not created and up to 1.5 hours of computation is lost; the user has to start training again and keep
the app open on screen for the whole time.

## Demo video (record on the phone, about 1 minute)
Upload it unlisted (YouTube or Drive) and paste the link in the form.
1. Open a completed scan → choose Standard → tap "Train 3D model".
2. Show the progress notification (pull down the shade) with its Cancel button.
3. Turn the screen off for a few seconds, turn it on again: the progress has continued.
4. Tap Cancel in the notification (or let it finish) to show the service stops.

Screen record: Quick Settings › Screen record, or `adb shell screenrecord /sdcard/fgs_demo.mp4`.
