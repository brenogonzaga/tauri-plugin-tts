import AVFoundation
import XCTest

@testable import TtsCore

/// With the synthesizer of the host, which is as hard of hearing as the one on iOS.
final class SystemSpeechEngineTests: XCTestCase, SpeechEngineDelegate {
    private let engine = SystemSpeechEngine(queue: .main)
    private var events = [UtteranceEvent]()

    func speechEngine(utterance _: String, did event: UtteranceEvent) { events.append(event) }

    override func setUpWithError() throws {
        try XCTSkipIf(AVSpeechSynthesisVoice.speechVoices().isEmpty, "no voices installed")
        engine.delegate = self
        engine.speak(Speech(text: "Warm up", volume: 0), id: "warm up")
        try wait { self.events.last == .finish }
        events = []
    }

    override func tearDown() { engine.stop() }

    private func say(_ text: String = "one two three four five six") {
        engine.speak(Speech(text: text, volume: 0), id: text)
    }

    private struct TimedOut: Error {
        let line: UInt
        let events: [UtteranceEvent]
        let isSpeaking: Bool
        let isPaused: Bool
    }

    private func wait(
        seconds: TimeInterval = 10, line: UInt = #line, until isDone: @escaping () -> Bool
    ) throws {
        let deadline = Date() + seconds
        while !isDone() {
            guard Date() < deadline else {
                throw TimedOut(
                    line: line, events: events,
                    isSpeaking: engine.synthesizer.isSpeaking,
                    isPaused: engine.synthesizer.isPaused)
            }
            pass(0.005)
        }
    }

    private func pass(_ seconds: TimeInterval) {
        RunLoop.main.run(until: Date() + seconds)
    }

    func testAnUtteranceStoppedRightAwayIsSilent() throws {
        say()
        engine.stop()
        try wait(seconds: 1) { self.events.last == .finish || self.events.last == .cancel }
        // It can take a moment longer to say so itself.
        let end = Date()
        try wait { !self.engine.synthesizer.isSpeaking }
        XCTAssertLessThan(Date().timeIntervalSince(end), 0.5)
    }

    func testAnUtterancePausedRightAwayStaysPaused() throws {
        say()
        engine.pause()
        pass(3)
        XCTAssertEqual(events, [.start, .pause])

        engine.resume()
        try wait { self.events.last == .finish }
        XCTAssertEqual(events, [.start, .pause, .resume, .finish])
    }

    func testAPauseTakenBackBeforeTheEndOfTheWordHasNoEffect() throws {
        say()
        try wait { self.events.last == .start }
        for delay in [0, 0.02, 0.3] {
            engine.pause()
            pass(delay)
            engine.resume()
            pass(0.1)
        }
        try wait { self.events.last == .finish }
    }

    func testAPauseEndsWithTheLastUtterance() throws {
        say("Hi")
        try wait { self.events.last == .start }
        pass(0.4)
        engine.pause()
        pass(1)
        engine.resume()
        try wait { self.events.last == .finish }

        say("Hi")
        try wait { self.events.filter { $0 == .finish }.count == 2 }
    }
}
