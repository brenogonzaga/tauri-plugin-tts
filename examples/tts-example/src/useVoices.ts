import { useCallback, useEffect, useState } from "react";
import { getVoices, isInitialized, type Voice } from "tauri-plugin-tts-api";

const ATTEMPTS = 20;
const INTERVAL_MS = 300;

/** Mobile engines start asynchronously and have no voices until they are ready. */
async function engineReady() {
  for (let attempt = 0; attempt < ATTEMPTS; attempt++) {
    const { initialized, voiceCount } = await isInitialized();
    if (initialized && voiceCount > 0) return;
    await new Promise((resolve) => setTimeout(resolve, INTERVAL_MS));
  }
}

/** The installed voices, optionally of one language: `pt` covers `pt-BR` and `pt-PT`. */
export function useVoices(report: (error: unknown) => void, language = "") {
  const [voices, setVoices] = useState<Voice[]>([]);
  const [isLoading, setLoading] = useState(true);

  const refresh = useCallback(async () => {
    setLoading(true);
    await engineReady()
      .then(() => getVoices(language || undefined))
      .then(setVoices, report)
      .finally(() => setLoading(false));
  }, [language, report]);

  useEffect(() => void refresh(), [refresh]);

  return { voices, isLoading, refresh };
}
