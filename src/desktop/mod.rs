mod events;
mod scale;
mod utterance;
mod voice;

use std::marker::PhantomData;
use std::sync::{Arc, Mutex};

use serde::de::DeserializeOwned;
use tauri::{plugin::PluginApi, AppHandle, Runtime};
use tts::{Tts as Engine, UtteranceId};

use crate::models::*;
use crate::validation::{named, ValidatedSpeakRequest, PITCH_RANGE, RATE_RANGE};
use crate::{Error, Result};

use events::EventEmitter;
use utterance::Utterances;
use voice::VoiceCache;

pub fn init<R: Runtime, C: DeserializeOwned>(
    app: &AppHandle<R>,
    _api: PluginApi<R, C>,
) -> Result<Tts<R>> {
    let emitter = EventEmitter::new(app.clone());
    let utterances = Arc::new(Utterances::default());

    // A missing system synthesizer — most often no speech-dispatcher on Linux — must not
    // take the host application down with it.
    let engine = Engine::default().map_err(|e| {
        let reason = unavailable_reason(e);
        log::warn!("TTS plugin loaded in a degraded state: {reason}");
        reason
    });
    if let Ok(engine) = &engine {
        register_callbacks(engine, &emitter, &utterances);
    }

    Ok(Tts {
        default_voice: engine.as_ref().ok().and_then(voice::system_default),
        engine: engine.map(Mutex::new),
        emitter,
        utterances,
        voices: VoiceCache::default(),
        _runtime: PhantomData,
    })
}

fn register_callbacks(engine: &Engine, emitter: &EventEmitter, utterances: &Arc<Utterances>) {
    let reporter = |event: &'static str, is_news: fn(&Utterances, &str) -> bool| {
        let (emitter, utterances) = (emitter.clone(), Arc::clone(utterances));
        Some(Box::new(move |handle: UtteranceId| {
            let id = utterances.id_of(&handle);
            if is_news(&utterances, &id) {
                emitter.emit(event, Some(id));
            }
        }) as Box<dyn FnMut(UtteranceId)>)
    };

    for registered in [
        engine.on_utterance_begin(reporter(events::START, Utterances::begin)),
        engine.on_utterance_end(reporter(events::FINISH, Utterances::end)),
        engine.on_utterance_stop(reporter(events::CANCEL, Utterances::end)),
    ] {
        if let Err(e) = registered {
            log::warn!("this TTS engine does not report when speech starts and ends: {e:?}");
        }
    }
}

fn unavailable_reason(e: tts::Error) -> String {
    #[cfg(target_os = "linux")]
    {
        let message = e.to_string();
        if message.contains("speech-dispatcher") || message.contains("Speech Dispatcher") {
            return "Speech Dispatcher not available. Please install it:\n\
                Ubuntu/Debian: sudo apt install speech-dispatcher\n\
                Fedora: sudo dnf install speech-dispatcher\n\
                Arch: sudo pacman -S speech-dispatcher"
                .to_string();
        }
    }
    format!("TTS engine unavailable: {e}")
}

/// Access to the TTS API.
pub struct Tts<R: Runtime> {
    /// Or why there is none, which every command then answers with.
    engine: std::result::Result<Mutex<Engine>, String>,
    default_voice: Option<String>,
    emitter: EventEmitter,
    utterances: Arc<Utterances>,
    voices: VoiceCache,
    _runtime: PhantomData<fn() -> R>,
}

impl<R: Runtime> Tts<R> {
    fn with_engine<T>(&self, f: impl FnOnce(&mut Engine) -> Result<T>) -> Result<T> {
        let engine = self
            .engine
            .as_ref()
            .map_err(|reason| Error::OperationFailed(reason.clone()))?;
        let mut engine = engine.lock().map_err(|_| Error::MutexPoisoned)?;
        f(&mut engine)
    }

