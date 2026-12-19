/// Something that happened to an utterance, or to all of them without an `id`. Encodes as
/// `TtsEventPayload` in Rust.
public struct SpeechEvent: Encodable, Equatable {
    public enum Kind: String, Encodable {
        case start = "speech:start"
        case finish = "speech:finish"
        case cancel = "speech:cancel"
        case error = "speech:error"
        case pause = "speech:pause"
        case resume = "speech:resume"
        case interrupted = "speech:interrupted"
        case backgroundPause = "speech:backgroundPause"
    }

    /// Why speech was paused, when it was not the caller's doing.
    public enum Reason: String, Encodable {
        case outputLost = "route_change"
        case interruptionEnded = "interruption_ended"
        case enteredBackground = "app_paused"
    }

    public let eventType: Kind
    public var id: String?
    public var error: String?
    /// On `cancel`: whether some of it was heard.
    public var interrupted: Bool?
    public var reason: Reason?

    public init(
        _ eventType: Kind,
        id: String? = nil,
        error: String? = nil,
        interrupted: Bool? = nil,
        reason: Reason? = nil
    ) {
        self.eventType = eventType
        self.id = id
        self.error = error
        self.interrupted = interrupted
        self.reason = reason
    }
}
