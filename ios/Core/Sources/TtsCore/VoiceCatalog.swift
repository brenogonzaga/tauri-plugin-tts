import AVFoundation

/// One installed voice.
public struct VoiceInfo: Equatable {
    public let id: String
    public let name: String
    public let language: String

    init(id: String, name: String, language: String) {
        self.id = id
        self.name = name
        self.language = language
    }

    init(_ voice: AVSpeechSynthesisVoice) {
        self.init(id: voice.identifier, name: voice.name, language: voice.language)
    }
}

/// What speaks a request: a voice, or the system default without one, and a warning when that
/// is not what was asked for.
public struct Selection: Equatable {
    public let voiceId: String?
    public let warning: String?
}

public struct VoiceCatalog {
    private let voices: [VoiceInfo]
    /// The voice the user prefers for a language.
    private let preferredId: (String) -> String?

    init(voices: [VoiceInfo], preferredId: @escaping (String) -> String?) {
        self.voices = voices
        self.preferredId = preferredId
    }

    /// The voices installed right now.
    public static func installed() -> VoiceCatalog {
        VoiceCatalog(
            voices: AVSpeechSynthesisVoice.speechVoices().map(VoiceInfo.init),
            preferredId: { AVSpeechSynthesisVoice(language: $0)?.identifier }
        )
    }

    /// Whether `filter` names `language` or one of its parents: both "pt" and "pt-BR" match a
    /// "pt-BR" voice, while "US" does not match "en-US" and "fi" does not match "fil-PH".
    static func languageMatches(_ language: String, filter: String) -> Bool {
        func normalized(_ tag: String) -> String {
            tag.lowercased().replacingOccurrences(of: "_", with: "-") + "-"
        }
        return normalized(language).hasPrefix(normalized(filter))
    }

    public func voices(speaking language: String? = nil) -> [VoiceInfo] {
        guard let language = language else { return voices }
        return voices.filter { Self.languageMatches($0.language, filter: language) }
    }

    public func contains(_ voiceId: String) -> Bool {
        voices.contains { $0.id == voiceId }
    }

    /// An installed `voiceId` wins, otherwise a voice of `language` speaks: the one the user
    /// prefers, because the first one may be a novelty voice.
    public func select(voiceId: String?, language: String?) -> Selection {
        if let voiceId = voiceId, contains(voiceId) {
            return Selection(voiceId: voiceId, warning: nil)
        }

        let matching = language.map(voices(speaking:)) ?? []
        let preferred = language.flatMap(preferredId)
        let spoken = (matching.first { $0.id == preferred } ?? matching.first)?.id
        let replacement = spoken.map { "'\($0)' instead" } ?? "the default voice"

        if let voiceId = voiceId {
            return Selection(
                voiceId: spoken,
                warning: "Voice '\(voiceId)' not found, using \(replacement)"
            )
        }
        if let language = language, spoken == nil {
            return Selection(
                voiceId: nil,
                warning: "Language '\(language)' has no installed voice, using \(replacement)"
            )
        }
        return Selection(voiceId: spoken, warning: nil)
    }
}
