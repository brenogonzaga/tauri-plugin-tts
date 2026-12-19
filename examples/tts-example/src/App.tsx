import { useState } from "react";
import type { SpeakOptions } from "tauri-plugin-tts-api";
import "./App.css";
import { EventsCard } from "./EventsCard";
import { SpeakCard } from "./SpeakCard";
import { Alert, Card, Checkbox } from "./ui";
import { useAttempt } from "./useAttempt";
import { useSpeech } from "./useSpeech";
import { useVoices } from "./useVoices";
import { VoicesCard } from "./VoicesCard";

export default function App() {
  const { error, report, dismiss, attempt } = useAttempt();
  const speech = useSpeech(attempt, report);
  const { voices } = useVoices(report);
  const [options, setOptions] = useState<SpeakOptions>({
    text: "Hello! This sentence is spoken by the voice of your system.",
  });
  const [background, setBackground] = useState(true);
  const change = (change: Partial<SpeakOptions>) =>
    setOptions((previous) => ({ ...previous, ...change }));

  return (
    <div className="page">
      <header className="header">
        <div className="header-inner">
          <h1 className="header-title">Text to Speech</h1>
          <p className="header-subtitle">The voices of your system, on every platform</p>
        </div>
      </header>

      <main className="main">
        <Alert kind="error" message={error} onDismiss={dismiss} />
        <Alert kind="warning" message={speech.warning} onDismiss={speech.dismissWarning} />
        <SpeakCard options={options} onChange={change} voices={voices} speech={speech} />
        <EventsCard speech={speech} />
        <VoicesCard
          selectedId={options.voiceId}
          onSelect={(voiceId) => change({ voiceId, language: undefined })}
          onPreview={speech.preview}
          report={report}
        />
        <Card title="Background">
          <Checkbox
            label="Keep speaking"
            hint="When the app leaves the screen, on iOS and Android"
            checked={background}
            onChange={(isChecked) => {
              setBackground(isChecked);
              void speech.continueInBackground(isChecked);
            }}
          />
        </Card>
      </main>
    </div>
  );
}
