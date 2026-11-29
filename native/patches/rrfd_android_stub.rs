// PLANTSPLAT-PATCH: replaces third_party/brush/crates/rrfd/src/android.rs for PlantSplat builds.
//
// Why: at the pinned Brush commit (d43bd1e, 2026-11-22) rrfd declares `jni = "0.22"` for Android, but this file
// was written against the jni 0.21 API, so any Android build that pulls in rrfd (brush-process -> brush-vfs -> rrfd)
// fails to compile. PlantSplat never opens Brush's file-picker dialog (the app passes scan folder paths directly),
// so the picker is stubbed out. The original file is kept next to this one as android.rs.orig.
// Applied by tools/build_train_native.sh; documented in third_party/PATCHES.md.

#[allow(unused)]
pub(crate) async fn pick_file() -> std::io::Result<tokio::io::Empty> {
    Err(std::io::Error::new(
        std::io::ErrorKind::Unsupported,
        "Brush's file picker is not available in PlantSplat builds",
    ))
}
