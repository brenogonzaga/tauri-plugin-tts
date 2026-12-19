import AVFoundation

/// `AVSpeechSynthesizer`, which ignores a stop or a pause until it starts on what it was
/// handed, so here they wait for that.
///
/// Used and reporting on `queue`; the synthesizer calls back on the main thread.
public final class SystemSpeechEngine: NSObject, SpeechEngine {
    public weak var delegate: SpeechEngineDelegate?

    private(set) var synthesizer = AVSpeechSynthesizer()
    private let queue: DispatchQueue
    private var ids = [ObjectIdentifier: String]()

    private var hasStarted = false
    private var isStopped = false
    private var isPaused = false
    /// Told to pause, and has not confirmed it yet.
    private var isPausing = false

    public init(queue: DispatchQueue) {
        self.queue = queue
        super.init()
        synthesizer.delegate = self
    }

    public func speak(_ speech: Speech, id: String) {
        let utterance = AVSpeechUtterance(string: speech.text)
        utterance.voice = speech.voiceId.flatMap(AVSpeechSynthesisVoice.init(identifier:))
        utterance.rate = SpeechScale.avFoundationRate(speech.rate)
        utterance.pitchMultiplier = speech.pitch
        utterance.volume = speech.volume

        ids[ObjectIdentifier(utterance)] = id
        synthesizer.speak(utterance)
    }

    public func stop() {
        isStopped = true
        fallSilent(before: .now() + 1)
    }

    /// Asks more than once: told to stop right after the start, the synthesizer of macOS 26
    /// says that it has finished and goes on speaking. Nobody else holds on to this engine
    /// by then.
    private func fallSilent(before deadline: DispatchTime) {
        synthesizer.stopSpeaking(at: .immediate)
        guard .now() < deadline else { return }
        queue.asyncAfter(deadline: .now() + 0.05) { self.fallSilent(before: deadline) }
    }

    public func pause() {
        isPaused = true
        if hasStarted { pauseAfterWord() }
    }

    public func resume() {
        isPaused = false
        goOn()
    }

    /// `.immediate` would go on speaking right after the start, while claiming to be paused.
    private func pauseAfterWord() {
        isPausing = true
        synthesizer.pauseSpeaking(at: .word)
    }

    /// It calls itself paused from the moment it is told to, but cannot go on before it really
    /// is, at the end of the word.
    private func goOn() {
        guard synthesizer.isPaused, !isPaused, !isStopped else { return }
        synthesizer.continueSpeaking()
        queue.asyncAfter(deadline: .now() + 0.05) { [weak self] in self?.goOn() }
    }

    /// One that was told to pause and ran out of words instead may never finish what it is
    /// given next.
    private func replaceSynthesizer() {
        synthesizer.delegate = nil
        synthesizer = AVSpeechSynthesizer()
        synthesizer.delegate = self
    }

    private func report(_ event: UtteranceEvent, _ utterance: AVSpeechUtterance) {
        queue.async { [self] in
            let key = ObjectIdentifier(utterance)
            guard let id = ids[key] else { return }

            switch event {
            case .start:
                hasStarted = true
                if isStopped { synthesizer.stopSpeaking(at: .immediate) }
                if isPaused { pauseAfterWord() }
            case .pause:
                if isPausing { goOn() }
                isPausing = false
            case .finish, .cancel:
                ids[key] = nil
                if ids.isEmpty {
                    if isPausing { replaceSynthesizer() }
                    isPaused = false
                }
                hasStarted = false
                isPausing = false
            case .resume:
                // Not asked to: it does that by itself when a phone call ends.
                if isPaused { return pauseAfterWord() }
            }
            delegate?.speechEngine(utterance: id, did: event)
        }
    }
}

extension SystemSpeechEngine: AVSpeechSynthesizerDelegate {
    public func speechSynthesizer(_: AVSpeechSynthesizer, didStart utterance: AVSpeechUtterance) {
        report(.start, utterance)
    }

    public func speechSynthesizer(_: AVSpeechSynthesizer, didFinish utterance: AVSpeechUtterance) {
        report(.finish, utterance)
    }

    public func speechSynthesizer(_: AVSpeechSynthesizer, didCancel utterance: AVSpeechUtterance) {
        report(.cancel, utterance)
    }

    public func speechSynthesizer(_: AVSpeechSynthesizer, didPause utterance: AVSpeechUtterance) {
        report(.pause, utterance)
    }

    public func speechSynthesizer(
        _: AVSpeechSynthesizer,
        didContinue utterance: AVSpeechUtterance
    ) {
        report(.resume, utterance)
    }
}
