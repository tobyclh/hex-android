// Compile desktop sources unchanged, with the same module paths. The desktop
// crate itself also links the GUI and its capture and transcription backends.
use std::path::{Path, PathBuf};
use std::{env, fs, io};
use syn::spanned::Spanned;

// These desktop files also start GUI/accessibility workers or load the
// old schema-2 model. Import just the pure items by name. Fail the build
// on upstream drift instead of maintaining Android copies of their rules.
fn select(src: &Path, out: &Path, file: &str, names: &[&str]) -> io::Result<()> {
    let path = src.join(file);
    println!("cargo:rerun-if-changed={}", path.display());
    let text = fs::read_to_string(&path)?;
    let source = syn::parse_file(&text).map_err(io::Error::other)?;
    let items = source
        .items
        .into_iter()
        .filter(|item| {
            let id = match item {
                syn::Item::Const(c) => &c.ident,
                syn::Item::Fn(f) => &f.sig.ident,
                _ => return false,
            };
            names.iter().any(|name| id == name)
        })
        .map(|item| &text[item.span().byte_range()])
        .collect::<Vec<_>>();
    assert_eq!(items.len(), names.len(), "check the desktop API in {file}");
    fs::write(out.join(file), items.join("\n"))
}

fn main() -> io::Result<()> {
    if env::var_os("CARGO_CFG_TARGET_OS").is_some_and(|os| os == "android") {
        println!("cargo:rerun-if-changed=src/thread_name.c");
        cc::Build::new()
            .file("src/thread_name.c")
            .flag("-fvisibility=hidden")
            .compile("thread_name");
        println!("cargo:rustc-link-arg=-Wl,--wrap=prctl");
        println!("cargo:rustc-link-arg=-Wl,-z,max-page-size=16384");
    }
    let src = Path::new("../../../src/dictation");
    let out = PathBuf::from(env::var_os("OUT_DIR").unwrap());
    let copy = |from: &Path, to: &str| -> io::Result<()> {
        println!("cargo:rerun-if-changed={}", from.display());
        let file = out.join(to);
        fs::create_dir_all(file.parent().unwrap())?;
        fs::copy(from, file)?;
        Ok(())
    };
    copy(&src.join("english_casing.rs"), "english_casing.rs")?;
    copy(&src.join("short_terms.rs"), "short_terms.rs")?;
    copy(&src.join("cleanup/guard.rs"), "cleanup/guard.rs")?;
    for name in [
        "atoms",
        "bpe",
        "clock",
        "crf",
        "decode",
        "itn",
        "itn/code",
        "itn/time",
        "post",
        "post/dev_itn",
        "safety",
        "v3",
        "v3/config",
        "v3/render",
        "v3/runtime",
    ] {
        let path = format!("cleanup/v2/{name}.rs");
        copy(&src.join(&path), &path)?;
    }
    copy(
        &src.join("cleanup/v2/onnx/model.rs"),
        "cleanup/v2/onnx/model.rs",
    )?;
    select(
        src,
        &out,
        "screen_vocabulary.rs",
        &[
            "MAX_CHARS",
            "KEBAB_NUMBER_WORDS",
            "KEBAB_PREFIX_STOPLIST",
            "KEBAB_SUFFIX_STOPLIST",
            "is_technical_kebab",
        ],
    )?;
    select(src, &out, "cleanup/v2/runtime.rs", &["WARM_UP"])?;
    select(src, &out, "cleanup/v2/pipeline.rs", &["finish"])?;
    copy(Path::new("src/onnx.rs"), "cleanup/v2/onnx.rs")?;
    copy(Path::new("src/desktop.rs"), "cleanup/v2.rs")?;
    copy(Path::new("src/dictation.rs"), "dictation.rs")
}
