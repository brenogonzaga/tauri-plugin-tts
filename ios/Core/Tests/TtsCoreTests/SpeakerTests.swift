import XCTest

@testable import TtsCore

private final class FakeEngine: SpeechEngine {
    weak var delegate: SpeechEngineDelegate?
    var spoken = [String]()
    var calls = [String]()

    func speak(_ speech: Speech, id: String) { spoken.append(id) }
    func stop() { calls.append("stop") }
    func pause() { calls.append("pause") }
    func resume() { calls.append("resume") }

    func report(_ events: UtteranceEvent..., about index: Int = 0) {
        events.forEach { delegate?.speechEngine(utterance: spoken[index], did: $0) }
    }
}

private final class FakeFocus: AudioFocus {
    struct Taken: Error {}

    var isHeld = false
    var isTaken = false

    func request() throws {
        if isTaken { throw Taken() }
        isHeld = true
    }

    func release() { isHeld = false }
}

final class SpeakerTests: XCTestCase {
    private var engines = [FakeEngine]()
    private let focus = FakeFocus()
    private var events = [SpeechEvent]()
    private var ids = [String]()
    private lazy var speaker = Speaker(
        makeEngine: { [unowned self] in
            engines.append(FakeEngine())
            return engines.last!
        },
        focus: focus,
        emit: { [unowned self] in events.append($0) }
    )

    private var engine: FakeEngine { engines.last! }

    /// Events as "start 0", with the number of the utterance in the order they were asked for.
    private var log: [String] {
        events.map { event in
            let name = event.eventType.rawValue.replacingOccurrences(of: "speech:", with: "")
            return event.id.map { "\(name) \(ids.firstIndex(of: $0)!)" } ?? name
        }
    }

    private func say(queued: Bool = false) throws {
        ids.append(try speaker.speak(Speech(text: "Hello"), isQueued: queued))
    }

    func testAnUtteranceStartsFinishesAndGivesTheAudioBack() throws {
        try say()
        XCTAssertTrue(speaker.isSpeaking && focus.isHeld)

        engine.report(.start, .finish)
        XCTAssertEqual(log, ["start 0", "finish 0"])
        XCTAssertFalse(speaker.isSpeaking || focus.isHeld)
    }

    func testSpeakingReplacesEverythingWithAnEngineOfItsOwn() throws {
        try say()
        try say(queued: true)
        engine.report(.start)
        let replaced = engine
        try say()

        XCTAssertEqual(replaced.calls, ["stop"])
        XCTAssertFalse(replaced === engine)
        XCTAssertEqual(log, ["start 0", "cancel 0", "cancel 1"])
        XCTAssertEqual(events.compactMap(\.interrupted), [true, false])

        // What it still has to say about them is no news.
        replaced.report(.finish)
        replaced.report(.start, .cancel, about: 1)
        engine.report(.start, .finish)
        XCTAssertEqual(log.suffix(2), ["start 2", "finish 2"])
        XCTAssertEqual(events.count, 5)
    }

    func testQueuedUtterancesTakeTurnsAndKeepTheAudio() throws {
        try say()
        try say(queued: true)
        engine.report(.start, .finish)
        XCTAssertTrue(focus.isHeld)

        engine.report(.start, .finish, about: 1)
        XCTAssertEqual(log, ["start 0", "finish 0", "start 1", "finish 1"])
        XCTAssertFalse(focus.isHeld)
        XCTAssertEqual(engines.count, 1)
    }

    func testStoppingEndsEverythingOnce() throws {
        try say()
        engine.report(.start)
        speaker.stop()
        speaker.stop()

        XCTAssertEqual(log, ["start 0", "cancel 0"])
        XCTAssertFalse(speaker.isSpeaking || focus.isHeld)
    }

    func testAnUtteranceTheSystemCancelsEnds() throws {
        try say()
        engine.report(.start, .cancel)

        XCTAssertEqual(log, ["start 0", "cancel 0"])
        XCTAssertFalse(focus.isHeld)
    }

