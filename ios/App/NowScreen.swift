import BakimCore
import SwiftUI

/// Şu anki duruma göre öneri ve kişinin kendi ayarlarıyla doz hesabı.
struct NowScreen: View {
    let day: DayModel
    @Environment(\.dismiss) private var dismiss
    @Environment(\.scenePhase) private var scenePhase
    @State private var model: NowModel
    @State private var editing = false
    @State private var estimating = false
    /// Kayıtlardan çıkan, forma taşınan ama henüz kaydedilmemiş değerler.
    @State private var estimated: [DoseEstimate.Draft]?
    @FocusState private var focus: Field?

    private enum Field { case carbs }

    /// Süre her yanıtta ve hesap kalkınca yeniden başlar.
    private struct LifeKey: Equatable { let answers: Int; let calculated: Bool; let active: Bool }

    init(day: DayModel) {
        self.day = day
        _model = State(initialValue: NowModel(day: day))
    }

    var body: some View {
        ZStack {
            if day.signedOut {
                DiarySignIn(model: day)
            } else {
                ScrollViewReader { reader in
                    // Sonuç en üsttedir; aşağıdaki düğmeye basınca oraya gidilir.
                    page.onChange(of: model.calculated) { if model.calculated { withAnimation { reader.scrollTo("top", anchor: .top) } } }
                }
            }
        }
        .task { model.refresh() }
        .task { await model.ai.load() }
        .task(id: LifeKey(answers: model.answers, calculated: model.calculated, active: scenePhase == .active)) {
            // Kalan süre telefon uyurken de azalır; uygulama öne gelince süresi geçmiş rakam hemen kalkar.
            guard scenePhase == .active else { return }
            await model.watch()
        }
        .task(id: LifeKey(answers: 0, calculated: model.dosesComplete, active: scenePhase == .active)) {
            guard scenePhase == .active, let left = model.confirmationLeft else { return }
            if left > 0 {
                do { try await Task.sleep(for: .seconds(left)) } catch { return }
            }
            model.dropOldConfirmation()
        }
        .onChange(of: day.signedOut) {
            guard !day.signedOut else { return }
            model.refresh()
            Task { await model.ai.load() }
        }
        .onDisappear { model.stop() }
        .sheet(isPresented: $editing, onDismiss: { estimated = nil }) { DoseSettingsForm(model: model, estimated: estimated) }
        // Form, hesap ekranı kapandıktan sonra açılır; iki pencere birlikte açılamaz.
        .sheet(isPresented: $estimating, onDismiss: { if estimated != nil { editing = true } }) {
            EstimateScreen(now: model) { estimated = $0 }
        }
    }

    private var page: some View {
        Page {
            VStack(alignment: .leading, spacing: 18) {
                SheetHeader(title: tr("Şimdi ne yapmalı?"), closeLabel: tr("Kapat")) { dismiss() }.id("top")
                VStack(alignment: .leading, spacing: 18) {
                    if !day.personal { Notice { WarningText(tr("Örnek kip: değerler sentetiktir, gerçek karar için kullanmayın.")) } }
                    if let advice = model.advice {
                        if model.calculated { result(advice) }
                        state(advice)
                        AiPanel(model: model.ai, quiet: advice.low)
                        if advice.low { RecheckCard() }
                        if model.needsSettings { invitation }
                        if model.canCalculate { questions }
                    } else if model.busy {
                        ProgressView(tr("Yükleniyor…")).frame(maxWidth: .infinity).padding(.top, 60)
                    }
                }
                .padding(.horizontal, 20)
            }
        }
        .scrollDismissesKeyboard(.interactively)
        .safeAreaInset(edge: .bottom, spacing: 0) {
            if model.canCalculate {
                SubmitBar(title: model.busy ? tr("Hesaplanıyor…") : tr("Hesapla"), message: model.error ?? model.gone, enabled: !model.busy) {
                    focus = nil
                    model.calculate()
                }
            } else if model.advice == nil, !model.busy {
                SubmitBar(title: tr("Yeniden dene"), message: model.error, enabled: true) { model.refresh() }
            }
        }
        .onChange(of: model.calculated) {
            guard model.calculated, let advice = model.advice else { return }
            AccessibilityNotification.Announcement(advice.dose.map { tr("Hesap: {0}", formatUnits($0.units)) } ?? tr("Doz rakamı verilmiyor")).post()
        }
    }

