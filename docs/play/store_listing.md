# Google Play store listing: SasyaMetric

Copy these into Play Console: **Grow users › Store presence › Main store listing**. Limits are Play's: app name
30 characters, short description 80, full description 4,000.

## App name (28 / 30)
SasyaMetric: 3D Plant Traits

## Short description (79 / 80)
Scan a plant with your phone, build a 3D model on-device and measure its traits

## Full description (2,263 / 4,000)

SasyaMetric turns an Android phone into a 3D plant phenotyping tool. Walk around a potted plant, and the app builds a 3D model of it on the phone itself, scales it to real millimetres and measures every plant you mark: no cloud, no upload.

HOW IT WORKS
1. Capture: record three slow loops around the plant, in under two minutes. ARCore tracks the camera for every frame.
2. Train: a 3D Gaussian splatting model is trained on the phone's GPU (about 27 minutes on a Pixel 9; the screen can be off).
3. Crop: keep the plant and pot, drop the room.
4. Scale: tap both ends of a ruler, or any known distance, and type it in millimetres. The model is rescaled to real units.
5. Segment: mark each plant, weed or pot with boxes and lassos drawn on the 3D view, and give it a category.
6. Measure: for each segment and each category, height (cm), volume (cm³), surface area (cm²), convex hull volume and area, and one-sided leaf area. Measure the distance between any two points.

RESULTS YOU CAN USE
Trait tables (CSV and JSON), segment point clouds and surface meshes (PLY) are saved with each scan and can be shared as one ZIP, for example to email, Drive or a PC.

PRIVATE BY DESIGN
Everything is processed on the device. SasyaMetric has no internet permission, no accounts, no ads and no analytics. This application runs on Google Play Services for AR (ARCore), which is provided by Google and governed by the Google Privacy Policy.

HELP BUILT IN
A step-by-step video tutorial and a 30-second overview play inside the app, without internet.

REQUIREMENTS
An ARCore-supported Android phone with Android 11 or later, a 64-bit processor and a Vulkan GPU. Training is demanding: a recent flagship phone is recommended (developed and tested on a Google Pixel 9).

RESEARCH
Developed by Joe Johnson, PhD, Texas A&M University. Method: J. Johnson, P. Gyawali and M. Bagavathiannan, "Neural scene reconstruction and 3D spatial analysis for high-throughput phytomorphology of shoot and root structures in complex mixed-species systems", Smart Agricultural Technology (Elsevier), 2026. If you use SasyaMetric results in research, please cite this article.

SasyaMetric is research software, provided as is. Check its results against hand measurements before relying on them.

## Graphics (docs/play/graphics)
| Asset | File | Play requirement |
|---|---|---|
| App icon | `icon_512.png` | 512 × 512 PNG with alpha |
| Feature graphic | `feature_graphic_1024x500.png` | 1024 × 500, no alpha |
| Phone screenshots (7) | `phone_01…07_*.png` | 1080 × 1920 (9:16), no alpha; 2–8 needed |

Screenshots are real Pixel 9 captures in a frame with a caption (made by `tools/play_graphics.py`). They were
captured before the rename, so none of the chosen ones shows the old name. Retake them with
`tools/capture_screens.sh` after UI changes.

## Categorisation and contact
- App or game: **App**. Category: **Tools** (Education also fits). Tags: pick science / agriculture-related tags offered.
- Free. No ads. No in-app purchases.
- Contact email: joe4robotics@gmail.com (shown publicly). Website (optional): the article,
  https://www.sciencedirect.com/science/article/pii/S2772375526008932
- Privacy policy: the address where you post `privacy_policy.html`.
