import BakimCore
import SwiftUI

/// Bakım sekmesindeki giriş kartı; bitiş günü yaklaşınca Yapılacaklar'da da yazar.
struct LoopSetupCard: View {
    let model: LoopSetupModel

    var body: some View {
        LinkCard(title: tr("Loop veya Trio kurulumu"),
                 note: tr("Uyumlu bir pompanız ve iPhone'unuz varsa Loop veya Trio'yu kendi Apple ve GitHub hesabınızla, Mac olmadan adım adım kurun.")) { model.open() }
    }
}

/// Uyarı, uyumlu cihazlar, GitHub denetimi ve adımlar. Bağlantılar uygulamanın dışında açılır.
struct LoopSetupSheet: View {
    let model: LoopSetupModel
    @State private var read = false
    @State private var github = ""
    /// Başlığına dokunulan bölümler; ilk durumları değişmiştir.
    @State private var turned: Set<String> = []
    @State private var deleting = false
    @FocusState private var typing: Bool

    var body: some View {
        Page {
            VStack(alignment: .leading, spacing: 12) {
                SheetHeader(title: tr("Loop veya Trio kurulumu"), closeLabel: tr("Kapat")) { model.leave() }
                VStack(alignment: .leading, spacing: 12) {
                    if let view = model.view {
                        if view.accepted { guide(view) } else { consent(view) }
                    } else if let message = model.message {
                        Notice { WarningText(tr("Kurulum adımları alınamadı.") + " " + message) }
                        Button(tr("Yeniden dene")) { Task { await model.load() } }.buttonStyle(SecondaryButtonStyle())
                    } else {
                        ProgressView(tr("Yükleniyor…")).frame(maxWidth: .infinity).padding(.top, 120)
                    }
                }
                .padding(.horizontal, 12)
            }
        }
        .task {
            await model.load()
            github = model.view?.github ?? ""
        }
    }

    private func muted(_ text: String) -> some View { Text(text).type(.secondary).foregroundStyle(Palette.textMuted) }
    private func save(_ input: LoopSetupInput) { Task { await model.save(input) } }

    @ViewBuilder
    private var problem: some View {
        if let message = model.message { Notice { WarningText(message) } }
    }

    private func bullets(_ lines: [String]) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            ForEach(lines, id: \.self) { line in
                HStack(alignment: .firstTextBaseline, spacing: 8) {
                    Text("•").accessibilityHidden(true)
                    Text(line)
                }
                .type(.body)
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }

    @ViewBuilder
    private func consent(_ view: LoopSetup) -> some View {
        VStack(alignment: .leading, spacing: 12) {
            Text(tr("Başlamadan önce")).sectionTitle()
            bullets(view.warnings)
            Toggle(tr("Okudum. Kurulumun ve kullanımın sorumluluğu bende."), isOn: $read).type(.bodyStrong).tint(Palette.accent)
        }
        .card()
        problem
        Button(tr("Devam et")) { save(LoopSetupInput(accepted: true)) }.buttonStyle(PrimaryButtonStyle()).disabled(!read || model.busy)
    }

    @ViewBuilder
    private func guide(_ view: LoopSetup) -> some View {
        VStack(alignment: .leading, spacing: 12) {
            Text(tr("Hangisini kuracaksınız?")).sectionTitle()
            Segments(label: tr("Uygulama"), options: view.apps.map { ($0.code, $0.name) },
                     selection: Binding { view.app ?? "" } set: { if $0 != view.app { save(view.choosing($0)) } })
                .disabled(model.busy)
            ForEach(view.apps, id: \.code) { muted("\($0.name): \($0.about)") }
        }
        .card()
        problem
        if let build = view.build {
            if build.urgent { Notice { WarningText(build.text) } } else { muted(build.text).padding(.horizontal, 8) }
        }
        VStack(alignment: .leading, spacing: 0) {
            fold("devices", tr("Uyumlu pompa ve sensörler"), open: view.app == nil) { devices(view) }
            Divider()
            fold("warnings", tr("Uyarılar"), open: false) { bullets(view.warnings) }
        }
        .card()
        if let name = view.name {
            check(view)
            VStack(alignment: .leading, spacing: 0) {
                Text(tr("{0} kurulum adımları", name)).sectionTitle()
                muted(view.progress).padding(.bottom, 8)
                ForEach(Array(view.steps.enumerated()), id: \.element.code) { index, step in
                    if index > 0 { Divider() }
                    // Durum değişince sıradaki adım açılır.
                    fold(step.code + step.status, "\(index + 1). \(step.title)", step.statusText, open: step.needsLook) { content(step, view) }
                }
            }
            .card()
        }
        muted(view.note).padding(.horizontal, 8)
        Button(tr("Kurulum kaydını sil"), role: .destructive) { deleting = true }
            .buttonStyle(SecondaryButtonStyle())
            .disabled(model.busy)
            .confirmationDialog(tr("Kurulum kaydını sil"), isPresented: $deleting, titleVisibility: .visible) {
                Button(tr("Evet, sil"), role: .destructive) {
                    Task {
                        await model.delete()
                        (read, github, turned) = (false, model.view?.github ?? "", [])
                    }
                }
                Button(tr("Hayır, kalsın"), role: .cancel) {}
            } message: {
                Text(tr("İşaretleriniz ve GitHub adınız bu günlükten silinir, süre hatırlatması durur. Telefondaki Loop veya Trio'ya dokunulmaz."))
            }
    }

