//! plantsplat-train-cli - train a PlantSplat scan with Brush and print progress as JSON lines.
//!
//! plantsplat-train-cli <SCAN_DIR> [--steps N] [--max-res N] [--sh N] [--max-splats N] [--growth-stop N]
//!                      [--refine-every N] [--export-every N] [--out DIR] [--name PATTERN]
//!                      [--eval-split-every N] [--eval-every N] [--seed N]
//!
//! Runs on the PC and on Android (`adb shell`). Logs from Brush go to stderr (RUST_LOG=info by default).

use std::path::PathBuf;
use std::sync::atomic::AtomicBool;
use std::time::Instant;

use plantsplat_train::{Event, TrainOptions, train_blocking};

fn fail(msg: &str) -> ! {
    eprintln!("error: {msg}");
    eprintln!(
        "usage: plantsplat-train-cli <SCAN_DIR> [--steps N] [--max-res N] [--sh N] [--max-splats N] \
         [--growth-stop N] [--refine-every N] [--export-every N] [--out DIR] [--name PATTERN] \
         [--eval-split-every N] [--eval-every N] [--seed N]"
    );
    std::process::exit(2)
}

fn value<T: std::str::FromStr>(it: &mut impl Iterator<Item = String>, name: &str) -> T {
    let v = it.next().unwrap_or_else(|| fail(&format!("missing value for {name}")));
    v.parse().unwrap_or_else(|_| fail(&format!("invalid value for {name}: {v}")))
}

fn json_str(s: &str) -> String {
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

fn main() {
    env_logger::Builder::from_env(env_logger::Env::default().default_filter_or("info")).init();

    let mut args = std::env::args().skip(1);
    let mut dataset: Option<PathBuf> = None;
    let mut out: Option<PathBuf> = None;
    let mut o = TrainOptions::new(String::new());
    while let Some(a) = args.next() {
        match a.as_str() {
            "--steps" => o.total_steps = value(&mut args, &a),
            "--max-res" => o.max_resolution = value(&mut args, &a),
            "--sh" => o.sh_degree = value(&mut args, &a),
            "--max-splats" => o.max_splats = value(&mut args, &a),
            "--growth-stop" => o.growth_stop_iter = Some(value(&mut args, &a)),
            "--refine-every" => o.refine_every = Some(value(&mut args, &a)),
            "--export-every" => o.export_every = Some(value(&mut args, &a)),
            "--out" => out = Some(PathBuf::from(value::<String>(&mut args, &a))),
            "--name" => o.export_name = value(&mut args, &a),
            "--eval-split-every" => o.eval_split_every = Some(value(&mut args, &a)),
            "--eval-every" => o.eval_every = Some(value(&mut args, &a)),
            "--seed" => o.seed = Some(value(&mut args, &a)),
            "-h" | "--help" => fail("help requested"),
            s if s.starts_with('-') => fail(&format!("unknown option {s}")),
            s => dataset = Some(PathBuf::from(s)),
        }
    }
    let dataset = dataset.unwrap_or_else(|| fail("missing SCAN_DIR"));
    if !dataset.join("sparse/0").is_dir() && !dataset.join("transforms.json").is_file() {
        fail(&format!("{} is not a scan folder (no sparse/0 or transforms.json)", dataset.display()));
    }
    let out = out.unwrap_or_else(|| dataset.join("splat"));
    let out = std::path::absolute(&out).unwrap_or(out);
    o.export_path = out.to_string_lossy().into_owned();

    println!(
        "{{\"event\":\"config\",\"scan\":{},\"out\":{},\"steps\":{},\"max_res\":{},\"sh\":{},\"max_splats\":{},\
         \"growth_stop\":{},\"export_every\":{},\"eval_split_every\":{}}}",
        json_str(&dataset.to_string_lossy()),
        json_str(&o.export_path),
        o.total_steps,
        o.max_resolution,
        o.sh_degree,
        o.max_splats,
        o.growth_stop(),
        o.export_every.unwrap_or(o.total_steps),
        o.eval_split_every.map_or("null".to_owned(), |v| v.to_string()),
    );

    let wall = Instant::now();
    let cancel = AtomicBool::new(false);
    let mut last_print = Instant::now();
    let mut last_iter = 0u32;
    let mut last_t = 0.0f64;
    let mut splats = 0u32;
    let mut last_psnr: Option<(f32, f32)> = None;
    let mut train_s = 0.0f64;

    let result = train_blocking(&dataset, &o, &cancel, |e| match e {
        Event::Loading => println!("{{\"event\":\"loading\",\"t\":{:.1}}}", wall.elapsed().as_secs_f64()),
        Event::DatasetLoaded => println!("{{\"event\":\"loaded\",\"t\":{:.1}}}", wall.elapsed().as_secs_f64()),
        Event::Splats { count } => splats = count,
        Event::Refine { splats: count, .. } => splats = count,
        Event::Step { iter, total, elapsed_s } => {
            train_s = elapsed_s;
            if iter == total || iter % 100 == 0 && last_print.elapsed().as_secs_f64() >= 2.0 {
                let rate = if elapsed_s > last_t { (iter - last_iter) as f64 / (elapsed_s - last_t) } else { 0.0 };
                let eta = if rate > 0.0 { (total - iter) as f64 / rate } else { 0.0 };
                println!(
                    "{{\"event\":\"step\",\"iter\":{iter},\"total\":{total},\"train_s\":{elapsed_s:.1},\
                     \"steps_per_s\":{rate:.2},\"eta_s\":{eta:.0},\"splats\":{splats}}}"
                );
                last_print = Instant::now();
                last_iter = iter;
                last_t = elapsed_s;
            }
        }
        Event::Eval { iter, psnr, ssim } => {
            last_psnr = Some((psnr, ssim));
            println!("{{\"event\":\"eval\",\"iter\":{iter},\"psnr\":{psnr:.3},\"ssim\":{ssim:.4}}}");
        }
        Event::Warning { message } => println!("{{\"event\":\"warning\",\"message\":{}}}", json_str(&message)),
        Event::Done { elapsed_s } => println!(
            "{{\"event\":\"done\",\"wall_s\":{elapsed_s:.1},\"train_s\":{train_s:.1},\"splats\":{splats},\
             \"psnr\":{},\"ssim\":{},\"out\":{}}}",
            last_psnr.map_or("null".to_owned(), |p| format!("{:.3}", p.0)),
            last_psnr.map_or("null".to_owned(), |p| format!("{:.4}", p.1)),
            json_str(&o.export_path),
        ),
    });

    if let Err(e) = result {
        println!("{{\"event\":\"error\",\"message\":{}}}", json_str(&format!("{e:#}")));
        std::process::exit(1);
    }
}
