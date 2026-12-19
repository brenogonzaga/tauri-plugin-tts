import SwiftRs
import Tauri
import TtsCore
import UIKit

/// Everything but parsing arguments happens on a queue of its own, in the order the commands
/// arrive: the synthesizer and the audio session take their time to answer.
class TtsPlugin: Plugin {
    private let queue = DispatchQueue(label: "tauri-plugin-tts", qos: .userInitiated)

    private var channel: Channel?
    private var continueInBackground = true

    private lazy var audio = AudioSessionController(events: audioEvents())
    private lazy var speaker = Speaker(
        makeEngine: { [queue] in SystemSpeechEngine(queue: queue) },
        focus: audio,
        emit: { [weak self] in self?.emit($0) }
    )

    // MARK: - Commands

    @objc public func speak(_ invoke: Invoke) throws {
        let args = try invoke.parseArgs(SpeakArgs.self)
        queue.async { [self] in
            let selection = VoiceCatalog.installed()
                .select(voiceId: args.voiceId, language: args.language)
            let speech = Speech(
                text: args.text,
                voiceId: selection.voiceId,
                rate: args.rate,
                pitch: args.pitch,
                volume: args.volume
            )
            speak(
                speech,
                isQueued: args.queueMode == .add,
                warning: selection.warning,
                answering: invoke
            )
        }
    }

    /// Unlike `speak`, never in another voice: hearing this one is the point of the call.
    @objc public func previewVoice(_ invoke: Invoke) throws {
        let args = try invoke.parseArgs(PreviewVoiceArgs.self)
        queue.async { [self] in
            guard VoiceCatalog.installed().contains(args.voiceId) else {
                return invoke.resolve(SpeakResponse(
                    success: false,
                    warning: "Voice '\(args.voiceId)' not found"
                ))
            }
            let speech = Speech(text: args.text, voiceId: args.voiceId)
            speak(speech, isQueued: false, warning: nil, answering: invoke)
        }
    }

    @objc public func stop(_ invoke: Invoke) {
        queue.async { [self] in
            speaker.stop()
            invoke.resolve(["success": true])
        }
    }

    @objc public func getVoices(_ invoke: Invoke) throws {
        let args = try invoke.parseArgs(GetVoicesArgs.self)
        queue.async {
            let voices = VoiceCatalog.installed().voices(speaking: args.language)
            invoke.resolve([
                "voices": voices.map { ["id": $0.id, "name": $0.name, "language": $0.language] }
            ])
        }
    }

    @objc public func isSpeaking(_ invoke: Invoke) {
        queue.async { [self] in
            invoke.resolve(["speaking": speaker.isSpeaking])
        }
    }

    /// The synthesizer needs no setup, so it is always ready.
    @objc public func isInitialized(_ invoke: Invoke) {
        queue.async {
            let count = VoiceCatalog.installed().voices().count
            invoke.resolve(["initialized": true, "voiceCount": count])
        }
    }

    @objc public func pauseSpeaking(_ invoke: Invoke) {
        answer(invoke) { speaker in speaker.pause() }
    }

    @objc public func resumeSpeaking(_ invoke: Invoke) {
        answer(invoke) { speaker in try speaker.resume() }
    }

    @objc public func setBackgroundBehavior(_ invoke: Invoke) throws {
        let args = try invoke.parseArgs(SetBackgroundBehaviorArgs.self)
        queue.async { [self] in
            continueInBackground = args.continueInBackground
            invoke.resolve(["success": true])
        }
    }

    @objc public func setupEventRelay(_ invoke: Invoke) throws {
        let args = try invoke.parseArgs(SetupEventRelayArgs.self)
        queue.async { [self] in
            channel = args.channel
            invoke.resolve()
        }
    }

    // MARK: -

    private struct SpeakResponse: Encodable {
        let success: Bool
        var warning: String?
        var utteranceId: String?
    }

    private func speak(
        _ speech: Speech,
        isQueued: Bool,
        warning: String?,
        answering invoke: Invoke
    ) {
        do {
            let id = try speaker.speak(speech, isQueued: isQueued)
            invoke.resolve(SpeakResponse(success: true, warning: warning, utteranceId: id))
        } catch {
            refuse(invoke, error)
        }
    }

    /// `action` returns why it has no effect, or nil.
    private func answer(_ invoke: Invoke, _ action: @escaping (Speaker) throws -> String?) {
        queue.async { [self] in
            do {
                if let reason = try action(speaker) {
                    invoke.resolve(["success": false, "reason": reason])
                } else {
                    invoke.resolve(["success": true])
                }
            } catch {
                refuse(invoke, error)
            }
        }
    }

    /// All that can fail is the audio session, which a phone call for example holds on to.
    private func refuse(_ invoke: Invoke, _ error: Error) {
        let message = "The audio session is unavailable: \(error.localizedDescription)"
        emit(SpeechEvent(.error, error: message))
        invoke.reject(message, code: "OPERATION_FAILED")
    }

    private func emit(_ event: SpeechEvent) {
        try? channel?.send(event)
    }

    private func audioEvents() -> AudioSessionController.Events {
        func onQueue(_ action: @escaping (TtsPlugin) -> Void) {
            queue.async { [weak self] in self.map(action) }
        }
        return AudioSessionController.Events(
            interruptionBegan: { onQueue { $0.speaker.interruptionBegan() } },
            interruptionEnded: { resume in
                onQueue { $0.speaker.interruptionEnded(shouldResume: resume) }
            },
            outputLost: { onQueue { $0.speaker.outputLost() } },
            enteredBackground: { onQueue { $0.enteredBackground() } }
        )
    }

    private func enteredBackground() {
        guard continueInBackground else { return speaker.enteredBackground() }

        let modes = Bundle.main.object(forInfoDictionaryKey: "UIBackgroundModes") as? [String]
        if speaker.isSpeaking && modes?.contains("audio") != true {
            Logger.error(
                "Speech stops in the background: UIBackgroundModes has no 'audio' entry. Add it, "
                    + "or call setBackgroundBehavior with continueInBackground: false."
            )
        }
    }
}

@_cdecl("init_plugin_tts")
public func initPlugin() -> Plugin {
    TtsPlugin()
}