    func testPausingAndResuming() throws {
        XCTAssertEqual(speaker.pause(), "Not speaking")
        XCTAssertEqual(try speaker.resume(), "Not paused")

        try say()
        XCTAssertNil(speaker.pause())
        XCTAssertEqual(speaker.pause(), "Already paused")
        engine.report(.start, .pause)
        XCTAssertTrue(speaker.isSpeaking)

        XCTAssertNil(try speaker.resume())
        XCTAssertEqual(try speaker.resume(), "Not paused")
        engine.report(.resume, .finish)
        XCTAssertEqual(engine.calls, ["pause", "resume"])
        XCTAssertEqual(log, ["start 0", "pause 0", "resume 0", "finish 0"])
    }

    func testWhatIsSpokenAfterAPauseIsNotPaused() throws {
        try say()
        _ = speaker.pause()
        speaker.stop()
        try say()
        XCTAssertNil(speaker.pause())

        // Paused during the last word, so it ended all the same.
        engine.report(.start, .finish)
        try say()
        XCTAssertNil(speaker.pause())
    }

    func testSpeechGoesOnAfterAnInterruption() throws {
        try say()
        engine.report(.start)
        speaker.interruptionBegan()
        engine.report(.pause, .pause)
        speaker.interruptionEnded(shouldResume: true)
        engine.report(.resume, .resume)

        XCTAssertEqual(log, ["start 0", "interrupted", "pause 0", "resume 0"])
    }

    func testSpeechThatDoesNotComeBackByItselfSaysSo() throws {
        try say()
        speaker.interruptionBegan()
        engine.report(.pause)
        speaker.interruptionEnded(shouldResume: false)

        XCTAssertEqual(events.map(\.reason), [nil, nil, .interruptionEnded])
        XCTAssertNil(try speaker.resume())
    }

    func testAnInterruptionDoesNotResumeWhatTheUserPaused() throws {
        try say()
        _ = speaker.pause()
        speaker.interruptionBegan()
        speaker.interruptionEnded(shouldResume: true)

        XCTAssertEqual(engine.calls, ["pause"])
        XCTAssertEqual(try speaker.resume(), nil)
    }

    func testAudioThatDoesNotComeBackIsReported() throws {
        try say()
        speaker.interruptionBegan()
        focus.isTaken = true
        speaker.interruptionEnded(shouldResume: true)

        XCTAssertEqual(log, ["interrupted", "error"])
    }

    func testLosingTheOutputOrTheScreenPausesWithAReason() throws {
        speaker.outputLost()
        speaker.enteredBackground()
        XCTAssertEqual(log, [])

        try say()
        speaker.outputLost()
        engine.report(.pause)
        XCTAssertEqual(events.last?.reason, .outputLost)

        _ = try speaker.resume()
        engine.report(.resume)
        speaker.enteredBackground()
        engine.report(.pause)
        XCTAssertEqual(log, ["pause 0", "resume 0", "backgroundPause", "pause 0"])
        XCTAssertEqual(events.map(\.reason), [.outputLost, nil, .enteredBackground, nil])
    }

    func testNothingIsReplacedWhenTheAudioIsTaken() throws {
        try say()
        focus.isTaken = true
        XCTAssertThrowsError(try say())

        engine.report(.start, .finish)
        XCTAssertEqual(log, ["start 0", "finish 0"])
    }

    func testEventsHaveTheShapeRustExpects() throws {
        let event = SpeechEvent(.cancel, id: "a", interrupted: true, reason: .outputLost)
        let json = try JSONSerialization.jsonObject(with: JSONEncoder().encode(event))
        XCTAssertEqual(
            json as? NSDictionary,
            ["eventType": "speech:cancel", "id": "a", "interrupted": true, "reason": "route_change"]
        )
    }
}
