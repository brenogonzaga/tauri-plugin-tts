import XCTest

@testable import TtsCore

final class VoiceCatalogTests: XCTestCase {

    private let catalog = VoiceCatalog(
        voices: ["en-AU", "en-US", "pt-BR", "pt-PT"].map {
            VoiceInfo(id: $0.lowercased(), name: $0, language: $0)
        },
        // AVFoundation answers with an American voice when it has none for a region.
        preferredId: { $0.hasPrefix("en") ? "en-us" : nil }
    )

    private func assertSelects(
        _ spoken: String?,
        warning: String? = nil,
        voiceId: String? = nil,
        language: String? = nil,
        line: UInt = #line
    ) {
        XCTAssertEqual(
            catalog.select(voiceId: voiceId, language: language),
            Selection(voiceId: spoken, warning: warning),
            line: line
        )
    }

    func testALanguageMatchesItsRegionsAndAnySpelling() {
        XCTAssertTrue(VoiceCatalog.languageMatches("pt-BR", filter: "pt"))
        XCTAssertTrue(VoiceCatalog.languageMatches("pt-BR", filter: "PT_br"))
        XCTAssertFalse(VoiceCatalog.languageMatches("pt-BR", filter: "pt-PT"))
        XCTAssertFalse(VoiceCatalog.languageMatches("en-US", filter: "US"))
        XCTAssertFalse(VoiceCatalog.languageMatches("fil-PH", filter: "fi"))
    }

    func testVoicesAreFilteredByLanguage() {
        XCTAssertEqual(catalog.voices().count, 4)
        XCTAssertEqual(catalog.voices(speaking: "pt").map(\.id), ["pt-br", "pt-pt"])
        XCTAssertEqual(catalog.voices(speaking: "ja"), [])
    }

    func testAnInstalledVoiceWinsOverTheLanguage() {
        assertSelects("pt-br", voiceId: "pt-br", language: "en")
        assertSelects(nil)
    }

    func testALanguageIsSpokenByTheVoicePreferredForItOrElseTheFirst() {
        assertSelects("en-us", language: "en")
        assertSelects("en-au", language: "en-AU")
        assertSelects("pt-br", language: "pt")
        for missing in ["ja", "en-ZZ"] {
            assertSelects(
                nil,
                warning: "Language '\(missing)' has no installed voice, using the default voice",
                language: missing
            )
        }
    }

    func testAMissingVoiceIsReplacedByOneOfTheLanguage() {
        assertSelects(
            "en-us",
            warning: "Voice 'gone' not found, using 'en-us' instead",
            voiceId: "gone",
            language: "en"
        )
        assertSelects(
            nil, warning: "Voice 'gone' not found, using the default voice", voiceId: "gone"
        )
    }

    func testTheVoicesOfTheSystemAreComplete() {
        for voice in VoiceCatalog.installed().voices() {
            XCTAssertFalse(voice.id.isEmpty || voice.name.isEmpty || voice.language.isEmpty)
        }
    }
}