    private func devices(_ view: LoopSetup) -> some View {
        ForEach(view.devices, id: \.title) { group in
            Text(group.title).sectionTitle()
            ForEach(group.items, id: \.name) { device in
                VStack(alignment: .leading, spacing: 2) {
                    Text(device.name).type(.bodyStrong)
                    Text(verbatim: "Loop: \(device.loop) · Trio: \(device.trio)").type(.body)
                    muted(device.note)
                }
                .accessibilityElement(children: .combine)
            }
        }
    }

    private func check(_ view: LoopSetup) -> some View {
        VStack(alignment: .leading, spacing: 12) {
            Text(tr("Sonuçları GitHub'dan denetle")).sectionTitle()
            InputField(label: tr("GitHub adınız"), focused: typing) {
                TextField("", text: $github)
                    .textInputAutocapitalization(.never)
                    .autocorrectionDisabled()
                    .keyboardType(.asciiCapable)
                    .focused($typing)
                    .accessibilityLabel(tr("GitHub adınız"))
            }
            muted(tr("Yalnız hesabınızın herkese açık adını yazın; şifre, anahtar veya jeton yazmayın. Çalışmaların sonucu herkese açık sayfadan okunur."))
            Button(model.busy ? tr("Bekleyin…") : tr("Denetle")) {
                typing = false
                Task { await model.check(github: github) }
            }
            .buttonStyle(PrimaryButtonStyle())
            .disabled(model.busy || github.trimmingCharacters(in: .whitespaces).isEmpty)
            if let at = view.checkedAt { muted(tr("Son denetim: {0}", formatDateTime(at))) }
        }
        .card()
    }

    @ViewBuilder
    private func content(_ step: LoopStep, _ view: LoopSetup) -> some View {
        if let message = step.message { Notice { WarningText(message) } }
        bullets(step.lines)
        ForEach(step.links, id: \.url) { link in
            if let url = URL(string: link.url) { Link(link.name, destination: url).type(.bodyStrong).frame(minHeight: 44) }
        }
        if step.code == "build" { buildDay(view) }
        // GitHub'da görülen sonuç elle değiştirilmez.
        if step.by != "github" {
            Toggle(tr("Bu adımı tamamladım"), isOn: Binding { view.done.contains(step.code) } set: { _ in save(view.marking(step.code)) })
                .type(.bodyStrong).tint(Palette.accent).disabled(model.busy)
        }
    }

    @ViewBuilder
    private func buildDay(_ view: LoopSetup) -> some View {
        let today = turkeyDay(.now)
        Toggle(tr("Derleme günü (denetim kullanmıyorsanız)"), isOn: Binding { view.builtOn != nil } set: { save(view.built(on: $0 ? today : nil)) })
            .type(.bodyStrong).tint(Palette.accent).disabled(model.busy)
        if let day = view.builtOn {
            DatePicker(tr("Tarih"), selection: Binding { date("\(day)T12:00:00+03:00") } set: { save(view.built(on: turkeyDay($0))) },
                       in: ...date("\(today)T23:59:59+03:00"), displayedComponents: .date)
                .disabled(model.busy)
                .turkishPicker()
        }
        muted(tr("Süre bu günden 90 gün sonra dolar; 30, 7 ve 1 gün kala hatırlatılır."))
    }

    /// Başlığına dokununca açılan bölüm.
    private func fold<Content: View>(_ key: String, _ title: String, _ status: String? = nil, open: Bool, @ViewBuilder content: @escaping () -> Content) -> some View {
        DisclosureGroup(isExpanded: Binding { open != turned.contains(key) } set: { _ in turned.formSymmetricDifference([key]) }) {
            VStack(alignment: .leading, spacing: 12) { content() }.frame(maxWidth: .infinity, alignment: .leading).padding(.bottom, 12)
        } label: {
            VStack(alignment: .leading, spacing: 2) {
                Text(title).type(.bodyStrong).foregroundStyle(Palette.text)
                if let status { muted(status) }
            }
            .multilineTextAlignment(.leading)
            .frame(maxWidth: .infinity, minHeight: 52, alignment: .leading)
        }
        .tint(Palette.accent)
    }
}
