// swift-tools-version:5.5
import PackageDescription

/// Everything of the iOS plugin that needs neither Tauri nor UIKit, so it builds, and is
/// tested, on the host: `swift test`.
let package = Package(
    name: "TtsCore",
    platforms: [
        .macOS(.v10_15),
        .iOS(.v13),
    ],
    products: [
        .library(name: "TtsCore", targets: ["TtsCore"]),
    ],
    targets: [
        .target(name: "TtsCore"),
        .testTarget(name: "TtsCoreTests", dependencies: ["TtsCore"]),
    ]
)
