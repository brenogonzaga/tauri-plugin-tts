use std::fmt::Debug;
use std::hash::{BuildHasher, RandomState};
use std::sync::{Mutex, MutexGuard, PoisonError};

/// The utterances handed to the engine that have not ended yet.
///
/// Backends disagree on what they report: AVFoundation announces a stopped utterance as
/// cancelled and then as finished, others may report a whole stopped queue as one utterance.
/// This is what turns that into exactly one terminal event per utterance.
#[derive(Debug, Default)]
pub struct Utterances {
    ids: RandomState,
    state: Mutex<State>,
}

#[derive(Debug, Default)]
struct State {
    /// Oldest first.
    in_flight: Vec<String>,
    /// Began before [`Utterances::add`]: WinRT says so from inside its `speak`.
    begun_early: Option<String>,
}

impl Utterances {
    /// The public ID of an engine handle. Hashed because the handle is a memory address on
    /// macOS.
    pub fn id_of(&self, handle: &impl Debug) -> String {
        format!("{:016x}", self.ids.hash_one(format!("{handle:?}")))
    }

    /// Returns whether the utterance has already begun.
    pub fn add(&self, id: String) -> bool {
        let mut state = self.state();
        let begun = state.begun_early.take().as_ref() == Some(&id);
        state.in_flight.push(id);
        begun
    }

    /// Returns whether the utterance is known. One that was stopped before it began is not.
    pub fn begin(&self, id: &str) -> bool {
        let mut state = self.state();
        let known = state.in_flight.iter().any(|known| known == id);
        if !known {
            state.begun_early = Some(id.to_string());
        }
        known
    }

    /// Returns whether the utterance was still in flight, which is true once.
    pub fn end(&self, id: &str) -> bool {
        let mut state = self.state();
        let index = state.in_flight.iter().position(|known| known == id);
        index.map(|index| state.in_flight.remove(index)).is_some()
    }

    pub fn drain(&self) -> Vec<String> {
        std::mem::take(&mut self.state().in_flight)
    }

    pub fn is_empty(&self) -> bool {
        self.state().in_flight.is_empty()
    }

    fn state(&self) -> MutexGuard<'_, State> {
        self.state.lock().unwrap_or_else(PoisonError::into_inner)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn speaking(ids: &[&str]) -> Utterances {
        let utterances = Utterances::default();
        for id in ids {
            assert!(!utterances.add((*id).into()));
        }
        utterances
    }

    #[test]
    fn an_id_is_stable_distinct_and_hides_the_handle() {
        let utterances = Utterances::default();
        let id = utterances.id_of(&7);

        assert_eq!(id, utterances.id_of(&7));
        assert_ne!(id, utterances.id_of(&8));
        assert_ne!(id, Utterances::default().id_of(&7));
        assert_eq!(id.len(), 16);
    }

    #[test]
    fn queued_utterances_end_under_their_own_ids() {
        let utterances = speaking(&["A", "B"]);

        assert!(utterances.begin("A"));
        assert!(utterances.end("A"));
        assert!(utterances.begin("B"));
        assert!(utterances.end("B"));
        assert!(utterances.is_empty());
    }

    /// AVFoundation reports a stopped utterance as cancelled and as finished.
    #[test]
    fn an_utterance_ends_once() {
        let utterances = speaking(&["A", "B"]);

        assert!(utterances.end("A"));
        assert!(!utterances.end("A"));
        assert!(utterances.end("B"));
    }

    #[test]
    fn a_stopped_utterance_neither_begins_nor_ends() {
        let utterances = speaking(&["A", "B"]);
        assert_eq!(utterances.drain(), ["A", "B"]);

        assert!(!utterances.begin("A"));
        assert!(!utterances.end("A"));
        assert!(!utterances.add("C".into()));
        assert!(utterances.begin("C"));
    }

    #[test]
    fn an_utterance_can_begin_before_it_is_added() {
        let utterances = Utterances::default();

        assert!(!utterances.begin("A"));
        assert!(utterances.add("A".into()));
        assert!(!utterances.add("B".into()));
    }
}
