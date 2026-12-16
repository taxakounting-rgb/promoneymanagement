// swift-tools-version:5.9
// Pure-Swift domain rules (no UIKit/SwiftUI, no network): validation, exact money,
// the onboarding state machine and the PIN lockout policy. Tested with `swift test`
// on macOS or Linux against the same shared vectors as web and Android.
import PackageDescription

let package = Package(
    name: "ProMoneyCore",
    platforms: [.iOS(.v17), .macOS(.v14)],
    products: [.library(name: "ProMoneyCore", targets: ["ProMoneyCore"])],
    targets: [
        .target(name: "ProMoneyCore"),
        .testTarget(name: "ProMoneyCoreTests", dependencies: ["ProMoneyCore"]),
    ]
)
