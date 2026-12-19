import Tauri
import TtsCore

// Validated, clamped and filled in by Rust before they get here.

class SpeakArgs: Decodable {
    let text: String
    let language: String?
    let voiceId: String?
    let rate: Float
    let pitch: Float
    let volume: Float
    let queueMode: QueueMode

    enum QueueMode: String, Decodable {
        case flush, add
    }
}

class PreviewVoiceArgs: Decodable {
    let voiceId: String
    let text: String
}

class GetVoicesArgs: Decodable {
    let language: String?
}

class SetBackgroundBehaviorArgs: Decodable {
    let continueInBackground: Bool
}

class SetupEventRelayArgs: Decodable {
    let channel: Channel
}
