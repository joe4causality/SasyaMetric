# data/

Working data on the development PC. **Not part of the repository** (only this README is tracked): scans contain
photographs of real rooms, and models, videos and release builds are large. Example data for the paper will be
shared through a public archive (Zenodo DOI to be added).

The tools create these folders as needed:

| Folder | Contents |
|---|---|
| `scans/<scan_id>/` | Captures pulled from the phone with `tools/pull_scans.sh` (one folder per scan, same layout as on the phone) |
| `results/<scan_id>/` | Trained models and logs: `app_<time>/` from `tools/pull_model.sh` (models, crop, scale, segments, traits made in the app), `pc_<time>/` or `phone_<time>/` from `tools/train_native.sh` (`splat_*.ply`, `train.jsonl` with steps/s, PSNR and splat count, `monitor.csv` with GPU or phone temperature and memory), `brush_desktop_<time>/` from `tools/brush_train_desktop.sh` |
| `ground_truth/` | (create as needed) manual reference measurements: pot diameter, plant height, leaf area, etc., one CSV row per plant |
| `build_logs/` | Logs of the build and setup scripts (`*latest.log` = most recent run) |
| `release/` | Signed App Bundles and test APKs from `tools/build_release.sh` |
| `video/` | Full-quality help videos rendered by `tools/video/` |

Each scan folder:

```
scan_YYYYMMDD_HHMMSS/
  images/frame_00000.jpg …      keyframes (sensor orientation, usually landscape)
  sparse/0/cameras|images|points3D.{txt,bin}   COLMAP model built from ARCore (no SfM needed)
  transforms.json               Nerfstudio format, same poses (OpenGL camera axes)
  points3D.ply                  ARCore feature points, metres, +Y up
  frames.csv                    raw ARCore pose + intrinsics + sharpness per keyframe
  scan.json                     metadata, coverage and quality summary
  verify/                       (created by tools/verify_scan.py --overlay)
```
