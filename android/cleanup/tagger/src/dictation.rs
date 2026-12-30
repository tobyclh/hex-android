mod english_casing;
mod screen_vocabulary;
#[allow(dead_code)] // the desktop vocabulary editor also uses this module
mod short_terms;

// Android supplies its active vocabulary and field terms directly. There is
// no desktop vocabulary store or desktop settings database in an IME.
mod vocabulary {
    pub struct VocabularyEntry {
        pub term: String,
    }
    pub fn entries() -> Vec<VocabularyEntry> {
        Vec::new()
    }
    pub fn merged<'a>(
        active: &'a [VocabularyEntry],
        _: &[VocabularyEntry],
    ) -> &'a [VocabularyEntry] {
        active
    }
}

pub mod cleanup {
    mod guard;
    pub mod v2;
    mod stage {
        pub enum Skip {
            Failed(String),
        }
    }
}