    private func color(_ advice: NowAdvice) -> Color {
        switch advice.level {
        case "VERY_LOW": Palette.rangeVeryLow
        case "LOW", "FALLING": Palette.rangeLow
        case "IN_RANGE": advice.rulesOnly == true ? Palette.rangeLow : Palette.glucose
        case "HIGH": Palette.rangeHigh
        case "VERY_HIGH": Palette.rangeVeryHigh
        default: Palette.textMuted
        }
    }

    private func state(_ advice: NowAdvice) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            if let glucose = advice.glucose {
                VStack(alignment: .leading, spacing: 2) {
                    let time = formatTime(glucose.at), age = formatAge(ageMinutes(glucose.at, now: advice.now))
                    // Güncel ölçüm yoksa son değer büyük yazılmaz ve yönü söylenmez.
                    if advice.level == "UNKNOWN" {
                        Text(tr("Güncel değil")).type(TypeStyle(size: 32, weight: .semibold, maxScale: 1.5))
                        Text(tr("Son: {0}, {1}", "\(glucose.mgDl) mg/dL", time)).type(.bodyStrong)
                        Text("\(age), \(glucose.source)").type(.secondary).foregroundStyle(Palette.textMuted)
                    } else {
                        Text("\(glucose.mgDl) mg/dL").type(TypeStyle(size: 32, weight: .semibold, maxScale: 1.5))
                        Text("\(time), \(age), \(trendText(glucose.changePerMinute)), \(glucose.source)")
                            .type(.secondary).foregroundStyle(Palette.textMuted)
                    }
                }
                .accessibilityElement(children: .combine)
            }
            Text(advice.title).sectionTitle()
            Text(advice.action).type(.body)
            Text(tr("Etkisi süren insülin: {0}", (advice.activeUnits.map { tr("{0} (günlükteki kayıtlara göre)", formatUnits($0)) } ?? tr("bilinmiyor, belirsiz kayıt var"))))
                .type(.secondary).foregroundStyle(Palette.textMuted)
        }
        .card()
        .overlay(alignment: .leading) { Rectangle().fill(color(advice)).frame(width: 6) }
        .clipShape(RoundedRectangle(cornerRadius: Corner.card, style: .continuous))
    }

    @ViewBuilder
    private func result(_ advice: NowAdvice) -> some View {
        if let dose = advice.dose {
            VStack(alignment: .leading, spacing: 8) {
                Text(tr("Ayarlarınıza göre hesap")).sectionTitle()
                Text(formatUnits(dose.units)).type(.total)
                ForEach(dose.steps, id: \.self) { Text($0).type(.body) }
                ForEach(advice.notes, id: \.self) { Text("• \($0)").type(TypeStyle(size: 15)) }
                Text(tr("{0} saatine kadar geçerli. Karar sizin; hiçbir cihaza gönderilmez ve günlüğe yazılmaz. Dozu verdiyseniz kaydını ekleyin.", formatTime(dose.validUntil)))
                    .type(.secondary).foregroundStyle(Palette.textMuted)
            }
            .card()
        } else {
            Notice {
                VStack(alignment: .leading, spacing: 4) {
                    Text(tr("Doz rakamı verilmiyor")).fontWeight(.semibold)
                    ForEach(advice.noDose, id: \.self) { Text("• \($0)") }
                }
            }
        }
    }

    private var invitation: some View {
        VStack(alignment: .leading, spacing: 10) {
            Text(tr("Doz hesabı")).sectionTitle()
            Text(tr("Karbonhidrat oranınızı, düzeltme faktörünüzü, hedefinizi ve insülin etki sürenizi bir kez girin. Uygulama bunları kendiliğinden doldurmaz."))
                .type(.body)
            if model.day.may("settings") {
                Button(tr("Doz ayarlarımı gir")) { editing = true }.buttonStyle(SecondaryButtonStyle())
            } else {
                Text(tr("Bu ayarları değiştirme izniniz yok.")).type(.secondary).foregroundStyle(Palette.textMuted)
            }
            estimateButton
        }
        .card()
    }

    @ViewBuilder
    private var estimateButton: some View {
        if model.day.may("history") {
            Button(tr("K/İ ve İDF'yi kayıtlardan hesapla")) { estimating = true }.buttonStyle(SecondaryButtonStyle())
        }
    }

    @ViewBuilder
    private var questions: some View {
        @Bindable var model = model
        AmountField(label: tr("Şimdi yiyeceğim karbonhidrat"), unit: tr("gram"), text: $model.carbs, color: Palette.meal,
                    hint: tr("Yemeyecekseniz boş bırakın; yalnız düzeltme hesaplanır."), focus: $focus, field: .carbs)
        if model.asksKetones {
            VStack(alignment: .leading, spacing: 6) {
                Text(tr("Keton")).type(TypeStyle(size: 15, weight: .semibold))
                Segments(label: tr("Keton"), options: [("none" as String?, tr("Yok")), ("present", tr("Var")), ("unknown", tr("Ölçmedim"))], selection: $model.ketones)
            }
        }
        Toggle(tr("Son {0} saatte verilen bütün hızlı etkili dozlar (kalem ve pompa) günlükte", formatNumber(model.settings?.actionHours ?? 0)),
               isOn: $model.dosesComplete)
            .type(.bodyStrong)
        Text(tr("Her hesaptan önce yeniden işaretleyin.")).type(.secondary).foregroundStyle(Palette.textMuted)
        estimateButton
        if model.day.may("settings") {
            Button(tr("Doz ayarlarımı değiştir")) { editing = true }.buttonStyle(SecondaryButtonStyle())
        }
    }
}