    pub fn speak(&self, payload: SpeakRequest) -> Result<SpeakResponse> {
        let request = payload.validate()?;

        self.with_engine(|engine| {
            let warning = self.choose_voice(engine, &request)?;
            apply_parameters(engine, &request);
            if request.queue_mode == QueueMode::Flush {
                self.silence(engine)?;
            }

            let handle = engine.speak(&request.text, false)?;
            let utterance_id = handle.map(|handle| self.utterances.id_of(&handle));
            let has_begun = match &utterance_id {
                Some(id) => self.utterances.add(id.clone()),
                // An engine without handles has no callbacks either, so it never says.
                None => true,
            };
            if has_begun {
                self.emitter.emit(events::START, utterance_id.clone());
            }

            Ok(SpeakResponse {
                success: true,
                warning,
                utterance_id,
            })
        })
        .inspect_err(|e| self.emitter.emit_error(e.to_string()))
    }

    /// Points the engine at the voice the request asks for, or back at the system default:
    /// the engine keeps whatever was set last. Returns a warning when that voice is missing.
    fn choose_voice(
        &self,
        engine: &mut Engine,
        request: &ValidatedSpeakRequest,
    ) -> Result<Option<String>> {
        let voice::Selection {
            voice_id,
            mut warning,
        } = voice::select(
            &self.installed_voices(engine)?,
            request.voice_id.as_deref(),
            request.language.as_deref(),
        );

        if let Some(id) = &voice_id {
            if set_voice(engine, id) {
                return Ok(warning);
            }
            // Removed since the voices were listed.
            warning = Some(voice::voice_not_found(id));
        }
        if let Some(default) = &self.default_voice {
            set_voice(engine, default);
        }
        Ok(warning)
    }

    fn silence(&self, engine: &mut Engine) -> Result<()> {
        #[cfg(target_os = "macos")]
        if !self.utterances.is_empty() {
            wait_until_stoppable(engine);
        }
        engine.stop()?;

        // Not every engine reports each utterance of a queue it was told to drop.
        for id in self.utterances.drain() {
            self.emitter.emit(events::CANCEL, Some(id));
        }
        Ok(())
    }

    pub fn stop(&self) -> Result<StopResponse> {
        self.with_engine(|engine| self.silence(engine))?;
        Ok(StopResponse { success: true })
    }

    pub fn get_voices(&self, payload: GetVoicesRequest) -> Result<GetVoicesResponse> {
        let voices = self.with_engine(|engine| self.installed_voices(engine))?;

        Ok(GetVoicesResponse {
            voices: voice::filter_by_language(&voices, named(&payload.language).as_deref()),
        })
    }

    fn installed_voices(&self, engine: &Engine) -> Result<Vec<Voice>> {
        if let Some(cached) = self.voices.get() {
            return Ok(cached);
        }

        let voices: Vec<Voice> = engine
            .voices()?
            .into_iter()
            .map(|voice| Voice {
                id: voice.id().to_string(),
                name: voice.name().to_string(),
                language: voice.language().to_string(),
            })
            .collect();

        self.voices.store(&voices);
        Ok(voices)
    }

    pub fn is_speaking(&self) -> Result<IsSpeakingResponse> {
        self.with_engine(|engine| {
            Ok(IsSpeakingResponse {
                // The engine only counts an utterance from the moment it starts.
                speaking: !self.utterances.is_empty() || engine.is_speaking()?,
            })
        })
    }

    pub fn is_initialized(&self) -> Result<IsInitializedResponse> {
        Ok(IsInitializedResponse {
            initialized: self.engine.is_ok(),
            voice_count: self
                .get_voices(GetVoicesRequest { language: None })
                .map(|response| response.voices.len() as u32)
                .unwrap_or(0),
        })
    }

