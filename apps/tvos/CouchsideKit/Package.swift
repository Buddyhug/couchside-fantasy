// swift-tools-version: 6.0
import PackageDescription

// Couchside's logic that doesn't need a screen: sources, their logins, provider
// APIs and models. It builds on Linux too, so its tests run on GitHub's Linux
// machines instead of using scarce Mac minutes.
let package = Package(
    name: "CouchsideKit",
    platforms: [.tvOS(.v18), .iOS(.v18), .macOS(.v15)],
    products: [
        .library(name: "CouchsideKit", targets: ["CouchsideKit"]),
    ],
    targets: [
        .target(name: "CouchsideKit"),
        .testTarget(
            name: "CouchsideKitTests",
            dependencies: ["CouchsideKit"],
            exclude: ["Fixtures"]
        ),
    ]
)
