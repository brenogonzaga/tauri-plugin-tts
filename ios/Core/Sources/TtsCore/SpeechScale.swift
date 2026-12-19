import AVFoundation

/// Maps the plugin's rate, where 1.0 is the normal speed of any platform, onto AVFoundation's
/// own. Pitch and volume are the same on both.
enum SpeechScale {
    /// What the plugin accepts, enforced in Rust.
    static let rateRange: ClosedRange<Float> = 0.1...4.0

    /// Slower and faster than normal are scaled separately, so that each end of `rateRange`
    /// is an end of AVFoundation's range.
    static func avFoundationRate(_ rate: Float) -> Float {
        let normal = AVSpeechUtteranceDefaultSpeechRate
        let (from, to, part) = rate <= 1
            ? (
                AVSpeechUtteranceMinimumSpeechRate, normal,
                (rate - rateRange.lowerBound) / (1 - rateRange.lowerBound)
            )
            : (
                normal, AVSpeechUtteranceMaximumSpeechRate,
                (rate - 1) / (rateRange.upperBound - 1)
            )
        return from + min(max(part, 0), 1) * (to - from)
    }
}