private struct DoseSettingsForm: View {
    let model: NowModel
    let estimated: Bool
    @Environment(\.dismiss) private var dismiss
    @State private var draft: DoseSettingsDraft
    @State private var busy = false
    @State private var error: String?
    @FocusState private var focus: String?

    init(model: NowModel, estimated: [DoseEstimate.Draft]?) {
        self.model = model
        self.estimated = estimated != nil
        _draft = State(initialValue: DoseSettingsDraft(model.settings, estimated: estimated))
    }

    var body: some View {
        Page {
            VStack(alignment: .leading, spacing: 18) {
                SheetHeader(title: tr("Doz ayarlarım"), closeLabel: tr("Vazgeç")) { dismiss() }
                VStack(alignment: .leading, spacing: 18) {
                    Text(tr("Pompanızda, doz hesaplayıcınızda veya tedavi planınızda yazan kendi değerlerinizi girin. Rapordaki örüntüler, oranın hangi saatte gözden geçirileceğini gösterir."))
                        .type(.body)
                    if estimated {
                        Notice { Text(tr("Kayıtlarınızdan çıkan değerler dolduruldu; kaydetmeden kullanılmaz. Boş kalanları kendi planınızdan yazın.")) }
                    }
                    ForEach($draft.periods) { period($0) }
                    if draft.periods.count < 12 {
                        Button(tr("Saat dilimi ekle")) { draft.periods.append(.init(from: nil)) }.buttonStyle(SecondaryButtonStyle())
                    }
                    number(tr("Hedef şeker (mg/dL)"), $draft.target)
                    number(tr("İnsülinin etki süresi (saat)"), $draft.hours)
                    Text(tr("En az 4 saat olabilir; kısa girilen süre etkisi süren insülini gizler ve dozların üst üste binmesine yol açar."))
                        .type(.secondary).foregroundStyle(Palette.textMuted)
                    number(tr("Tek seferde en yüksek doz (ünite)"), $draft.max)
                    choice(tr("Doz adımı (ünite)")) {
                        Segments(label: tr("Doz adımı"), options: [0.05, 0.1, 0.5, 1].map { ($0 as Double?, formatNumber($0)) }, selection: $draft.step)
                    }
                    choice(tr("İnsülini kendisi ayarlayan bir sistem (Loop, kapalı döngü) kullanıyor musunuz?")) {
                        Segments(label: tr("Otomatik insülin sistemi"), options: [(true as Bool?, tr("Evet")), (false, tr("Hayır"))], selection: $draft.automatic)
                    }
                    if draft.automatic == true {
                        Text(tr("Bu durumda doz rakamı verilmez: sistemin verdiği ve kıstığı insülin burada tam bilinmez. Durum önerileri çalışır."))
                            .type(.secondary).foregroundStyle(Palette.textMuted)
                    }
                }
                .padding(.horizontal, 20)
            }
        }
        .scrollDismissesKeyboard(.interactively)
        .safeAreaInset(edge: .bottom, spacing: 0) {
            SubmitBar(title: busy ? tr("Gönderiliyor…") : tr("Ayarları kaydet"), message: error, enabled: true) { save() }
        }
        .disabled(busy)
        .onChange(of: draft) { error = nil }
        // Yazılanlar yanlışlıkla aşağı kaydırınca kaybolmasın.
        .interactiveDismissDisabled()
    }

