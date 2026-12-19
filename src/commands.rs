use tauri::{command, AppHandle, Runtime};

use crate::models::*;
use crate::{Error, Result, Tts, TtsExt};

/// Runs `work` on the main thread: `AVSpeechSynthesizer` expects it, and it is where its
/// callbacks arrive.
#[cfg(target_os = "macos")]
async fn run<R, T, F>(app: AppHandle<R>, work: F) -> Result<T>
where
    R: Runtime,
    T: Send + 'static,
    F: FnOnce(&Tts<R>) -> Result<T> + Send + 'static,
{
    let (sender, mut receiver) = tauri::async_runtime::channel(1);
    let main = app.clone();
    app.run_on_main_thread(move || {
        let _ = sender.try_send(work(main.tts()));
    })
    .map_err(|e| Error::OperationFailed(format!("could not reach the main thread: {e}")))?;

    receiver
        .recv()
        .await
        .ok_or_else(|| Error::OperationFailed("command did not complete".into()))?
}

/// Runs `work` on a blocking-friendly thread: a mobile engine that is still starting answers
/// late, and waiting for it here would stall every plugin in the app.
#[cfg(not(target_os = "macos"))]
async fn run<R, T, F>(app: AppHandle<R>, work: F) -> Result<T>
where
    R: Runtime,
    T: Send + 'static,
    F: FnOnce(&Tts<R>) -> Result<T> + Send + 'static,
{
    tauri::async_runtime::spawn_blocking(move || work(app.tts()))
        .await
        .map_err(|e| Error::OperationFailed(format!("command did not complete: {e}")))?
}

#[command]
pub(crate) async fn speak<R: Runtime>(
    app: AppHandle<R>,
    payload: SpeakRequest,
) -> Result<SpeakResponse> {
    run(app, move |tts| tts.speak(payload)).await
}

#[command]
pub(crate) async fn stop<R: Runtime>(app: AppHandle<R>) -> Result<StopResponse> {
    run(app, |tts| tts.stop()).await
}

#[command]
pub(crate) async fn get_voices<R: Runtime>(
    app: AppHandle<R>,
    payload: GetVoicesRequest,
) -> Result<GetVoicesResponse> {
    run(app, move |tts| tts.get_voices(payload)).await
}

#[command]
pub(crate) async fn is_speaking<R: Runtime>(app: AppHandle<R>) -> Result<IsSpeakingResponse> {
    run(app, |tts| tts.is_speaking()).await
}

#[command]
pub(crate) async fn is_initialized<R: Runtime>(app: AppHandle<R>) -> Result<IsInitializedResponse> {
    run(app, |tts| tts.is_initialized()).await
}

#[command]
pub(crate) async fn preview_voice<R: Runtime>(
    app: AppHandle<R>,
    payload: PreviewVoiceRequest,
) -> Result<SpeakResponse> {
    run(app, move |tts| tts.preview_voice(payload)).await
}

/// iOS only; desktop and Android answer with `success: false` and a reason.
#[command]
pub(crate) async fn pause_speaking<R: Runtime>(app: AppHandle<R>) -> Result<PauseResumeResponse> {
    run(app, |tts| tts.pause_speaking()).await
}

#[command]
pub(crate) async fn resume_speaking<R: Runtime>(app: AppHandle<R>) -> Result<PauseResumeResponse> {
    run(app, |tts| tts.resume_speaking()).await
}

/// Mobile only; a no-op on desktop, which has no background state.
#[command]
pub(crate) async fn set_background_behavior<R: Runtime>(
    app: AppHandle<R>,
    payload: SetBackgroundBehaviorRequest,
) -> Result<SetBackgroundBehaviorResponse> {
    run(app, move |tts| tts.set_background_behavior(payload)).await
}

/// Does nothing: events have flowed since the plugin was initialized. Versions of the
/// JavaScript API up to 0.2.1 call it.
#[command]
pub(crate) async fn register_listener() {}
