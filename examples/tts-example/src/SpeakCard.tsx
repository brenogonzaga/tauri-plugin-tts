import {
  MAX_TEXT_LENGTH,
  PITCH_RANGE,
  RATE_RANGE,
  VOLUME_RANGE,
  type SpeakOptions,
  type Voice,
} from "tauri-plugin-tts-api";
import { Card, Checkbox, Slider } from "./ui";
import type { Speech } from "./useSpeech";

const SAMPLES = [
  { language: "en", text: "Hello! How are you today?" },
  { language: "pt", text: "Olá! Como você está hoje?" },
  { language: "es", text: "¡Hola! ¿Cómo estás hoy?" },
  { language: "fr", text: "Bonjour ! Comment allez-vous ?" },
  { language: "de", text: "Hallo! Wie geht es Ihnen?" },
  { language: "ja", text: "こんにちは！お元気ですか？" },
];

const BADGES = { idle: "badge--gray", speaking: "badge--green", paused: "badge--orange" };

export function SpeakCard(props: {
  options: SpeakOptions;
  onChange: (change: Partial<SpeakOptions>) => void;
  voices: Voice[];
  speech: Speech;
}) {
  const { options, onChange, voices, speech } = props;
  const length = new TextEncoder().encode(options.text).length;
  const isIdle = speech.state === "idle";

  return (
    <Card
      title="Speak"
      aside={<span className={`badge ${BADGES[speech.state]}`}>{speech.state}</span>}
    >
      <label className="field">
        <span className="field-label">Text</span>
        <textarea
          className="input"
          rows={4}
          value={options.text}
          onChange={(event) => onChange({ text: event.target.value })}
        />
        <span className={length > MAX_TEXT_LENGTH ? "hint hint--over" : "hint"}>
          {length.toLocaleString("en")} of {MAX_TEXT_LENGTH.toLocaleString("en")} bytes
        </span>
      </label>

      <div className="samples">
        {SAMPLES.map((sample) => (
          <button
            key={sample.language}
            className="btn btn-secondary btn-sm"
            aria-label={`Sample in ${sample.language}`}
            onClick={() => onChange({ ...sample, voiceId: undefined })}
          >
            {sample.language.toUpperCase()}
          </button>
        ))}
      </div>

      <label className="field">
        <span className="field-label">Voice</span>
        <select
          className="input"
          value={options.voiceId ?? ""}
          onChange={(event) =>
            onChange({ voiceId: event.target.value || undefined, language: undefined })
          }
        >
          <option value="">
            {options.language ? `First voice for “${options.language}”` : "System default"}
          </option>
          {groupByLanguage(voices).map(([language, group]) => (
            <optgroup key={language} label={language}>
              {group.map((voice) => (
                <option key={voice.id} value={voice.id}>
                  {voice.name}
                </option>
              ))}
            </optgroup>
          ))}
        </select>
      </label>

      <Slider
        label="Rate"
        value={options.rate ?? 1}
        range={RATE_RANGE}
        format={(rate) => `${rate.toFixed(1)}×`}
        onChange={(rate) => onChange({ rate })}
      />
      <Slider
        label="Pitch"
        value={options.pitch ?? 1}
        range={PITCH_RANGE}
        format={(pitch) => pitch.toFixed(1)}
        onChange={(pitch) => onChange({ pitch })}
      />
      <Slider
        label="Volume"
        value={options.volume ?? 1}
        range={VOLUME_RANGE}
        format={(volume) => `${Math.round(volume * 100)}%`}
        onChange={(volume) => onChange({ volume })}
      />
      <Checkbox
        label="Queue"
        hint="Waits for the current speech instead of replacing it"
        checked={options.queueMode === "add"}
        onChange={(queued) => onChange({ queueMode: queued ? "add" : "flush" })}
      />

      <div className="actions">
        <button
          className="btn btn-primary"
          disabled={!options.text.trim()}
          onClick={() => speech.speak(options)}
        >
          Speak
        </button>
        <button className="btn btn-secondary" disabled={isIdle} onClick={speech.stop}>
          Stop
        </button>
        {speech.state === "paused" ? (
          <button className="btn btn-secondary" onClick={speech.resume}>
            Resume
          </button>
        ) : (
          <button className="btn btn-secondary" disabled={isIdle} onClick={speech.pause}>
            Pause
          </button>
        )}
      </div>
    </Card>
  );
}

function groupByLanguage(voices: Voice[]): [string, Voice[]][] {
  const groups = new Map<string, Voice[]>();
  for (const voice of voices) {
    groups.set(voice.language, [...(groups.get(voice.language) ?? []), voice]);
  }
  return [...groups].sort(([a], [b]) => a.localeCompare(b));
}
