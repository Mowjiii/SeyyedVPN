// swift-tools-version: 5.9
import PackageDescription

let package = Package(
    name: "Seyyed",
    platforms: [.macOS(.v13)],
    products: [
        .executable(name: "Seyyed", targets: ["Seyyed"])
    ],
    targets: [
        .executableTarget(
            name: "Seyyed",
            path: "Sources"
        )
    ]
)
