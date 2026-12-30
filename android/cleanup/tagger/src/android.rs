use crate::Tagger;
use jni::JNIEnv;
use jni::objects::{JObject, JString};
use jni::sys::{jboolean, jint, jstring};
use std::panic::{AssertUnwindSafe, catch_unwind};
use std::path::Path;
use std::ptr;
use std::sync::Mutex;
use std::time::{Duration, Instant};

// Load and unload happen off the IME and ASR threads. A preview never
// waits behind either operation. No Java objects or transcript are retained.
static MODEL: Mutex<Option<Tagger>> = Mutex::new(None);

#[unsafe(no_mangle)]
pub extern "system" fn Java_ly_anoma_hex_speech_DesktopTagger_workers(
    _: JNIEnv,
    _: JObject,
) -> jint {
    Tagger::workers() as jint
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_ly_anoma_hex_speech_DesktopTagger_prepare(
    mut env: JNIEnv,
    _: JObject,
    folder: JString,
) -> jboolean {
    catch_unwind(AssertUnwindSafe(|| {
        let path: String = env.get_string(&folder).ok()?.into();
        let mut model = MODEL.lock().ok()?;
        if model.is_none() {
            *model = Some(Tagger::load(Path::new(&path)).ok()?);
        }
        Some(())
    }))
    .ok()
    .flatten()
    .is_some()
    .into()
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_ly_anoma_hex_speech_DesktopTagger_clean(
    mut env: JNIEnv,
    _: JObject,
    input: JString,
    terms: JString,
    fields: JString,
    budget_ms: jint,
) -> jstring {
    catch_unwind(AssertUnwindSafe(|| {
        let deadline = Instant::now() + Duration::from_millis(budget_ms.clamp(1, 1000) as u64);
        let model = MODEL.try_lock().ok()?;
        let text: String = env.get_string(&input).ok()?.into();
        let terms: String = env.get_string(&terms).ok()?.into();
        let fields: String = env.get_string(&fields).ok()?.into();
        let saved = terms.lines().map(str::to_owned).collect::<Vec<_>>();
        let hints = fields.lines().map(str::to_owned).collect::<Vec<_>>();
        let result = model
            .as_ref()?
            .clean(&text, &saved, &hints, Some(deadline))
            .ok()?;
        Some(env.new_string(result).ok()?.into_raw())
    }))
    .ok()
    .flatten()
    .unwrap_or(ptr::null_mut())
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_ly_anoma_hex_speech_DesktopTagger_release(_: JNIEnv, _: JObject) {
    let _ = catch_unwind(|| {
        if let Ok(mut model) = MODEL.lock() {
            *model = None;
        }
    });
}
