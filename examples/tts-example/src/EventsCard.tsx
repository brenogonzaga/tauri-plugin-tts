import { Card } from "./ui";
import type { Speech } from "./useSpeech";

export function EventsCard({ speech }: { speech: Speech }) {
  return (
    <Card
      title="Events"
      aside={
        <button
          className="btn btn-ghost"
          disabled={speech.events.length === 0}
          onClick={speech.clearEvents}
        >
          Clear
        </button>
      }
    >
      {speech.events.length === 0 && <p className="hint">Speak something to see its events.</p>}
      <ul className="list list--scroll">
        {speech.events.map((event) => (
          <li key={event.key} className="list-row">
            <span className="event">
              {event.type}
              {event.reason && <span className="badge badge--orange">{event.reason}</span>}
              {event.error && <span className="badge badge--red">{event.error}</span>}
            </span>
            <span className="hint">
              {event.id?.slice(-6)} {event.time}
            </span>
          </li>
        ))}
      </ul>
    </Card>
  );
}
