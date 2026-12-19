import { useCallback, useEffect, useState } from "react";
import {
  isSpeaking,
  onSpeechEvent,
  pauseSpeaking,
  previewVoice,
  resumeSpeaking,
  setBackgroundBehavior,
  speak,
  stop,
  type SpeakOptions,
  type SpeechEvent,
  type SpeechEventType,
} from "tauri-plugin-tts-api";
import type { Attempt } from "./useAttempt";

const EVENTS: SpeechEventType[] = [
  "speech:start",
  "speech:finish",
  "speech:cancel",
  "speech:error",
  "speech:pause",
  "speech:resume",
  "speech:interrupted",
  "speech:backgroundPause",
];

const LOG_LENGTH = 30;

export interface LoggedEvent extends SpeechEvent {
  key: number;
  type: SpeechEventType;
  time: string;
}

export type Speech = ReturnType<typeof useSpeech>;

/**
 * Follows the plugin through its events, so speech that ends, is interrupted or is paused by
 * the system updates the UI just like speech the user stopped.
 */
export function useSpeech(attempt: Attempt, report: (error: unknown) => void) {
  const [state, setState] = useState<"idle" | "speaking" | "paused">("idle");
  const [events, setEvents] = useState<LoggedEvent[]>([]);
  const [warning, setWarning] = useState<string | null>(null);

  const refresh = useCallback(
    async (type?: SpeechEventType) => {
      if (type === "speech:pause" || type === "speech:backgroundPause") setState("paused");
      const speaking = await isSpeaking();
      setState((previous) => {
        if (!speaking) return "idle";
        return previous === "paused" && type !== "speech:resume" && type !== "speech:start"
          ? "paused"
          : "speaking";
      });
    },
    [],
  );

  useEffect(() => {
    const subscriptions = Promise.all(
      EVENTS.map((type) =>
        onSpeechEvent(type, (event) => {
          setEvents((previous) =>
            [
              {
                ...event,
                type,
                key: (previous[0]?.key ?? 0) + 1,
                time: new Date().toLocaleTimeString(),
              },
              ...previous,
            ].slice(0, LOG_LENGTH),
          );
          refresh(type).catch(report);
        }),
      ),
    );
    // Speech outlives a page that was reloaded, or recreated by Android.
    subscriptions.then(() => refresh()).catch(report);

    return () => {
      subscriptions.then(
        (unlisteners) => unlisteners.forEach((unlisten) => unlisten()),
        () => {},
      );
    };
  }, [refresh, report]);

  /** A voice that is missing is replaced or not spoken, and the plugin says which. */
  const run = (action: () => Promise<{ warning?: string; reason?: string } | void>) =>
    attempt(async () => {
      const answer = await action();
      setWarning(answer?.warning ?? answer?.reason ?? null);
      await refresh();
    });

  return {
    state,
    events,
    warning,
    dismissWarning: () => setWarning(null),
    clearEvents: () => setEvents([]),
    speak: (options: SpeakOptions) => run(() => speak(options)),
    preview: (voiceId: string) => run(() => previewVoice({ voiceId })),
    stop: () => run(stop),
    pause: () => run(pauseSpeaking),
    resume: () => run(resumeSpeaking),
    continueInBackground: (continueInBackground: boolean) =>
      run(() => setBackgroundBehavior({ continueInBackground })),
  };
}
