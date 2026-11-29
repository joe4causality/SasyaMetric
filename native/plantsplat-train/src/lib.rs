//! PlantSplat 3D Gaussian Splatting training, built on Brush (`brush-process`).
//!
//! The same code runs on the PC (x86_64, Vulkan) and on the phone (arm64, Vulkan on the Mali GPU):
//! * `plantsplat-train-cli` (src/bin/cli.rs) - command-line runs on the PC and via `adb shell` (Stage 2b)
//! * the JNI bridge used by the Android app (Stage 2c)
//!
//! Brush reads the scan folder directly (COLMAP `sparse/0` + `images/`). Settings below override Brush's
//! defaults; anything not set here keeps Brush's default or a value from an `args.txt` in the scan folder.

use std::path::Path;
use std::sync::atomic::{AtomicBool, Ordering};
use std::time::Instant;

use anyhow::{Result, bail};
use brush_process::config::TrainStreamConfig;
use brush_process::message::{ProcessMessage, TrainMessage};
use brush_process::{DataSource, burn_init_setup, create_process_with_device};
use tokio_stream::StreamExt;

/// JNI bridge for the Android app (`com.plantsplat.app.train.NativeTrainer`).
#[cfg(target_os = "android")]
pub mod android_jni;

/// Quotes and escapes a string as a JSON string literal.
pub fn json_string(s: &str) -> String {
    let mut out = String::with_capacity(s.len() + 2);
    out.push('"');
    for c in s.chars() {
        match c {
            '"' => out.push_str("\\\""),
            '\\' => out.push_str("\\\\"),
            '\n' => out.push_str("\\n"),
            c if (c as u32) < 0x20 => out.push(' '),
            c => out.push(c),
        }
    }
    out.push('"');
    out
}

/// Training settings controlled by PlantSplat.
#[derive(Clone, Debug)]
pub struct TrainOptions {
    pub total_steps: u32,
    /// Longest image side used for training (images are downscaled on load).
    pub max_resolution: u32,
    /// Spherical-harmonics degree (0 = view-independent colour, 3 = Brush default).
    pub sh_degree: u32,
    /// Upper bound on the number of Gaussians (memory / speed limit on the phone).
    pub max_splats: u32,
    /// Stop adding Gaussians at this step. `None` = 60 % of `total_steps`, so the model has time to settle.
    /// (Brush's default of 15 000 would keep densifying until the end of a short run.)
    pub growth_stop_iter: Option<u32>,
    pub refine_every: Option<u32>,
    /// Export a PLY every N steps. `None` = only the final model.
    pub export_every: Option<u32>,
    /// Absolute output directory for PLY exports (and eval images, if enabled).
    pub export_path: String,
    /// File name pattern; `{iter}` is replaced by the step number.
    pub export_name: String,
    /// Hold out every N-th image to measure PSNR/SSIM on unseen views. `None` = train on all images.
    pub eval_split_every: Option<usize>,
    pub eval_every: Option<u32>,
    pub seed: Option<u64>,
}

impl TrainOptions {
    pub fn new(export_path: impl Into<String>) -> Self {
        Self {
            total_steps: 10_000,
            max_resolution: 960,
            sh_degree: 3,
            max_splats: 500_000,
            growth_stop_iter: None,
            refine_every: None,
            export_every: None,
            export_path: export_path.into(),
            export_name: "splat_{iter}.ply".to_owned(),
            eval_split_every: None,
            eval_every: None,
            seed: None,
        }
    }

    pub fn growth_stop(&self) -> u32 {
        self.growth_stop_iter.unwrap_or(self.total_steps * 6 / 10)
    }

    /// Applies these options on top of a Brush config (defaults or the scan's `args.txt`).
    pub fn apply(&self, mut cfg: TrainStreamConfig) -> TrainStreamConfig {
        cfg.train_config.total_train_iters = self.total_steps;
        cfg.train_config.max_splats = self.max_splats;
        cfg.train_config.growth_stop_iter = self.growth_stop();
        if let Some(r) = self.refine_every {
            cfg.train_config.refine_every = r;
        }
        cfg.model_config.sh_degree = self.sh_degree;
        cfg.load_config.max_resolution = self.max_resolution;
        cfg.load_config.eval_split_every = self.eval_split_every;
        cfg.process_config.export_every = self.export_every.unwrap_or(self.total_steps).max(1);
        cfg.process_config.export_path = self.export_path.clone();
        cfg.process_config.export_name = self.export_name.clone();
        if let Some(e) = self.eval_every {
            cfg.process_config.eval_every = e.max(1);
        }
        if let Some(s) = self.seed {
            cfg.process_config.seed = s;
        }
        cfg
    }
}

/// Progress events, simplified from Brush's process messages.
#[derive(Clone, Debug)]
pub enum Event {
    Loading,
    DatasetLoaded,
    Step { iter: u32, total: u32, elapsed_s: f64 },
    Refine { iter: u32, splats: u32 },
    Splats { count: u32 },
    Eval { iter: u32, psnr: f32, ssim: f32 },
    Warning { message: String },
    Done { elapsed_s: f64 },
}

/// Trains a Gaussian splat model from a PlantSplat scan folder. Returns when training is done,
/// fails, or `cancel` is set (checked between progress messages).
pub async fn train(
    dataset: &Path,
    opts: &TrainOptions,
    cancel: &AtomicBool,
    mut on_event: impl FnMut(Event),
) -> Result<()> {
    let start = Instant::now();
    let device = burn_init_setup().await;
    let source = DataSource::Path(dataset.to_string_lossy().into_owned());
    let o = opts.clone();
    let mut process =
        create_process_with_device(source, device, async move |base: TrainStreamConfig| Some(o.apply(base)));
    let total = opts.total_steps;

    while let Some(message) = process.stream.next().await {
        if cancel.load(Ordering::Relaxed) {
            bail!("training cancelled");
        }
        match message? {
            ProcessMessage::StartLoading { .. } => on_event(Event::Loading),
            ProcessMessage::DoneLoading => on_event(Event::DatasetLoaded),
            ProcessMessage::SplatsUpdated { num_splats, .. } => on_event(Event::Splats { count: num_splats }),
            ProcessMessage::Warning { error } => on_event(Event::Warning { message: format!("{error:#}") }),
            ProcessMessage::TrainMessage(train_message) => match train_message {
                TrainMessage::TrainStep { iter, total_elapsed, .. } => on_event(Event::Step {
                    iter,
                    total,
                    elapsed_s: total_elapsed.as_secs_f64(),
                }),
                TrainMessage::RefineStep { cur_splat_count, iter } => {
                    on_event(Event::Refine { iter, splats: cur_splat_count })
                }
                TrainMessage::EvalResult { iter, avg_psnr, avg_ssim } => on_event(Event::Eval {
                    iter,
                    psnr: avg_psnr,
                    ssim: avg_ssim,
                }),
                _ => {}
            },
            _ => {}
        }
    }
    on_event(Event::Done { elapsed_s: start.elapsed().as_secs_f64() });
    Ok(())
}

/// Blocking wrapper (own tokio runtime) for callers without an async runtime: CLI and JNI.
pub fn train_blocking(
    dataset: &Path,
    opts: &TrainOptions,
    cancel: &AtomicBool,
    on_event: impl FnMut(Event),
) -> Result<()> {
    tokio::runtime::Builder::new_multi_thread()
        .enable_all()
        .build()?
        .block_on(train(dataset, opts, cancel, on_event))
}
