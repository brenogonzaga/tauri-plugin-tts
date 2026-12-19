//! Voice selection, filtering and caching.

use std::sync::RwLock;
use std::time::{Duration, Instant};

use crate::models::Voice;

const CACHE_TTL: Duration = Duration::from_secs(60);

/// The ID of the voice a request that names none is spoken with, when the platform can tell.
/// Speech-dispatcher cannot: there the engine stays with the last voice it was given.
#[cfg(not(target_os = "macos"))]
pub fn system_default(engine: &tts::Tts) -> Option<String> {
    engine.voice().ok().flatten().map(|voice| voice.id())
}

#[cfg(target_os = "macos")]
pub fn system_default(_engine: &tts::Tts) -> Option<String> {
    system_voice(None)
}

/// The voice the user prefers for `language`, when the platform can tell. The first one
/// installed may be a novelty voice or speak another dialect.
fn preferred(language: &str) -> Option<String> {
    #[cfg(target_os = "macos")]
    return system_voice(Some(language));
    #[cfg(not(target_os = "macos"))]
    {
        let _ = language;
        None
    }
}

#[cfg(target_os = "macos")]
fn system_voice(language: Option<&str>) -> Option<String> {
    use objc2::{class, msg_send, rc::Retained, runtime::AnyObject};
    use objc2_foundation::NSString;

    let language = language.map(NSString::from_str);
    // SAFETY: both selectors exist since macOS 10.14, return autoreleased objects and have no
    // thread requirements.
    let id: Retained<NSString> = unsafe {
        let voice: Option<Retained<AnyObject>> = msg_send![
            class!(AVSpeechSynthesisVoice),
            voiceWithLanguage: language.as_deref()
        ];
        msg_send![&voice?, identifier]
    };
    Some(id.to_string())
}

/// Whether `filter` names `language` or one of its parents: both `pt` and `pt-BR` match a
/// `pt-BR` voice, while `US` does not match `en-US` and `fi` does not match `fil-PH`.
pub fn language_matches(language: &str, filter: &str) -> bool {
    let normalized = |tag: &str| tag.to_lowercase().replace('_', "-");
    normalized(language)
        .strip_prefix(&normalized(filter))
        .is_some_and(|rest| rest.is_empty() || rest.starts_with('-'))
}

/// Applies the optional locale filter using the same rule `speak` uses to resolve a
/// `language` to a voice.
pub fn filter_by_language(voices: &[Voice], filter: Option<&str>) -> Vec<Voice> {
    voices
        .iter()
        .filter(|voice| match filter {
            Some(filter) => language_matches(&voice.language, filter),
            None => true,
        })
        .cloned()
        .collect()
}

/// What speaks a request: a voice, or the system default without one, and a warning when that
/// is not what was asked for.
#[derive(Debug, PartialEq, Eq)]
pub struct Selection {
    pub voice_id: Option<String>,
    pub warning: Option<String>,
}

/// An installed `voice_id` wins, otherwise a voice of `language` speaks.
pub fn select(voices: &[Voice], voice_id: Option<&str>, language: Option<&str>) -> Selection {
    select_preferring(voices, voice_id, language, preferred)
}

fn select_preferring(
    voices: &[Voice],
    voice_id: Option<&str>,
    language: Option<&str>,
    preferred: impl Fn(&str) -> Option<String>,
) -> Selection {
    if let Some(id) = voice_id.filter(|id| voices.iter().any(|voice| voice.id == *id)) {
        return Selection {
            voice_id: Some(id.to_string()),
            warning: None,
        };
    }

    let spoken = language.and_then(|language| {
        let matching = filter_by_language(voices, Some(language));
        let preferred = preferred(language);
        matching
            .iter()
            .find(|voice| Some(&voice.id) == preferred.as_ref())
            .or(matching.first())
            .map(|voice| voice.id.clone())
    });
    let warning = match (voice_id, language, &spoken) {
        (Some(id), _, Some(spoken)) => {
            Some(format!("Voice '{id}' not found, using '{spoken}' instead"))
        }
        (Some(id), _, None) => Some(voice_not_found(id)),
        (None, Some(language), None) => Some(format!(
            "Language '{language}' has no installed voice, using the default voice"
        )),
        _ => None,
    };
    Selection {
        voice_id: spoken,
        warning,
    }
}

pub fn voice_not_found(id: &str) -> String {
    format!("Voice '{id}' not found, using the default voice")
}

/// Time-limited cache of the engine's voice list, which is expensive to enumerate.
#[derive(Default)]
pub struct VoiceCache(RwLock<Option<(Vec<Voice>, Instant)>>);

impl VoiceCache {
    pub fn get(&self) -> Option<Vec<Voice>> {
        let entry = self.0.read().ok()?;
        let (voices, cached_at) = entry.as_ref()?;
        (cached_at.elapsed() < CACHE_TTL).then(|| voices.clone())
    }