    private func period(_ period: Binding<DoseSettingsDraft.Period>) -> some View {
        let id = period.wrappedValue.id, first = id == draft.periods.first?.id
        return VStack(alignment: .leading, spacing: 12) {
            Text(period.wrappedValue.from.map { tr("{0} itibarıyla", $0) } ?? tr("Yeni dilim")).sectionTitle()
            if !first {
                if let from = period.wrappedValue.from {
                    DatePicker(tr("Başlangıç saati"), selection: Binding { date("2026-01-01T\(from):00+03:00") } set: { period.wrappedValue.from = turkeyTime($0) },
                               displayedComponents: .hourAndMinute)
                        .environment(\.timeZone, TimeZone(secondsFromGMT: 3 * 3600)!)
                        .environment(\.locale, Language.locale)
                } else {
                    // Saat tahmin edilmez; kişi dokununca seçici açılır.
                    Button(tr("Başlangıç saatini seç")) { period.wrappedValue.from = "12:00" }.buttonStyle(SecondaryButtonStyle())
                }
            }
            number(tr("1 ünite kaç g karbonhidratı karşılar?"), period.grams, id: "\(id) g")
            number(tr("1 ünite şekeri kaç mg/dL düşürür?"), period.factor, id: "\(id) f")
            if !first {
                Button(tr("Dilimi kaldır")) { draft.periods.removeAll { $0.id == id } }.buttonStyle(SecondaryButtonStyle())
            }
        }
        .card()
    }

    private func number(_ label: String, _ text: Binding<String>, id: String? = nil) -> some View {
        InputField(label: label, focused: focus == (id ?? label)) {
            TextField(label, text: text, prompt: Text(verbatim: "")).keyboardType(.decimalPad).focused($focus, equals: id ?? label)
                .accessibilityLabel(label)
        }
    }

    private func choice<Content: View>(_ title: String, @ViewBuilder _ content: () -> Content) -> some View {
        VStack(alignment: .leading, spacing: 6) {
            Text(title).type(TypeStyle(size: 15, weight: .semibold))
            content()
        }
    }

    private func save() {
        focus = nil
        let next: DoseSettings
        do { next = try draft.settings() } catch {
            self.error = (error as? InvalidEntry)?.message
            return
        }
        busy = true
        Task {
            error = await model.save(next)
            busy = false
            if error == nil { dismiss() }
        }
    }
}
