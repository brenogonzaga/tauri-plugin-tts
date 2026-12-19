import type { ReactNode } from "react";

export function Card(props: { title: string; aside?: ReactNode; children: ReactNode }) {
  return (
    <section className="card">
      <div className="card-row">
        <h2 className="card-title">{props.title}</h2>
        {props.aside}
      </div>
      {props.children}
    </section>
  );
}

export function Alert(props: {
  kind: "error" | "warning";
  message: string | null;
  onDismiss: () => void;
}) {
  if (!props.message) return null;
  return (
    <div className={`alert alert-${props.kind}`} role="alert">
      <span>{props.message}</span>
      <button className="alert-close" aria-label="Dismiss" onClick={props.onDismiss}>
        ×
      </button>
    </div>
  );
}

export function Checkbox(props: {
  label: string;
  hint?: string;
  checked: boolean;
  onChange: (checked: boolean) => void;
}) {
  return (
    <label className="checkbox">
      <input
        type="checkbox"
        checked={props.checked}
        onChange={(event) => props.onChange(event.target.checked)}
      />
      <span>
        {props.label}
        {props.hint && <span className="hint">{props.hint}</span>}
      </span>
    </label>
  );
}

export function Slider(props: {
  label: string;
  value: number;
  range: readonly [number, number];
  format: (value: number) => string;
  onChange: (value: number) => void;
}) {
  const [min, max] = props.range;
  return (
    <label className="field">
      <span className="slider-head">
        <span className="field-label">{props.label}</span>
        <output className="slider-value">{props.format(props.value)}</output>
      </span>
      <input
        type="range"
        min={min}
        max={max}
        step={0.1}
        value={props.value}
        onChange={(event) => props.onChange(event.target.valueAsNumber)}
      />
    </label>
  );
}
