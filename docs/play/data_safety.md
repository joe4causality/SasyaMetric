# Data safety form: suggested answers

Play Console: **Monitor and improve › App content › Data safety**. You, as the developer, are responsible for these
answers; check them against the current form.

## Why "data collected" is Yes
SasyaMetric itself sends nothing (no internet permission). But Play counts data collected by SDKs inside your app,
and the app uses the ARCore SDK (Google Play Services for AR). Google's guidance for ARCore apps
(developers.google.com/ar/develop/play-safety-label) lists data that ARCore **always** collects. SasyaMetric uses no
Cloud Anchors, Geospatial API or Recording, so ARCore's conditional data (precise location, video, Cloud Anchor data)
does not apply.

Camera frames, scans, models and measurements are processed only on the phone and never sent anywhere, so they are
not "collected" in Play's sense; leave Photos and videos, Location, Files and docs etc. unticked.

## Answers
| Question | Answer |
|---|---|
| Does your app collect or share any of the required user data types? | **Yes** |
| Is all of the user data collected by your app encrypted in transit? | **Yes** (ARCore sends its data over HTTPS) |
| Do you provide a way for users to request that their data is deleted? | **No**: SasyaMetric receives none of this data; it is held by Google under its own controls. (Users delete their own scans in the app.) |

## Data types (all: collected, not shared, required, not ephemeral)
| Play data type | What ARCore collects | Purpose to tick |
|---|---|---|
| Personal info › **User IDs** | Google account identifier, when the user is signed in | Analytics |
| Device or other IDs › **Device or other IDs** | Device identifier, when not signed in | Analytics |
| App info and performance › **Diagnostics** | Battery, load time, latency, frame rate | Analytics |
| App activity › **Other actions** | Which ARCore API calls the app makes | Analytics |

"Not shared": Google states ARCore does not share this data with third parties. "Required": the user can't turn it
off inside the app.

## Matching statements elsewhere
- Privacy policy (`privacy_policy.md`) and the in-app policy say the same.
- The first-start notice and the About tab show Google's required ARCore sentence.
