import Foundation

/// The right to be heard, shared with the other apps on the device.
public protocol AudioFocus: AnyObject {
    func request() throws
    func release()
}

/// Speaks one utterance after the other, and gives each exactly one end.
///
/// Not thread-safe: the engines have to report on the thread that calls it.
public final class Speaker {
    private struct Utterance {
        let id = UUID().uuidString
        var hasBegun = false
        /// The system pauses and resumes too, so the engine may say so twice.
        var isPaused = false
    }

    private let makeEngine: () -> SpeechEngine
    private let focus: AudioFocus
    private let emit: (SpeechEvent) -> Void

    private var engine: SpeechEngine?
    /// Oldest first.
    private var inFlight = [Utterance]()

    private var isPaused = false
    private var pauseReason: SpeechEvent.Reason?
    /// Paused because the system took the audio away, and may give it back.
    private var isInterrupted = false

    public var isSpeaking: Bool { !inFlight.isEmpty }

    public init(
        makeEngine: @escaping () -> SpeechEngine,
        focus: AudioFocus,
        emit: @escaping (SpeechEvent) -> Void
    ) {
        self.makeEngine = makeEngine
        self.focus = focus
        self.emit = emit
    }

    /// Speaks at once, or after everything else when `isQueued`. Returns the utterance's ID.
    public func speak(_ speech: Speech, isQueued: Bool) throws -> String {
        try focus.request()
        if !isQueued { silence() }

        let utterance = Utterance()
        inFlight.append(utterance)
        currentEngine().speak(speech, id: utterance.id)
        return utterance.id
    }

    public func stop() {
        silence()
        focus.release()
    }

    /// Returns why there is nothing to pause, or nil when speech pauses.
    public func pause(because reason: SpeechEvent.Reason? = nil) -> String? {
        guard isSpeaking else { return "Not speaking" }
        guard !isPaused else { return "Already paused" }

        isPaused = true
        pauseReason = reason
        engine?.pause()
        return nil
    }

    /// Returns why there is nothing to resume, or nil when speech goes on.
    public func resume() throws -> String? {
        guard isPaused else { return "Not paused" }

        try focus.request()
        isPaused = false
        isInterrupted = false
        engine?.resume()
        return nil
    }

    // MARK: - What the system does

    public func interruptionBegan() {
        guard isSpeaking, !isPaused else { return }

        isInterrupted = true
        emit(SpeechEvent(.interrupted))
        _ = pause()
    }

    public func interruptionEnded(shouldResume: Bool) {
        guard isInterrupted else { return }
        isInterrupted = false

        guard shouldResume else {
            // Nothing else says that the speech is not coming back by itself.
            return emit(SpeechEvent(.pause, id: inFlight.first?.id, reason: .interruptionEnded))
        }
        do {
            _ = try resume()
        } catch {
            emit(SpeechEvent(.error, error: "Could not resume: \(error.localizedDescription)"))
        }
    }

    /// Headphones were unplugged; speaking on would let everybody hear it.
    public func outputLost() {
        _ = pause(because: .outputLost)
    }

    public func enteredBackground() {
        guard isSpeaking, !isPaused else { return }

        emit(SpeechEvent(.backgroundPause, reason: .enteredBackground))
        _ = pause()
    }

    // MARK: -

    /// A stopped engine may take a moment to fall silent, so what comes next gets a new one.
    private func silence() {
        guard isSpeaking else { return }

        let dropped = inFlight
        inFlight = []
        isPaused = false
        isInterrupted = false
        engine?.stop()
        engine = nil
        for utterance in dropped {
            emit(SpeechEvent(.cancel, id: utterance.id, interrupted: utterance.hasBegun))
        }
    }

    private func currentEngine() -> SpeechEngine {
        if let engine { return engine }

        let engine = makeEngine()
        engine.delegate = self
        self.engine = engine
        return engine
    }

    private func end(_ event: SpeechEvent) {
        inFlight.removeAll { $0.id == event.id }
        emit(event)
        if inFlight.isEmpty {
            isPaused = false
            isInterrupted = false
            focus.release()
        }
    }
}

extension Speaker: SpeechEngineDelegate {
    public func speechEngine(utterance id: String, did event: UtteranceEvent) {
        // Those that were stopped or replaced have ended already.
        guard let index = inFlight.firstIndex(where: { $0.id == id }) else { return }

        switch event {
        case .start:
            inFlight[index].hasBegun = true
            emit(SpeechEvent(.start, id: id))
        case .finish:
            end(SpeechEvent(.finish, id: id))
        case .cancel:
            end(SpeechEvent(.cancel, id: id, interrupted: inFlight[index].hasBegun))
        case .pause:
            isPaused = true
            guard !inFlight[index].isPaused else { return }
            inFlight[index].isPaused = true
            emit(SpeechEvent(.pause, id: id, reason: pauseReason))
        case .resume:
            isPaused = false
            guard inFlight[index].isPaused else { return }
            inFlight[index].isPaused = false
            emit(SpeechEvent(.resume, id: id))
        }
    }
}
