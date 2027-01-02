import BakimCore
import SwiftUI
import WebKit

/// Görüşme, sunucunun kendi sayfasında sürer; uygulama yalnız o sayfayı açar.
struct CallScreen: View {
    let page: CallPage
    let who: String
    let onLeft: (String) -> Void
    @State private var leaving = false

    var body: some View {
        VStack(spacing: 0) {
            SheetHeader(title: tr("Görüntülü görüşme"), closeLabel: tr("Görüşmeden ayrıl")) { leaving = true }
            CallView(page: page, who: who, onLeft: onLeft)
        }
        .background(Palette.background)
        .onAppear { UIApplication.shared.isIdleTimerDisabled = true }
        .onDisappear { UIApplication.shared.isIdleTimerDisabled = false }
        // Yanlışlıkla kapatmak görüşmeyi kesmesin.
        .alert(tr("Görüşmeden ayrılınsın mı?"), isPresented: $leaving) {
            Button(tr("Evet, ayrıl")) { onLeft("") }
            Button(tr("Hayır, kalsın"), role: .cancel) {}
        } message: {
            Text(tr("Randevunun süresi dolmadıysa yeniden katılabilirsiniz."))
        }
    }
}

private struct CallView: UIViewRepresentable {
    let page: CallPage
    let who: String
    let onLeft: (String) -> Void

    func makeCoordinator() -> CallHost { CallHost(page: page, who: who, onLeft: onLeft) }

    func makeUIView(context: Context) -> WKWebView {
        let configuration = WKWebViewConfiguration()
        // Görüşmeden geriye telefonda bir şey kalmaz.
        configuration.websiteDataStore = .nonPersistent()
        configuration.allowsInlineMediaPlayback = true
        configuration.mediaTypesRequiringUserActionForPlayback = []
        configuration.userContentController.add(context.coordinator, name: CallHost.channel)
        let view = WKWebView(frame: .zero, configuration: configuration)
        view.navigationDelegate = context.coordinator
        view.uiDelegate = context.coordinator
        view.allowsLinkPreview = false
        view.isOpaque = false
        view.load(URLRequest(url: page.address, cachePolicy: .reloadIgnoringLocalCacheData))
        return view
    }

    func updateUIView(_ view: WKWebView, context: Context) {}

    static func dismantleUIView(_ view: WKWebView, coordinator: CallHost) {
        coordinator.close()
        // Kamera ve mikrofon ekranla birlikte kapanır.
        view.setCameraCaptureState(.none)
        view.setMicrophoneCaptureState(.none)
        view.stopLoading()
        view.loadHTMLString("", baseURL: nil)
        view.configuration.userContentController.removeScriptMessageHandler(forName: CallHost.channel)
    }
}

/// Bilet, kamera, mikrofon ve sertifika izni yalnız bu sunucunun sayfasına verilir.
@MainActor
private final class CallHost: NSObject, WKNavigationDelegate, WKUIDelegate, WKScriptMessageHandler {
    static let channel = "gorusme"
    private let page: CallPage
    private let who: String
    private var onLeft: ((String) -> Void)?
    private var started = false

    init(page: CallPage, who: String, onLeft: @escaping (String) -> Void) {
        (self.page, self.who, self.onLeft) = (page, who, onLeft)
    }

    func close() { onLeft = nil }

    private func leave(_ text: String) {
        let onLeft = onLeft
        close()
        onLeft?(text)
    }

    private func fail() { leave(tr("Görüşmeye bağlanılamadı. Yeniden deneyin.")) }

    /// Sayfa, kişi görüşmeden ayrılınca veya bağlantı kopunca haber verir.
    func userContentController(_ controller: WKUserContentController, didReceive message: WKScriptMessage) {
        let origin = message.frameInfo.securityOrigin
        if page.owns(scheme: origin.protocol, host: origin.host, port: origin.port) { leave(message.body as? String ?? "") }
    }

    func webView(_ view: WKWebView, didFinish navigation: WKNavigation!) {
        guard !started, onLeft != nil, page.owns(view.url) else { return }
        started = true
        view.evaluateJavaScript(page.start(who: who))
    }

    /// Sayfadan başka adrese gidilmez; 112 bağlantısını iPhone sorarak arar.
    func webView(_ view: WKWebView, decidePolicyFor action: WKNavigationAction) async -> WKNavigationActionPolicy {
        guard let url = action.request.url else { return .cancel }
        if url.scheme == "tel" {
            _ = await UIApplication.shared.open(url)
            return .cancel
        }
        return url == page.address ? .allow : .cancel
    }

    func webView(_ view: WKWebView, decidePolicyFor response: WKNavigationResponse) async -> WKNavigationResponsePolicy {
        guard let status = (response.response as? HTTPURLResponse)?.statusCode, status != 200 else { return .allow }
        fail()
        return .cancel
    }

    /// Evdeki sunucunun sertifikasını bir kuruluş değil güvenlik kodu tanıtır.
    func webView(_ view: WKWebView, respondTo challenge: URLAuthenticationChallenge) async -> (URLSession.AuthChallengeDisposition, URLCredential?) {
        let space = challenge.protectionSpace
        guard page.pinned, space.authenticationMethod == NSURLAuthenticationMethodServerTrust, page.owns(scheme: space.protocol ?? "", host: space.host, port: space.port) else {
            return (.performDefaultHandling, nil)
        }
        guard let trust = space.serverTrust, let certificate = (SecTrustCopyCertificateChain(trust) as? [SecCertificate])?.first,
              page.knows(certificate: SecCertificateCopyData(certificate) as Data) else { return (.cancelAuthenticationChallenge, nil) }
        return (.useCredential, URLCredential(trust: trust))
    }

    func webView(_ view: WKWebView, decideMediaCapturePermissionsFor origin: WKSecurityOrigin, initiatedBy frame: WKFrameInfo, type: WKMediaCaptureType) async -> WKPermissionDecision {
        page.owns(scheme: origin.protocol, host: origin.host, port: origin.port) ? .grant : .deny
    }

    func webView(_ view: WKWebView, didFail navigation: WKNavigation!, withError error: any Error) { fail() }
    func webView(_ view: WKWebView, didFailProvisionalNavigation navigation: WKNavigation!, withError error: any Error) { fail() }
    func webViewWebContentProcessDidTerminate(_ view: WKWebView) { fail() }
}
