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

    private enum Order { case pause, resume }

    private var hasStarted = false
    private var isStopped = false
    /// What was asked for, while `isPaused` is what the synthesizer last said it is.
    private var shouldPause = false
    private var isPaused = false
    /// What the synthesizer was told, and has not confirmed yet.
    private var pending: Order?
    private var hasBeenPaused = false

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
        synthesizer.stopSpeaking(at: .immediate)
        // Nobody else holds on to it, and it may still have to be stopped again.
        queue.asyncAfter(deadline: .now() + 1) { _ = self }
    }

    public func pause() {
        shouldPause = true
        settle()
    }

    public func resume() {
        shouldPause = false
        settle()
    }

    /// One order at a time: a pause and a resume that overlap can leave it silent for good.
    private func settle() {
        guard hasStarted, !isStopped, pending == nil, shouldPause != isPaused else { return }

        if shouldPause {
            pending = .pause
            hasBeenPaused = true
            // `.immediate` would go on speaking right after the start, while claiming to be
            // paused.
            synthesizer.pauseSpeaking(at: .word)
        } else {
            pending = .resume
            goOn()
        }
    }

    /// It calls itself paused before it really is, at the end of the word, and cannot go on
    /// until then.
    private func goOn() {
        guard pending == .resume, synthesizer.isPaused else { return }
        synthesizer.continueSpeaking()
        queue.asyncAfter(deadline: .now() + 0.05) { [weak self] in self?.goOn() }
    }

    /// One that was paused may never finish what it is given next.
    private func replaceSynthesizer() {
        synthesizer.delegate = nil
        synthesizer = AVSpeechSynthesizer()
        synthesizer.delegate = self
        hasBeenPaused = false
    }

    private func report(_ event: UtteranceEvent, _ utterance: AVSpeechUtterance) {
        queue.async { [self] in
            let key = ObjectIdentifier(utterance)
            guard let id = ids[key] else { return }

            switch event {
            case .start:
                hasStarted = true
                if isStopped { synthesizer.stopSpeaking(at: .immediate) }
                settle()
            case .pause:
                let wasTold = pending == .pause
                isPaused = true
                pending = nil
                // Otherwise it was the system, for a phone call, and not to be argued with.
                if wasTold { settle() }
            case .resume:
                isPaused = false
                pending = nil
                // Not asked to: it does that by itself when a phone call ends.
                if shouldPause { return settle() }
            case .finish, .cancel:
                ids[key] = nil
                hasStarted = false
                isPaused = false
                pending = nil
                if ids.isEmpty {
                    shouldPause = false
                    if hasBeenPaused { replaceSynthesizer() }
                }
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
