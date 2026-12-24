import BakimCore
import SwiftUI

/// Sesli veya yazılı komut. Hiçbir komut kendiliğinden kayıt oluşturmaz; kayıt formu açılır.
struct VoiceSheet: View {
    /// Günlükten veya canlı kaynaktan yanıt getirir.
    let ask: (VoiceCommand.Question) async -> String
    /// Komutu uygulamak üzere pencereyi kapatır; uygulanamayacaksa nedenini döndürür.
    let apply: (VoiceCommand, String) -> String?
    let close: () -> Void
    @State private var listener = Listener()
    @State private var text = ""
    @State private var reply: String?
    @State private var help = false
    @State private var asking: Task<Void, Never>?
    @FocusState private var focused: Bool

    var body: some View {
        Page {
            VStack(alignment: .leading, spacing: 20) {
                SheetHeader(title: tr("Sesli komut"), closeLabel: tr("Kapat"), close: close)
                VStack(alignment: .leading, spacing: 16) {
                    if Language.code != "tr" { Notice { Text(tr("Sesli komutlar şimdilik yalnız Türkçe anlaşılır.")) } }
                    microphone
                    if let problem = listener.problem { Notice { WarningText(problem) } }
                    InputField(label: tr("Söylenen veya yazılan komut"), focused: focused) {
                        TextField(tr("Söylenen veya yazılan komut"), text: Binding { text } set: { text = String($0.prefix(200)) }, prompt: Text(verbatim: ""))
                            .accessibilityLabel(tr("Söylenen veya yazılan komut"))
                            .submitLabel(.go)
                            .focused($focused)
                            .onSubmit { run(text) }
                    }
                    Button(tr("Uygula")) { run(text) }
                        .buttonStyle(SecondaryButtonStyle())
                        .disabled(listener.listening || text.trimmingCharacters(in: .whitespaces).isEmpty)
                    if let reply { Text(reply).type(.section).card() }
                    if help { examples } else { Button(tr("Neler söyleyebilirim?")) { help = true }.buttonStyle(SecondaryButtonStyle()) }
                    Text(tr("Kayıt komutu yalnız formu doldurur; siz Kaydet'e basmadan hiçbir şey kaydedilmez."))
                        .type(.secondary).foregroundStyle(Palette.textMuted)
                }
                .padding(.horizontal, 20)
            }
        }
        .scrollDismissesKeyboard(.interactively)
        // Pencere mikrofon düğmesiyle açılır; ikinci bir dokunuş istenmez. VoiceOver'ın sesi komut sanılmasın diye o açıkken beklenir.
        .task { if !UIAccessibility.isVoiceOverRunning { listener.start(run) } }
        .onDisappear {
            asking?.cancel()
            listener.cancel()
        }
    }

    @ViewBuilder
    private var microphone: some View {
        if !listener.available {
            Notice {
                WarningText(tr("Bu telefon konuşmayı kendi içinde tanıyamıyor. Sesiniz başka bir şirkete gönderilmesin diye mikrofon kapalı. Komutu yazabilir veya klavyenizin mikrofonunu kullanabilirsiniz."))
            }
        } else if listener.listening {
            HStack(spacing: 10) {
                Image(systemName: "mic.fill").font(.system(size: 26)).accessibilityHidden(true)
                Text(tr("Dinleniyor…")).type(.section)
            }
            .foregroundStyle(Palette.accent)
            .frame(maxWidth: .infinity)
            if !listener.heard.isEmpty { Text(listener.heard).type(.question) }
            Button(tr("Dinlemeyi bitir")) { listener.stop() }.buttonStyle(PrimaryButtonStyle())
        } else {
            Button(tr("Konuş")) {
                reply = nil
                focused = false
                listener.start(run)
            }
            .buttonStyle(PrimaryButtonStyle())
        }
    }

