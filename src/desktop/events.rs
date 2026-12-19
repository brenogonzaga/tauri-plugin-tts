use std::sync::mpsc::{channel, Sender};
use tauri::{AppHandle, Emitter, Runtime};

use crate::models::TtsEventPayload;

pub const START: &str = "speech:start";
pub const FINISH: &str = "speech:finish";
pub const CANCEL: &str = "speech:cancel";
pub const ERROR: &str = "speech:error";

/// Emits lifecycle events as `tts://<name>`, in order, from a thread of its own.
///
/// They are reported while the engine is locked, and a Rust listener runs on the thread that
/// emits: one that answers an event by speaking would deadlock.
#[derive(Clone)]
pub struct EventEmitter(Sender<TtsEventPayload>);

impl EventEmitter {
    pub fn new<R: Runtime>(app: AppHandle<R>) -> Self {
        let (sender, receiver) = channel::<TtsEventPayload>();
        std::thread::spawn(move || {
            for payload in receiver {
                let name = format!("tts://{}", payload.event_type);
                if let Err(e) = app.emit(&name, payload) {
                    log::warn!("failed to emit {name}: {e}");
                }
            }
        });
        Self(sender)
    }

    pub fn emit(&self, name: &str, id: Option<String>) {
        self.send(TtsEventPayload {
            event_type: name.to_string(),
            id,
            ..Default::default()
        });
    }

    pub fn emit_error(&self, error: String) {
        self.send(TtsEventPayload {
            event_type: ERROR.to_string(),
            error: Some(error),
            ..Default::default()
        });
    }

    fn send(&self, payload: TtsEventPayload) {
        // The thread only ends with the process.
        let _ = self.0.send(payload);
    }
}
