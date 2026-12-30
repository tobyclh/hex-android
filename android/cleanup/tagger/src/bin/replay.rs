//! Offline text replay. One independent ASR hypothesis per line, no microphone.
use hextagger::Tagger;
use std::{
    env,
    io::{self, BufRead},
    path::Path,
    time::Instant,
};

fn main() -> Result<(), String> {
    let path = env::args()
        .nth(1)
        .ok_or("usage: replay MODEL_DIRECTORY [TERMS...]")?;
    let terms: Vec<_> = env::args().skip(2).collect();
    let start = Instant::now();
    let tagger = Tagger::load(Path::new(&path))?;
    eprintln!("load_ms={}", start.elapsed().as_millis());
    for line in io::stdin().lock().lines() {
        let text = line.map_err(|e| e.to_string())?;
        let start = Instant::now();
        let output = tagger.clean(&text, &terms, &[], None)?;
        println!("{}\t{}", start.elapsed().as_micros(), output);
    }
    Ok(())
}
