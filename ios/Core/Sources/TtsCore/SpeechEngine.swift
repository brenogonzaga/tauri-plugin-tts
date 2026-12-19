/// Something to say, and how.
public struct Speech {
    public let text: String
    /// The system default when nil.
    public let voiceId: String?
    public let rate: Float
    public let pitch: Float
    public let volume: Float

    public init(
        text: String,
        voiceId: String? = nil,
        rate: Float = 1,
        pitch: Float = 1,
        volume: Float = 1
    ) {
        self.text = text
        self.voiceId = voiceId
        self.rate = rate
        self.pitch = pitch
        self.volume = volume
    }
}

/// Speaks one utterance after the other, until it is stopped for good.
public protocol SpeechEngine: AnyObject {
    var delegate: SpeechEngineDelegate? { get set }

    func speak(_ speech: Speech, id: String)
    func stop()
    func pause()
    func resume()
}

public enum UtteranceEvent {
    case start, finish, cancel, pause, resume
}

public protocol SpeechEngineDelegate: AnyObject {
    func speechEngine(utterance id: String, did event: UtteranceEvent)
}
