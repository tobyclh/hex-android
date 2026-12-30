//! Use desktop Tract's existing executors. On heterogeneous mobile CPUs
//! synchronizing workers can take much longer than computing the projection.
mod model;
pub use model::Loaded;
use std::sync::OnceLock;
use std::time::Instant;
use tract_linalg::multithread::Executor;

static WORKERS: OnceLock<usize> = OnceLock::new();

pub fn workers() -> usize {
    WORKERS.get().copied().unwrap_or(0)
}

pub fn run_heads(model: &Loaded, ids: &[i32], widths: &[usize]) -> Result<Vec<Vec<f32>>, String> {
    let serial = || model::run_heads_with_executor(model, ids, widths, Executor::SingleThread);
    match workers() {
        1 => serial(),
        4 => model::run_heads(model, ids, widths),
        _ => {
            // Runtime::load scores the desktop warm-up sentence before making
            // the model visible. Exclude the plan's first allocation and
            // initial page faults. Don't create a pool if a single worker
            // already processes this 17-word line in under 1 ms per word.
            let _ = serial()?;
            let started = Instant::now();
            let one = serial()?;
            let single_time = started.elapsed();
            if single_time.as_millis() < super::runtime::WARM_UP.split_whitespace().count() as u128
            {
                let _ = WORKERS.set(1);
                return Ok(one);
            }
            let started = Instant::now();
            let four = model::run_heads(model, ids, widths)?;
            let single_wins = started.elapsed() > single_time.mul_f32(1.5);
            let _ = WORKERS.set(if single_wins { 1 } else { 4 });
            Ok(if single_wins { one } else { four })
        }
    }
}