    /// Sözler çevrilmez: komutlar şimdilik yalnız Türkçe anlaşılır.
    private var examples: some View {
        VStack(alignment: .leading, spacing: 12) {
            Text(tr("Neler söyleyebilirim?")).sectionTitle()
            example(tr("Kayıt"), "\"4 ünite insülin yaptım\", \"Yarım saat önce 45 gram karbonhidrat makarna yedim\", \"Şekerim 112\"")
            example(tr("Soru"), "\"Şekerim kaç?\", \"Bugün ne kadar insülin yaptım?\", \"Şimdi ne yapmalıyım?\"")
            example(tr("Diğer kayıtlar"), "\"Egzersiz ekle\", \"Keton ekle\", \"İlaç ekle\", \"Not ekle\"")
            example(tr("Gezinme"), "\"Raporu aç\", \"Bakımı aç\", \"Dünü göster\", \"Ayarları aç\"")
        }
        .card()
    }

    private func example(_ title: String, _ list: String) -> some View {
        VStack(alignment: .leading, spacing: 2) {
            Text(title).type(.bodyStrong)
            Text(list).type(.secondary).foregroundStyle(Palette.textMuted)
        }
    }

    private func say(_ answer: String) {
        reply = answer
        AccessibilityNotification.Announcement(answer).post()
        Talk.shared.say(answer)
    }

    private func run(_ spoken: String) {
        guard !spoken.trimmingCharacters(in: .whitespaces).isEmpty else { return }
        asking?.cancel()
        focused = false
        text = spoken
        reply = nil
        let command = understand(spoken)
        switch command {
        case .help: help = true
        case .ask(let question) where question != .now:
            reply = tr("Günlüğe bakılıyor…")
            asking = Task {
                let answer = await ask(question)
                if !Task.isCancelled { say(answer) }
            }
        default:
            if command == .unknown { help = true }
            if let reason = apply(command, spoken) { say(reason) }
        }
    }
}

/// Formu veya yazı alanını sesle doldurur. Telefon konuşmayı kendi içinde tanıyamıyorsa görünmez.
struct Dictate: View {
    let label: String
    let onText: (String) -> Void
    @State private var listener = Listener()

    var body: some View {
        if listener.available {
            VStack(alignment: .leading, spacing: 8) {
                ToolButton(symbol: listener.listening ? "stop.fill" : "mic", title: listener.listening ? tr("Dinlemeyi bitir") : label, wide: true) {
                    if listener.listening { listener.stop() } else { listener.start(onText) }
                }
                if listener.listening {
                    Text(listener.heard.isEmpty ? tr("Dinleniyor…") : listener.heard).type(.secondary).foregroundStyle(Palette.textMuted)
                }
                if let problem = listener.problem { Notice { WarningText(problem) } }
            }
            .onDisappear { listener.cancel() }
        }
    }
}

/// Uzun serbest yazının altında durur; söyleneni sona ekler.
struct DictateNote: View {
    @Binding var text: String
    let limit: Int

    var body: some View {
        Dictate(label: tr("Sesle yaz")) {
            let old = text.trimmingCharacters(in: .whitespaces)
            text = String((old.isEmpty ? $0 : "\(old) \($0)").prefix(limit))
        }
    }
}

/// Simgeli küçük düğme.
struct ToolButton: View {
    let symbol: String
    let title: String
    var wide = false
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            HStack(spacing: 8) {
                Image(systemName: symbol).font(.system(size: 16, weight: .semibold))
                Text(title).type(TypeStyle(size: 15, weight: .semibold, maxScale: wide ? .infinity : 1.4))
            }
            .foregroundStyle(Palette.text)
            .padding(.horizontal, 14)
            .frame(maxWidth: wide ? .infinity : nil)
            .tall(44)
            .background(Palette.surface, in: RoundedRectangle(cornerRadius: 14, style: .continuous))
            .overlay { RoundedRectangle(cornerRadius: 14, style: .continuous).strokeBorder(Palette.line) }
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityLabel(title)
    }
}