    pub fn preview_voice(&self, payload: PreviewVoiceRequest) -> Result<SpeakResponse> {
        payload.validate()?;

        // Unlike speak(), no fallback: hearing this exact voice is the point of the call.
        let installed = self.with_engine(|engine| self.installed_voices(engine))?;
        if !installed.iter().any(|voice| voice.id == payload.voice_id) {
            return Ok(SpeakResponse {
                success: false,
                warning: Some(format!("Voice '{}' not found", payload.voice_id)),
                utterance_id: None,
            });
        }

        self.speak(SpeakRequest {
            text: payload.sample_text().to_string(),
            language: None,
            voice_id: Some(payload.voice_id),
            rate: 1.0,
            pitch: 1.0,
            volume: 1.0,
            queue_mode: QueueMode::Flush,
        })
    }

    pub fn pause_speaking(&self) -> Result<PauseResumeResponse> {
        Ok(unsupported("Pause is not supported on desktop platform"))
    }

    pub fn resume_speaking(&self) -> Result<PauseResumeResponse> {
        Ok(unsupported("Resume is not supported on desktop platform"))
    }

    /// Desktop has no background state, so this succeeds without doing anything.
    pub fn set_background_behavior(
        &self,
        _payload: SetBackgroundBehaviorRequest,
    ) -> Result<SetBackgroundBehaviorResponse> {
        Ok(SetBackgroundBehaviorResponse { success: true })
    }
}

/// Selection happens over the cached voice list, but the engine only accepts its own voice
/// type, so the chosen ID is resolved once more against the live list.
fn set_voice(engine: &mut Engine, id: &str) -> bool {
    let voices = engine.voices().unwrap_or_default();
    voices
        .iter()
        .find(|voice| voice.id() == id)
        .is_some_and(|voice| engine.set_voice(voice).is_ok())
}

fn apply_parameters(engine: &mut Engine, request: &ValidatedSpeakRequest) {
    // AVFoundation's rate ends at 1.0; the engine reports 2.0, which sounds the same.
    let max_rate = if cfg!(target_os = "macos") {
        1.0
    } else {
        engine.max_rate()
    };

    // All three are set every time: the engine keeps whatever was last set, so skipping
    // one leaks the previous utterance's value into this one.
    let _ = engine.set_rate(scale::anchored_at_normal(
        request.rate,
        RATE_RANGE,
        (engine.min_rate(), engine.normal_rate(), max_rate),
    ));
    let _ = engine.set_pitch(scale::anchored_at_normal(
        request.pitch,
        PITCH_RANGE,
        (
            engine.min_pitch(),
            engine.normal_pitch(),
            engine.max_pitch(),
        ),
    ));
    let _ = engine.set_volume(scale::across_range(
        request.volume,
        engine.min_volume(),
        engine.max_volume(),
    ));
}

/// `AVSpeechSynthesizer` ignores a stop until it starts on what it was handed, which takes it
/// 2 to 15 ms. Without this wait, the utterance that was just stopped or replaced is spoken.
#[cfg(target_os = "macos")]
fn wait_until_stoppable(engine: &Engine) {
    use std::time::{Duration, Instant};

    let deadline = Instant::now() + Duration::from_millis(100);
    while !engine.is_speaking().unwrap_or(true) && Instant::now() < deadline {
        std::thread::sleep(Duration::from_millis(1));
    }
}

fn unsupported(reason: &str) -> PauseResumeResponse {
    PauseResumeResponse {
        success: false,
        reason: Some(reason.to_string()),
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    /// The reason has to survive into the message: it is all the caller gets once the plugin
    /// loads without an engine.
    #[test]
    fn the_unavailable_reason_keeps_the_underlying_error() {
        let reason = unavailable_reason(tts::Error::UnsupportedFeature);
        assert!(reason.contains("Unsupported feature"), "{reason}");
    }

    #[test]
    fn pause_and_resume_report_why_they_did_nothing() {
        for response in [
            unsupported("Pause is not supported on desktop platform"),
            unsupported("Resume is not supported on desktop platform"),
        ] {
            assert!(!response.success);
            assert!(response.reason.is_some());
        }
    }
}