    /// Stores `voices`, ignoring an empty list: speech-dispatcher reports no voices while it
    /// is still starting, and caching that blanks out `getVoices` for a full TTL after the
    /// daemon is ready.
    pub fn store(&self, voices: &[Voice]) {
        if voices.is_empty() {
            return;
        }
        if let Ok(mut entry) = self.0.write() {
            *entry = Some((voices.to_vec(), Instant::now()));
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn voices(languages: &[&str]) -> Vec<Voice> {
        languages
            .iter()
            .map(|language| Voice {
                id: (*language).into(),
                name: (*language).into(),
                language: (*language).into(),
            })
            .collect()
    }

    fn ids(voices: &[Voice]) -> Vec<&str> {
        voices.iter().map(|voice| voice.id.as_str()).collect()
    }

    #[test]
    fn a_filter_matches_bare_and_full_locale_tags() {
        assert!(language_matches("pt-BR", "pt"));
        assert!(language_matches("pt-BR", "pt-BR"));
        assert!(language_matches("pt-BR", "PT-br"));
        assert!(!language_matches("en-US", "pt"));
        assert!(language_matches("pt-BR", "pt_BR"));
        assert!(!language_matches("pt-BR", "pt-PT"));
        assert!(!language_matches("fil-PH", "fi"));
    }

    /// `getVoices` must select exactly what `speak({ language })` would have picked.
    #[test]
    fn filtering_matches_by_prefix_not_substring() {
        let voices = voices(&["en-US", "pt-BR", "pt-PT"]);

        assert_eq!(ids(&filter_by_language(&voices, None)).len(), 3);
        assert_eq!(
            ids(&filter_by_language(&voices, Some("pt"))),
            ["pt-BR", "pt-PT"]
        );
        assert_eq!(ids(&filter_by_language(&voices, Some("pt-BR"))), ["pt-BR"]);
        assert!(filter_by_language(&voices, Some("US")).is_empty());
    }

    fn assert_selects(
        (voice_id, language): (Option<&str>, Option<&str>),
        (spoken, warning): (Option<&str>, Option<&str>),
    ) {
        let voices = voices(&["en-AU", "en-US", "pt-PT", "pt-BR"]);
        let preferred = |language: &str| match language {
            "en" | "en-ZZ" => Some("en-US".to_string()),
            _ => None,
        };
        let selection = select_preferring(&voices, voice_id, language, preferred);
        assert_eq!(selection.voice_id.as_deref(), spoken);
        match warning {
            Some(part) => assert!(selection.warning.unwrap().contains(part)),
            None => assert_eq!(selection.warning, None),
        }
    }

    #[test]
    fn an_installed_voice_wins_over_the_language() {
        assert_selects((Some("pt-BR"), Some("en-US")), (Some("pt-BR"), None));
        assert_selects((None, None), (None, None));
    }

    #[test]
    fn a_language_is_spoken_by_the_voice_preferred_for_it_or_else_the_first() {
        assert_selects((None, Some("en")), (Some("en-US"), None));
        assert_selects((None, Some("en-AU")), (Some("en-AU"), None));
        assert_selects((None, Some("pt")), (Some("pt-PT"), None));
    }

    /// macOS answers with an American voice when it has none for a region.
    #[test]
    fn a_preferred_voice_of_another_language_is_not_used() {
        assert_selects((None, Some("en-ZZ")), (None, Some("'en-ZZ'")));
        assert_selects((None, Some("ja")), (None, Some("'ja'")));
    }

    #[test]
    fn a_missing_voice_is_replaced_by_one_of_the_language() {
        assert_selects(
            (Some("gone"), Some("en")),
            (Some("en-US"), Some("'gone' not found, using 'en-US'")),
        );
        assert_selects((Some("gone"), Some("ja")), (None, Some("default voice")));
        assert_selects((Some("gone"), None), (None, Some("default voice")));
    }

    #[cfg(target_os = "macos")]
    #[test]
    fn macos_knows_the_voice_of_a_language() {
        assert!(preferred("en-US").is_some());
        assert_eq!(preferred("xx"), None);
    }

    #[test]
    fn the_cache_returns_what_was_stored() {
        let cache = VoiceCache::default();
        assert_eq!(cache.get(), None);

        let voices = voices(&["en-US"]);
        cache.store(&voices);
        assert_eq!(cache.get(), Some(voices));
    }

    /// An engine that is still starting reports no voices; caching that would blank out
    /// `getVoices` for the whole TTL.
    #[test]
    fn an_empty_list_is_never_cached() {
        let cache = VoiceCache::default();
        cache.store(&[]);
        assert_eq!(cache.get(), None);

        let voices = voices(&["en-US"]);
        cache.store(&voices);
        cache.store(&[]);
        assert_eq!(cache.get(), Some(voices));
    }
}
