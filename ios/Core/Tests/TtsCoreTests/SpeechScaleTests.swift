import XCTest

@testable import TtsCore

final class SpeechScaleTests: XCTestCase {

    func testNormalAndBothEndsAreAVFoundations() {
        XCTAssertEqual(SpeechScale.avFoundationRate(1), 0.5)
        XCTAssertEqual(SpeechScale.avFoundationRate(0.1), 0)
        XCTAssertEqual(SpeechScale.avFoundationRate(4), 1)
        XCTAssertEqual(SpeechScale.avFoundationRate(99), 1)
    }

    /// Multiplying by the default rate reached the maximum at 2.0 already.
    func testEveryStepIsFaster() {
        let rates = [0.1, 0.25, 0.5, 1, 1.5, 2, 3, 4].map(SpeechScale.avFoundationRate)
        XCTAssertEqual(rates, Array(Set(rates)).sorted())
    }
}
