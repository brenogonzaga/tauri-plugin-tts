import AVFoundation
import TtsCore
import UIKit

/// Holds the audio session while something is spoken, and reports what the system does to it.
final class AudioSessionController: AudioFocus {

    struct Events {
        /// A call or another app took the session.
        let interruptionBegan: () -> Void
        /// The interruption ended. `shouldResume` is the system's advice.
        let interruptionEnded: (_ shouldResume: Bool) -> Void
        /// Headphones were unplugged or the output otherwise disappeared.
        let outputLost: () -> Void
        let enteredBackground: () -> Void
    }

    private let session = AVAudioSession.sharedInstance()
    private let events: Events

    init(events: Events) {
        self.events = events
        observe()
    }

    /// Other apps play more quietly until `release()`.
    func request() throws {
        try session.setCategory(.playback, mode: .spokenAudio, options: [.duckOthers])
        try session.setActive(true)
    }

    func release() {
        // With another category the app itself, or another plugin, records or plays by now.
        guard session.category == .playback, session.mode == .spokenAudio else { return }
        try? session.setActive(false, options: .notifyOthersOnDeactivation)
    }

    private func observe() {
        let center = NotificationCenter.default
        center.addObserver(
            self,
            selector: #selector(handleInterruption),
            name: AVAudioSession.interruptionNotification,
            object: session
        )
        center.addObserver(
            self,
            selector: #selector(handleRouteChange),
            name: AVAudioSession.routeChangeNotification,
            object: session
        )
        center.addObserver(
            self,
            selector: #selector(handleDidEnterBackground),
            name: UIApplication.didEnterBackgroundNotification,
            object: nil
        )
    }

    @objc private func handleInterruption(_ notification: Notification) {
        guard
            let raw = notification.userInfo?[AVAudioSessionInterruptionTypeKey] as? UInt,
            let type = AVAudioSession.InterruptionType(rawValue: raw)
        else { return }

        switch type {
        case .began:
            events.interruptionBegan()
        case .ended:
            let raw = notification.userInfo?[AVAudioSessionInterruptionOptionKey] as? UInt ?? 0
            let options = AVAudioSession.InterruptionOptions(rawValue: raw)
            events.interruptionEnded(options.contains(.shouldResume))
        @unknown default:
            break
        }
    }

    @objc private func handleRouteChange(_ notification: Notification) {
        guard
            let raw = notification.userInfo?[AVAudioSessionRouteChangeReasonKey] as? UInt,
            let reason = AVAudioSession.RouteChangeReason(rawValue: raw),
            reason == .oldDeviceUnavailable
        else { return }

        events.outputLost()
    }

    @objc private func handleDidEnterBackground() {
        events.enteredBackground()
    }
}
