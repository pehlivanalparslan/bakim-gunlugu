// swift-tools-version:6.0
import PackageDescription

// Arayüzden bağımsız kısım: sözleşme tipleri, Türkçe metinler, API istemcisi.
let package = Package(
    name: "BakimCore",
    platforms: [.iOS(.v17), .macOS(.v14), .watchOS(.v10)],
    products: [.library(name: "BakimCore", targets: ["BakimCore"])],
    targets: [
        .target(name: "BakimCore"),
        .testTarget(name: "BakimCoreTests", dependencies: ["BakimCore"]),
    ]
)
