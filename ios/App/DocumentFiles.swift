import BakimCore
import SwiftUI
import UniformTypeIdentifiers
import VisionKit

/// Belgedeki küçük yazı okunabilsin diye öğün fotoğrafından büyük tutulur.
let documentPixels = 2400

/// Dosyalar'dan seçilen veya başka uygulamadan paylaşılan dosyayı okur.
func pickedFile(_ url: URL) -> PickedFile {
    let scoped = url.startAccessingSecurityScopedResource()
    defer { if scoped { url.stopAccessingSecurityScopedResource() } }
    return PickedFile(name: url.lastPathComponent, data: try? Data(contentsOf: url))
}

/// Paylaşılan dosyayı iOS uygulamanın Inbox klasörüne kopyalar; şifresiz kopya telefonda kalmasın diye okununca silinir.
func sharedFile(_ url: URL) -> PickedFile? {
    guard url.isFileURL else { return nil }
    let file = pickedFile(url)
    if url.deletingLastPathComponent().lastPathComponent == "Inbox" { try? FileManager.default.removeItem(at: url) }
    return file
}

/// Açılan belgenin geçici kopyası; önizleme kapanınca ve yeni belge açılırken silinir.
enum OpenedDocument {
    private static var folder: URL { FileManager.default.temporaryDirectory.appending(path: "belge") }

    static func write(_ data: Data, type: String) -> URL? {
        clear()
        let url = folder.appending(path: type == NewFile.pdf ? "belge.pdf" : "belge.jpg")
        do {
            try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
            try data.write(to: url, options: .completeFileProtection)
            return url
        } catch { return nil }
    }

    static func clear() { try? FileManager.default.removeItem(at: folder) }
}

/// Sistemin belge tarayıcısı: kenarları bulur, sayfaları düzeltir. Bütün sayfalar tek PDF olur; vazgeçilirse nil verir.
struct DocumentScanner: UIViewControllerRepresentable {
    let done: (Data?) -> Void

    func makeUIViewController(context: Context) -> VNDocumentCameraViewController {
        let scanner = VNDocumentCameraViewController()
        scanner.delegate = context.coordinator
        return scanner
    }

    func updateUIViewController(_ scanner: VNDocumentCameraViewController, context: Context) {}

    func makeCoordinator() -> Coordinator { Coordinator(done: done) }

    @MainActor
    final class Coordinator: NSObject, @preconcurrency VNDocumentCameraViewControllerDelegate {
        let done: (Data?) -> Void

        init(done: @escaping (Data?) -> Void) { self.done = done }

        func documentCameraViewController(_ controller: VNDocumentCameraViewController, didFinishWith scan: VNDocumentCameraScan) {
            // A4, 72 nokta/inç. Sayfa görüntüsü JPEG olarak gömülür; dosya küçük kalır.
            let pdf = UIGraphicsPDFRenderer(bounds: CGRect(x: 0, y: 0, width: 595, height: 842)).pdfData { page in
                for index in 0..<scan.pageCount {
                    autoreleasepool {
                        guard let jpeg = scan.imageOfPage(at: index).jpegData(compressionQuality: 0.9).flatMap({ smallJpeg($0, pixels: documentPixels) }),
                              let image = UIImage(data: jpeg) else { return }
                        let scale = 595 / image.size.width
                        let bounds = CGRect(x: 0, y: 0, width: 595, height: image.size.height * scale)
                        page.beginPage(withBounds: bounds, pageInfo: [:])
                        image.draw(in: bounds)
                    }
                }
            }
            done(pdf)
        }

        func documentCameraViewControllerDidCancel(_ controller: VNDocumentCameraViewController) { done(nil) }
        func documentCameraViewController(_ controller: VNDocumentCameraViewController, didFailWithError error: Error) { done(nil) }
    }
}
