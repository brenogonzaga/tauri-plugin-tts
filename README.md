# Tauri Plugin TTS (Text-to-Speech)

[![CI](https://img.shields.io/github/actions/workflow/status/brenogonzaga/tauri-plugin-tts/ci.yml?branch=main&style=flat-square&logo=github&label=CI)](https://github.com/brenogonzaga/tauri-plugin-tts/actions/workflows/ci.yml)
[![Crates.io](https://img.shields.io/crates/v/tauri-plugin-tts?style=flat-square&color=blue&logo=rust)](https://crates.io/crates/tauri-plugin-tts)
[![npm](https://img.shields.io/npm/v/tauri-plugin-tts-api?style=flat-square&color=red&logo=npm)](https://www.npmjs.com/package/tauri-plugin-tts-api)
[![Documentation](https://img.shields.io/docsrs/tauri-plugin-tts?style=flat-square&logo=docs.rs)](https://docs.rs/tauri-plugin-tts)
[![Tauri 2.0](https://img.shields.io/badge/Tauri-2.x-24C8D8?style=flat-square&logo=tauri&logoColor=white)](https://tauri.app)
[![License: MIT](https://img.shields.io/badge/License-MIT-green.svg?style=flat-square)](./LICENSE)

Cross-platform native Text-to-Speech (TTS) plugin for Tauri 2.x using OS synthesizers: WinRT (Windows), `AVSpeechSynthesizer` (macOS/iOS), `speech-dispatcher` (Linux), and `TextToSpeech` (Android).

---

## 📑 Table of Contents

- [Features](#-features)
- [Installation](#-installation)
- [Setup](#-setup)
- [Usage](#-usage)
- [API Reference](#-api-reference)
- [Events](#-events)
- [Error Handling](#-error-handling)
- [Feature Support Matrix](#-feature-support-matrix)
- [Troubleshooting](#-troubleshooting)
- [Used By](#-used-by)
- [License](#-license)

---

## ✨ Features

- 🔊 **Native Voice Synthesis**: Speaks with the voices of the operating system, offline and without an API key.
- 🎛️ **Normalized Controls**: One scale for rate, pitch, and volume, where `1.0` is the platform's normal.
- 🗣️ **Voice Enumeration**: Discover installed voices, filter by locale, and preview samples.
- 📋 **Utterance Queuing**: Choose between `flush` (interrupt) and `add` (queue sequentially).
- 📡 **Lifecycle Events**: Every utterance starts once and ends once, under the ID `speak()` returned.
- 📱 **Good Mobile Citizen**: Lowers the music of other apps while speaking, steps back for phone calls, and can continue in the background.

---

## 📦 Installation

```bash
# Rust
cargo add tauri-plugin-tts

# JavaScript / TypeScript
npm install tauri-plugin-tts-api
# or: pnpm add / yarn add / bun add tauri-plugin-tts-api
```

---

## ⚙️ Setup

### 1. Register Plugin in Rust

```rust
fn main() {
    tauri::Builder::default()
        .plugin(tauri_plugin_tts::init())
        .run(tauri::generate_context!())
        .expect("error while running tauri application");
}
```

### 2. Configure Capabilities

Add the plugin permission to `src-tauri/capabilities/default.json`:

```json
{
  "permissions": [
    "core:default",
    "tts:default"
  ]
}
```

### 3. iOS: Speaking in the Background

Speech ends when iOS suspends the app, unless it declares background audio. Add this to
`src-tauri/Info.ios.plist`:

```xml
<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0">
<dict>
    <key>UIBackgroundModes</key>
    <array>
        <string>audio</string>
    </array>
</dict>
</plist>
```

Android needs no setup.

---

## 💻 Usage

```typescript
import {
  speak,
  stop,
  getVoices,
  previewVoice,
  onSpeechEvent,
} from "tauri-plugin-tts-api";

// 1. Basic speech
await speak({ text: "Hello, world!" });

// 2. Custom rate, pitch, language, and queue mode
await speak({
  text: "Olá, mundo!",
  language: "pt-BR",
  rate: 1.0,   // 0.1 to 4.0 (1.0 = normal)
  pitch: 1.1,  // 0.5 to 2.0 (1.0 = normal)
  volume: 1.0, // 0.0 to 1.0
  queueMode: "flush", // 'flush' (interrupt) | 'add' (queue)
});

// 3. Discover and preview voices
const voices = await getVoices("en");
if (voices.length > 0) {
  const preview = await previewVoice({ voiceId: voices[0].id });
  // A voice that is not installed stays silent
  if (!preview.success) console.warn(preview.warning);
}

// 4. Know when it is done
const unlisten = await onSpeechEvent("speech:finish", (e) => {
  console.log("Finished utterance:", e.id);
});
```

Calls take effect in the order they are made, whether or not you await them, so this reads
the sentences one after the other:

```typescript
stop();
for (const sentence of sentences) speak({ text: sentence, queueMode: "add" });
```

### Choosing a Voice

An installed `voiceId` is always used. Otherwise a voice of `language` speaks, on Apple
platforms and Android the one the user prefers for it, and without a `language` the
system's default voice. When that is not what you asked for, speech still happens and the
response says so:

```typescript
const { warning } = await speak({
  text: "Olá!",
  voiceId: settings.voiceId, // may have been uninstalled since it was saved
  language: "pt-BR", // then another voice of this language speaks
});
if (warning) console.warn(warning);
```

---

## 📚 API Reference

| Function | Parameters | Return Type | Description |
| :--- | :--- | :--- | :--- |
| `speak(options)` | `SpeakOptions` | `Promise<SpeakResponse>` | Speaks a text. Resolves once the engine accepts the utterance, not when it ends. |
| `stop()` | *none* | `Promise<void>` | Falls silent and empties the queue. |
| `getVoices(language?)` | `string?` | `Promise<Voice[]>` | Returns the installed voices. `"pt"` matches both `pt-BR` and `pt-PT`. |
| `previewVoice(options)` | `PreviewVoiceOptions` | `Promise<SpeakResponse>` | Speaks a sample at normal rate, pitch and volume, and never with another voice. |
| `isSpeaking()` | *none* | `Promise<boolean>` | Returns `true` from an accepted `speak()` to the end of the last utterance, also while paused. |
| `isInitialized()` | *none* | `Promise<{ initialized, voiceCount }>` | Tells whether there is a working engine. Android takes a moment to start it. |
| `pauseSpeaking()` / `resumeSpeaking()` | *none* | `Promise<PauseResumeResponse>` | Pauses at the end of the word / goes on (*iOS only*). |
| `setBackgroundBehavior(opts)` | `{ continueInBackground }` | `Promise<void>` | Whether to go on when the app leaves the screen, which is the default (*Mobile*). |
| `onSpeechEvent(type, handler)` | `SpeechEventType, Function` | `Promise<UnlistenFn>` | Subscribes to an [event](#-events). |

### `SpeakOptions`

| Option | Type | Default | Description |
| :--- | :--- | :--- | :--- |
| `text` | `string` | *required* | Up to `MAX_TEXT_LENGTH` (10,000) UTF-8 bytes. |
| `voiceId` | `string?` | — | An `id` from `getVoices()`. |
| `language` | `string?` | — | A locale such as `pt-BR` or `pt`. See [Choosing a Voice](#choosing-a-voice). |
| `rate` | `number?` | `1.0` | `0.1` – `4.0` |
| `pitch` | `number?` | `1.0` | `0.5` – `2.0` |
| `volume` | `number?` | `1.0` | `0.0` – `1.0`, relative to the volume of the device. |
| `queueMode` | `"flush" \| "add"` | `"flush"` | Replaces everything being spoken or queued, or waits for it. |

### `SpeakResponse`

`speak()` and `previewVoice()` both resolve with:

| Field | Type | Description |
| :--- | :--- | :--- |
| `success` | `boolean` | `false` when nothing will be spoken, which only happens in `previewVoice()` with a voice that is not installed. |
| `warning` | `string?` | Set when another voice speaks than the one asked for, or none in `previewVoice()`. |
| `utteranceId` | `string?` | The `id` in the events of this utterance. |

### Rate, Pitch and Volume

`1.0` is the normal of each platform, and the rest of the range is mapped onto the scale
of its engine. Within a platform every step is audible; between platforms the same value
does not sound exactly the same. Values out of range are clamped, and `NaN` counts as
`1.0`.

---

## 📡 Events

Subscribe with `onSpeechEvent(type, handler)`. Every event carries its `eventType`.

| Event | When | Also Carries | Platforms |
| :--- | :--- | :--- | :---: |
| `speech:start` | An utterance is being spoken. | `id` | All |
| `speech:finish` | It was spoken to the end. | `id` | All |
| `speech:cancel` | It was stopped, or replaced by a `flush`. | `id`, `interrupted` on mobile: whether some of it was heard | All |
| `speech:error` | The engine failed while speaking, or refused to. | `error`, `id` in the first case | All |
| `speech:pause` | Speech paused. | `id`, `reason` when the system did it: `route_change`, `interruption_ended` | iOS |
| `speech:resume` | Speech goes on. | `id` | iOS |
| `speech:interrupted` | A phone call or another app took the audio away. | `reason` on Android | iOS, Android |
| `speech:backgroundPause` | The app left the screen with `continueInBackground: false`. | `reason` | iOS, Android |

An utterance ends with exactly one of `speech:finish`, `speech:cancel` or `speech:error`.
One that is cancelled while it waits in the queue never started.

When the system interferes, iOS pauses and Android, which cannot pause, stops:

- **Interruption.** `speech:interrupted` is followed by `speech:pause` on iOS and by
  `speech:cancel` on Android. iOS resumes by itself after most calls. When it does not, a
  second `speech:pause` with the reason `interruption_ended` arrives: offer a button that
  calls `resumeSpeaking()`.
- **Unplugged headphones.** iOS pauses with the reason `route_change`, which Android sends
  with `speech:interrupted`.
- **Background.** `speech:backgroundPause` is followed by the same events.

---

## 🚨 Error Handling

Rejected calls carry `{ code, message }`. The `code` is stable, the `message` is for logs.

```typescript
import { isTtsError, speak } from "tauri-plugin-tts-api";

try {
  await speak({ text });
} catch (error) {
  if (isTtsError(error) && error.code === "TEXT_TOO_LONG") {
    // Split the text and use queueMode "add"
  }
}
```

| Code | Meaning |
| :--- | :--- |
| `EMPTY_TEXT` | There is no text. |
| `TEXT_TOO_LONG` | It has more than `MAX_TEXT_LENGTH` bytes. |
| `INVALID_VOICE_ID`, `VOICE_ID_TOO_LONG`, `LANGUAGE_TOO_LONG` | No voice or language looks like this. |
| `OPERATION_FAILED` | There is no working engine, or the system does not hand out the audio. |
| `TTS_ENGINE_ERROR` | The engine refused the request. |
| `PLUGIN_INVOKE_ERROR`, `MUTEX_POISONED`, `IO_ERROR` | Internal failures. |

---

## 📊 Feature Support Matrix

| Feature | Windows | macOS | Linux | iOS | Android |
| :--- | :---: | :---: | :---: | :---: | :---: |
| **Engine** | WinRT | `AVSpeechSynthesizer` | `speech-dispatcher` | `AVSpeechSynthesizer` | `TextToSpeech` |
| Speak, stop, queue | ✅ | ✅ | ✅ | ✅ | ✅ |
| Voices, language filter, preview | ✅ | ✅ | ✅ | ✅ | ✅ |
| Rate, pitch, volume | ✅ | ✅ | ✅ | ✅ | ✅ |
| Lifecycle events | ✅ | ✅ | ✅ | ✅ | ✅ |
| Back to the default voice | ✅ | ✅ | ❌ ¹ | ✅ | ✅ |
| Pause and resume | ❌ | ❌ | ❌ | ✅ | ❌ |
| Background behavior, interruptions | — | — | — | ✅ | ✅ |

¹ `speech-dispatcher` does not tell which voice is its default. A request without a
`voiceId` or `language` stays with the voice of the previous one.

`pauseSpeaking()` and `resumeSpeaking()` resolve with `success: false` and a `reason` where
they are not supported.

---

## 🛠️ Troubleshooting

- **Linux build**: requires the development packages of Speech Dispatcher and Clang (`sudo apt install libspeechd-dev libclang-dev`).
- **Linux "Speech Dispatcher not available"**: Install the daemon with `sudo apt install speech-dispatcher` or `sudo dnf install speech-dispatcher`. The app starts without it, and `isInitialized()` reports `false`.
- **Android "There is no working text-to-speech engine on this device"**: Install one, such as Speech Services by Google. The plugin looks again on the next call, without a restart.
- **Android: a voice is missing**: Download it under **Settings → Accessibility → Text-to-speech output**. Only voices that can speak right now are listed. The ones named *Network* need a connection.
- **iOS: speech stops when the screen locks**: Declare [background audio](#3-ios-speaking-in-the-background).
- **iOS: some voices are missing**: The system only offers the ones downloaded under **Settings → Accessibility → Spoken Content → Voices**.
- **A saved `voiceId` speaks in another voice**: It was uninstalled, or the ID comes from another device. See [Choosing a Voice](#choosing-a-voice).

---

## 🌍 Used By

See [USED_BY.md](./USED_BY.md) for projects and organizations using this plugin in production.

---

## 📄 License

MIT © [Breno Gonzaga](https://github.com/brenogonzaga)
