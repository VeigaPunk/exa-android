// swift-tools-version:5.10
import PackageDescription

/// Platform-neutral core of the iOS app: models, provider clients, auth, thread storage and export.
/// Builds and tests on Linux (no Apple frameworks); the app target supplies the URLSession transport,
/// the Keychain store and the web sign-in sheet.
let package = Package(
    name: "ExaCore",
    platforms: [.iOS(.v16), .macOS(.v13)],
    products: [
        .library(name: "ExaCore", targets: ["ExaCore"]),
    ],
    targets: [
        .target(name: "ExaCore", path: "Sources/ExaCore"),
        .testTarget(
            name: "ExaCoreTests",
            dependencies: ["ExaCore"],
            path: "Tests/ExaCoreTests",
            resources: [.copy("Fixtures")]
        ),
    ]
)
