import { useState } from "react";
import { Card } from "./ui";
import { useVoices } from "./useVoices";

export function VoicesCard(props: {
  selectedId?: string | null;
  onSelect: (voiceId: string) => void;
  onPreview: (voiceId: string) => void;
  report: (error: unknown) => void;
}) {
  const [language, setLanguage] = useState("");
  const { voices, isLoading, refresh } = useVoices(props.report, language.trim());

  return (
    <Card
      title="Voices"
      aside={
        <button className="btn btn-ghost" disabled={isLoading} onClick={refresh}>
          {isLoading ? "Loading…" : "Refresh"}
        </button>
      }
    >
      <label className="field">
        <span className="field-label">Language ({voices.length} voices)</span>
        <input
          className="input"
          placeholder="All, or a locale such as pt or pt-BR"
          autoCapitalize="off"
          autoCorrect="off"
          value={language}
          onChange={(event) => setLanguage(event.target.value)}
        />
      </label>

      {voices.length === 0 && !isLoading && <p className="hint">No voice is installed for it.</p>}

      <ul className="list list--scroll">
        {voices.map((voice) => (
          <li key={voice.id} className="list-row">
            <span className="voice">
              {voice.name}
              <span className="badge badge--gray">{voice.language}</span>
            </span>
            <span className="actions">
              <button className="btn btn-ghost btn-sm" onClick={() => props.onPreview(voice.id)}>
                Preview
              </button>
              <button
                className="btn btn-ghost btn-sm"
                disabled={voice.id === props.selectedId}
                onClick={() => props.onSelect(voice.id)}
              >
                {voice.id === props.selectedId ? "Selected" : "Use"}
              </button>
            </span>
          </li>
        ))}
      </ul>
    </Card>
  );
}
