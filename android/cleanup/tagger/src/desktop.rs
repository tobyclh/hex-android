mod atoms;
mod bpe;
mod clock;
mod crf;
#[allow(dead_code)] // shared action types and schema, also supports legacy schema 2
mod decode;
mod itn;
mod onnx;
mod post;
mod runtime;
mod safety;
mod v3;

mod pipeline {
    use super::post;
    include!(concat!(env!("OUT_DIR"), "/cleanup/v2/pipeline.rs"));
}

use super::{guard::ProtectedTerms, stage::Skip};
use crate::dictation::{english_casing, vocabulary::VocabularyEntry};
use atoms::Atoms;
use std::path::Path;
use std::time::Instant;
use v3::{config::Asr, runtime::Runtime};

pub struct Tagger(Runtime);

impl Tagger {
    pub fn workers() -> usize {
        onnx::workers()
    }

    pub fn load(folder: &Path) -> Result<Self, String> {
        Runtime::load(folder)
            .map(Self)
            .map_err(|Skip::Failed(error)| error)
    }

    pub fn clean(
        &self,
        text: &str,
        terms: &[String],
        fields: &[String],
        deadline: Option<Instant>,
    ) -> Result<String, String> {
        let saved = terms.iter().map(String::as_str);
        let screen = fields.iter().map(String::as_str);
        let protected = ProtectedTerms::new(saved.clone().chain(screen.clone()));
        let compounds = if fields.is_empty() {
            post::CompoundVocabulary::new(saved)
        } else {
            post::CompoundVocabulary::with_screen(saved, screen)
        };
        let mut lines = Vec::new();
        for line in text.split('\n') {
            let atoms = Atoms::new(line);
            if atoms.items.is_empty() {
                lines.push(line.to_owned());
                continue;
            }
            let asr = Asr::Qwen3;
            let scores = self.0.score(&atoms.model_words(), asr, false, deadline)?;
            let (rendered, _, _) = v3::decode(&atoms, &scores, &self.0.config, asr, &protected)?;
            lines.push(compounds.join(&rendered));
        }
        let result = pipeline::finish(&lines.join("\n"));
        let vocabulary = terms
            .iter()
            .cloned()
            .map(|term| VocabularyEntry { term })
            .collect::<Vec<_>>();
        Ok(english_casing::apply_if(
            &result,
            "en",
            None,
            false,
            &vocabulary,
            fields,
        ))
    }
}
