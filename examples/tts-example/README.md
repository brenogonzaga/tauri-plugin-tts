# Text to Speech Example

A React + TypeScript app that exercises every function of
[`tauri-plugin-tts`](../../README.md).

| Feature | Where |
| :--- | :--- |
| Text, voice, language, rate, pitch, volume and queue | `SpeakCard.tsx` |
| Speaking state, derived from the events instead of polling | `useSpeech.ts` |
| Pause and resume, and the reason where they are not supported | `SpeakCard.tsx` |
| Waiting for the engine, listing and filtering voices, previews | `useVoices.ts`, `VoicesCard.tsx` |
| Every event with the utterance it belongs to | `EventsCard.tsx` |
| Speaking on when the app leaves the screen | `App.tsx` |
| Errors and warnings of a call | `useAttempt.ts` |

## Running

The example links the plugin's JavaScript bindings from the repository root, so
build them first:

```bash
# at the repository root
npm install && npm run build

# here
npm install
npm run tauri dev
```

On mobile, initialize the native project once and then run it:

```bash
npm run tauri ios init      # or: android init
npm run tauri ios dev       # or: android dev
```

On Linux, install `speech-dispatcher` first.

## Required setup

- `src-tauri/capabilities/default.json` grants `tts:default`.
- `src-tauri/Info.ios.plist` declares background audio, without which iOS ends
  the speech when the app leaves the screen.
