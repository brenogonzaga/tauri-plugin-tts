import { useCallback, useState } from "react";
import { isTtsError } from "tauri-plugin-tts-api";

/** Runs a plugin call, showing its rejection instead of throwing. */
export type Attempt = (action: () => Promise<unknown>) => Promise<void>;

/** Errors carry `{ code, message }`; anything else is unexpected. */
const errorText = (error: unknown) =>
  isTtsError(error) ? `${error.message} (${error.code})` : String(error);

export function useAttempt() {
  const [error, setError] = useState<string | null>(null);
  const report = useCallback((err: unknown) => setError(errorText(err)), []);
  const dismiss = useCallback(() => setError(null), []);
  const attempt = useCallback<Attempt>(
    async (action) => {
      dismiss();
      await action().catch(report);
    },
    [dismiss, report],
  );
  return { error, report, dismiss, attempt };
}
