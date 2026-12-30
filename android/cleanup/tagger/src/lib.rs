//! Desktop Hex's cleanup tagger for the Android keyboard.
mod app_settings {
    #[derive(PartialEq)]
    pub enum DictationStyle {
        Verbatim,
    }
}

mod dictation {
    include!(concat!(env!("OUT_DIR"), "/dictation.rs"));
}

pub use dictation::cleanup::v2::Tagger;

#[cfg(target_os = "android")]
mod android;
