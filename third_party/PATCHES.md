# Local changes to third_party/brush

Brush is pinned to the commit in `BRUSH_COMMIT.txt`. `tools/build_train_native.sh` makes these changes before each
build. Each one is idempotent and keeps the original file.

| File | Change | Why |
|---|---|---|
| `Cargo.toml` (workspace root) | adds `"apps/plantsplat-train"` to `members` | Brush's `[patch]` pins (wgpu, cubecl, burn) and Cargo.lock only apply to workspace members |
| `apps/plantsplat-train/` | copy of `native/plantsplat-train/` (overwritten on every build; edit the original in `native/`) | same |
| `crates/rrfd/src/android.rs` | replaced by `native/patches/rrfd_android_stub.rs` (original kept as `android.rs.orig`) | At d43bd1e, rrfd declares `jni = "0.22"`, but its Android file-picker code uses the jni 0.21 API, so every Android build that includes `brush-vfs` fails (E0107/E0599 in `crates/rrfd/src/android.rs`). PlantSplat never uses Brush's file picker. |

After these changes Brush's own GUI app (`apps/brush-app`) no longer builds for Android, which we don't need.
To restore a clean Brush tree, run: `git -C third_party/brush checkout -- . && rm -rf third_party/brush/apps/plantsplat-train`.
