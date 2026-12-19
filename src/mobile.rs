use serde::de::DeserializeOwned;
use serde::Serialize;
use serde_json::{json, Value};
use tauri::{
    ipc::{Channel, InvokeResponseBody},
    plugin::{PluginApi, PluginHandle},
    AppHandle, Emitter, Runtime,
};

use crate::models::*;
use crate::validation::named;
use crate::Result;

#[cfg(target_os = "ios")]
tauri::ios_plugin_binding!(init_plugin_tts);

pub fn init<R: Runtime, C: DeserializeOwned>(
    app: &AppHandle<R>,
    api: PluginApi<R, C>,
) -> Result<Tts<R>> {
    #[cfg(target_os = "android")]
    let handle = api.register_android_plugin("com.tts", "TtsPlugin")?;
    #[cfg(target_os = "ios")]
    let handle = api.register_ios_plugin(init_plugin_tts)?;

    let app = app.clone();
    let relay = Channel::<Value>::new(move |body| {
        match decode_event(&body) {
            Ok(event) => {
                let _ = app.emit(&format!("tts://{}", event.event_type), event);
            }
            Err(e) => log::warn!("dropped a malformed TTS event: {e}"),
        }
        Ok(())
    });
    handle.run_mobile_plugin::<Value>("setupEventRelay", json!({ "channel": relay }))?;

    Ok(Tts(handle))
}

fn decode_event(body: &InvokeResponseBody) -> serde_json::Result<TtsEventPayload> {
    match body {
        InvokeResponseBody::Json(json) => serde_json::from_str(json),
        InvokeResponseBody::Raw(bytes) => serde_json::from_slice(bytes),
    }
}

/// Access to the TTS API.
pub struct Tts<R: Runtime>(PluginHandle<R>);

impl<R: Runtime> Tts<R> {
    pub fn speak(&self, payload: SpeakRequest) -> Result<SpeakResponse> {
        self.invoke("speak", SpeakRequest::from(payload.validate()?))
    }

    pub fn stop(&self) -> Result<StopResponse> {
        self.invoke("stop", ())
    }

    pub fn get_voices(&self, payload: GetVoicesRequest) -> Result<GetVoicesResponse> {
        let language = named(&payload.language);
        self.invoke("getVoices", GetVoicesRequest { language })
    }

    pub fn is_speaking(&self) -> Result<IsSpeakingResponse> {
        self.invoke("isSpeaking", ())
    }

    pub fn is_initialized(&self) -> Result<IsInitializedResponse> {
        self.invoke("isInitialized", ())
    }

    pub fn pause_speaking(&self) -> Result<PauseResumeResponse> {
        self.invoke("pauseSpeaking", ())
    }

    pub fn resume_speaking(&self) -> Result<PauseResumeResponse> {
        self.invoke("resumeSpeaking", ())
    }

    pub fn preview_voice(&self, payload: PreviewVoiceRequest) -> Result<SpeakResponse> {
        payload.validate()?;
        let text = Some(payload.sample_text().to_string());
        self.invoke("previewVoice", PreviewVoiceRequest { text, ..payload })
    }

    pub fn set_background_behavior(
        &self,
        payload: SetBackgroundBehaviorRequest,
    ) -> Result<SetBackgroundBehaviorResponse> {
        self.invoke("setBackgroundBehavior", payload)
    }

    fn invoke<A: Serialize, T: DeserializeOwned>(&self, command: &str, args: A) -> Result<T> {
        self.0.run_mobile_plugin(command, args).map_err(Into::into)
    }
}
