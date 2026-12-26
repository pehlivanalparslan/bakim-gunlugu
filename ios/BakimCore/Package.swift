// swift-tools-version:6.0
import PackageDescription

// Arayüzden bağımsız kısım: sözleşme tipleri, Türkçe metinler, API istemcisi.
// Apple'da ek paket yoktur. Linux'ta CryptoKit yerine swift-crypto, sıkıştırma için sistemin zlib'i kullanılır.
#if os(Linux)
let packages: [Package.Dependency] = [.package(url: "https://github.com/apple/swift-crypto.git", exact: "3.15.1")]
let linuxOnly: [Target] = [.systemLibrary(name: "CZlib", path: "Linux/CZlib")]
let needs: [Target.Dependency] = ["CZlib", .product(name: "Crypto", package: "swift-crypto")]
// Swift 6.1'in Observation kitaplığındaki eksik simge, C++ içeren paketle bağlarken hata verir.
let linking: [LinkerSetting] = [.unsafeFlags(["-Xlinker", "--allow-shlib-undefined"])]
#else
let packages: [Package.Dependency] = []
let linuxOnly: [Target] = []
let needs: [Target.Dependency] = []
let linking: [LinkerSetting] = []
#endif

let package = Package(
    name: "BakimCore",
    platforms: [.iOS(.v17), .macOS(.v14), .watchOS(.v10)],
    products: [.library(name: "BakimCore", targets: ["BakimCore"])],
    dependencies: packages,
    targets: [
        .target(name: "BakimCore", dependencies: needs),
        .testTarget(name: "BakimCoreTests", dependencies: ["BakimCore"], linkerSettings: linking),
    ] + linuxOnly
)
