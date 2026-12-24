import BakimCore
import SwiftUI

struct DailyScreen: View {
    let model: DayModel
    let sharing: SharingModel
    @State private var filter = Filter.all
    @State private var open: Item?
    /// Ayrıntı ekranı kapanınca düzeltme formu açılır; iki ekran üst üste açılamaz.
    @State private var editing: CareEvent?
    @Environment(\.scenePhase) private var scenePhase
    @State private var sensorOpen = false
    @State private var basalOpen = false

    var body: some View {
        // Group olsaydı içerik değişince .task yeniden çalışır ve gün baştan yüklenirdi.
        ZStack {
            switch model.state {
            case .loading:
                ProgressView("Yükleniyor…").frame(maxWidth: .infinity, maxHeight: .infinity).background(Palette.background)
            case .failed(let message):
                failed(message)
            case .loaded(let view):
                day(view)
            case .notShared:
                notShared
            case .signedOut:
                // Kayıt formu açıksa giriş orada istenir.
                DiarySignIn(model: model)
            }
        }
        .task(id: scenePhase == .active && open == nil) {
            guard scenePhase == .active, open == nil else { return }
            while !Task.isCancelled {
                model.refresh()
                try? await Task.sleep(for: .seconds(60))
            }
        }
        .onChange(of: model.notice) {
            if let notice = model.notice { AccessibilityNotification.Announcement(notice).post() }
        }
        .sheet(item: $open, onDismiss: {
            if let event = editing { model.edit(event) }
            editing = nil
        }) { item in
            DetailSheet(item: item, view: model.view, write: model.may("write"), setSeparate: { await model.setSeparate($0, $1) }) {
                editing = $0
                open = nil
            }
        }
        .sheet(isPresented: Binding { sharing.opened } set: { if !$0 { sharing.leave() } }) { SharingSheet(model: sharing) }
        .sheet(isPresented: Binding { model.advising } set: { model.advising = $0 }, onDismiss: { if !model.signedOut { model.retry() } }) { NowScreen(day: model) }
    }

    private func failed(_ message: String) -> some View {
        Page {
            VStack(spacing: 16) {
                Image(systemName: "wifi.exclamationmark").font(.system(size: 40)).foregroundStyle(Palette.textMuted)
                    .accessibilityHidden(true)
                Text("Veri alınamadı").type(.question).accessibilityAddTraits(.isHeader)
                Text("Bu, kayıt olmadığı anlamına gelmez. \(message)")
                    .type(.body).foregroundStyle(Palette.textMuted).multilineTextAlignment(.center)
                Button("Yeniden dene") { model.retry() }.buttonStyle(PrimaryButtonStyle())
                Button("Bugüne dön") { model.load("today") }.buttonStyle(SecondaryButtonStyle())
                if model.personal { DisconnectButton(model: model) } else { connectButton }
            }
            .padding(.horizontal, 20)
            .padding(.top, 120)
        }
    }

    private var notShared: some View {
        Page {
            VStack(alignment: .leading, spacing: 16) {
                Text("Günlük").type(.title).accessibilityAddTraits(.isHeader)
                Text("Şeker, insülin ve öğün kayıtları sizinle paylaşılmıyor.").type(.body)
                if model.seesCare {
                    Text("Size açılan bölümler Bakım sekmesindedir.").type(.secondary).foregroundStyle(Palette.textMuted)
                }
                connection
                DisconnectButton(model: model)
            }
            .padding(.horizontal, 12)
            .padding(.top, 20)
        }
    }

    private var connectButton: some View {
        Button("Kişisel günlüğe bağlan") { model.openConnect() }.buttonStyle(SecondaryButtonStyle())
    }

    private func day(_ view: DayView) -> some View {
        Page {
            VStack(alignment: .leading, spacing: 12) {
                header(view)
                Text(model.personal ? "Kişisel günlük, saat \(formatDateTime(view.now)) (Türkiye)."
                    : "Örnek veri, örnek saat \(formatDateTime(view.now)) (Türkiye).")
                    .type(TypeStyle(size: 13)).foregroundStyle(Palette.textMuted)
                    .multilineTextAlignment(.center).frame(maxWidth: .infinity)
                if !model.personal { connectButton }
                if let notice = model.notice {
                    HStack(alignment: .firstTextBaseline, spacing: 12) {
                        Image(systemName: "checkmark.circle").foregroundStyle(Palette.accent).accessibilityHidden(true)
                        Text(notice).type(.body)
                    }
                    .card()
                    .accessibilityElement(children: .combine)
                }
                if let hidden = view.hiddenText {
                    Text("Sizinle paylaşılmayanlar: \(hidden).").type(.secondary).foregroundStyle(Palette.textMuted).padding(.horizontal, 8)
                }
                if let overview = view.overview { OverviewCard(overview: overview) }
                if view.shares("glucose") { DayChart(view: view).card().id(view.day) }
                if view.day == view.today, model.may("dose") {
                    Button("Şimdi ne yapmalı?") { model.advising = true }.buttonStyle(SecondaryButtonStyle())
                }
                if view.shares("insulin") { InsulinTotal(view: view) { open = $0 }.card() }
                records(view).padding(.top, 16)
                connection.padding(.top, 16)
            }
            .padding(.horizontal, 12)
            .padding(.top, 20)
        }
    }

    @ViewBuilder
    private var connection: some View {
        if let login = model.login {
            VStack(alignment: .leading, spacing: 12) {
                VStack(alignment: .leading, spacing: 1) {
                    if let me = model.me {
                        Text(me.name + (me.until.map { " olarak girdiniz. Erişiminiz \(formatDateTime($0)) zamanına kadar." } ?? " (günlük sahibi) olarak girdiniz."))
                    }
                    Text("Sunucu: \(login.address)")
                }
                .type(.secondary).foregroundStyle(Palette.textMuted).padding(.horizontal, 8)
                .accessibilityElement(children: .combine)
                if model.me != nil, model.may("sharing") {
                    LinkCard(title: "Paylaşım", note: "Kişiler, izinler ve erişim geçmişi") { sharing.open() }
                }
                Button("Çıkış yap") { model.signOut() }.buttonStyle(SecondaryButtonStyle())
            }
        }
    }

    private func header(_ view: DayView) -> some View {
        let title = dayTitle(view.day, today: view.today)
        return HStack(spacing: 8) {
            if model.may("history") {
                SquareButton(symbol: "chevron.left", label: "Önceki gün") { model.load(addDays(view.day, -1)) }
            }
            VStack(spacing: 0) {
                Text(title).type(.title)
                Text(formatDay(view.day)).type(.secondary).foregroundStyle(Palette.textMuted)
            }
            .multilineTextAlignment(.center)
            .frame(maxWidth: .infinity)
            .accessibilityElement(children: .ignore)
            .accessibilityLabel("\(title), \(formatDay(view.day))")
            .accessibilityAddTraits(.isHeader)
            if model.may("history") {
                SquareButton(symbol: "chevron.right", label: "Sonraki gün") {
                    let next = addDays(view.day, 1)
                    model.load(next == view.today ? "today" : next)
                }
                .disabled(view.day == view.today)
            }
        }
        .padding(.horizontal, 8)
    }

    private func records(_ view: DayView) -> some View {
        let folded = FoldedItems(toItems(view.events, filter))
        return VStack(alignment: .leading, spacing: 12) {
            Text("Kayıtlar").type(.title).accessibilityAddTraits(.isHeader).padding(.horizontal, 8)
            ViewThatFits(in: .horizontal) {
                HStack(spacing: 8) { chips(view) }
                VStack(spacing: 8) { chips(view) }
            }
            if folded.items.isEmpty && folded.sensor.isEmpty && folded.basal.isEmpty {
                Text("Bu gün ve filtre için kayıt yok. " + (view.shares("insulin") && view.shares("meals")
                    ? "Kayıt olmaması, insülin verilmediği veya öğün yenmediği anlamına gelmez." : "Paylaşılmayan kayıtlar burada görünmez."))
                    .type(.body).card()
            } else {
                VStack(spacing: 0) {
                    ForEach(folded.items) { item in
                        let row = shortRow(item.events[0])
                        recordButton(item, RecordRow(kind: kind(item.events[0]), title: row.title, notes: row.notes,
                                                     value: row.value, muted: !row.counted))
                    }
                    if !folded.sensor.isEmpty { sensorGroup(folded) }
                    if !folded.basal.isEmpty { basalGroup(folded, total: view.summary.basal) }
                }
                .rowCard()
            }
        }
    }

    private func chips(_ view: DayView) -> some View {
        ForEach(Filter.allCases.filter { $0.shown(in: view) }, id: \.self) { option in
            let on = option == filter
            Button { filter = option } label: {
                Text(option.rawValue)
                    .type(TypeStyle(size: 15, weight: .semibold))
                    .fixedSize()
                    .foregroundStyle(on ? Palette.background : Palette.text)
                    .padding(.horizontal, 12)
                    .frame(maxWidth: .infinity, minHeight: 44)
                    .background(on ? Palette.text : Palette.surface, in: RoundedRectangle(cornerRadius: 14, style: .continuous))
                    .outlined(14)
                    .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityAddTraits(on ? .isSelected : [])
        }
    }

    private func kind(_ event: CareEvent) -> RecordKind {
        switch event.type {
        case "meal": .meal
        case "insulin": .insulin
        case "sensor": .sensor
        default: .glucose
        }
    }

    private func recordButton(_ item: Item, _ row: RecordRow) -> some View {
        Button { open = item } label: { row }
            .buttonStyle(.plain)
            .accessibilityLabel(item.row.spoken)
            .accessibilityHint("Kayıt ayrıntılarını açar")
    }

    @ViewBuilder
    private func sensorGroup(_ folded: FoldedItems) -> some View {
        Button { sensorOpen.toggle() } label: {
            RecordRow(kind: .sensor, title: "Sensör ölçümleri", notes: ["\(folded.sensorCount) ölçüm, mg/dL"],
                      value: folded.sensorRange, expanded: sensorOpen)
        }
        .buttonStyle(.plain)
        .accessibilityLabel("Sensör ölçümleri, \(folded.sensorCount) ölçüm, \(folded.sensorRange) mg/dL")
        .accessibilityValue(sensorOpen ? "Açık" : "Kapalı")
        if sensorOpen {
            ForEach(folded.sensor) { item in
                recordButton(item, RecordRow(kind: .sensor, title: item.row.time, notes: ["\(item.events.count) ölçüm"],
                                             value: item.row.value))
            }
        }
    }

    @ViewBuilder
    private func basalGroup(_ folded: FoldedItems, total: Double?) -> some View {
        Button { basalOpen.toggle() } label: {
            RecordRow(kind: .insulin, title: "Bazal", notes: [folded.basalNote], value: formatUnits(total), expanded: basalOpen)
        }
        .buttonStyle(.plain)
        .accessibilityLabel("Bazal dilimleri, \(folded.basalNote), \(formatUnits(total))")
        .accessibilityValue(basalOpen ? "Açık" : "Kapalı")
        if basalOpen {
            ForEach(folded.basal) { item in
                let row = shortRow(item.events[0])
                recordButton(item, RecordRow(kind: .insulin, title: row.title, notes: row.notes, value: row.value, muted: !row.counted))
            }
        }
    }
}

/// Günün sensör ve öğün özeti. Sunucu hesaplar; burada yorum veya uyarı rengi yoktur.
private struct OverviewCard: View {
    let overview: DayOverview
    @Environment(\.dynamicTypeSize) private var typeSize

    var body: some View {
        if overview.readings != nil || overview.meals != nil {
            VStack(alignment: .leading, spacing: 12) {
                Text("Günün özeti").sectionTitle()
                let column = GridItem(.flexible(), spacing: 16, alignment: .topLeading)
                LazyVGrid(columns: typeSize.isAccessibilitySize ? [column] : [column, column], alignment: .leading, spacing: 14) {
                    if let readings = overview.readings {
                        tile("Ortalama şeker", overview.averageMgDl.map(String.init), "mg/dL", "Ölçüm yok", readings > 0 ? "\(readings) sensör ölçümü" : nil)
                        tile("En düşük – en yüksek", range, "mg/dL", "Ölçüm yok")
                    }
                    if let meals = overview.meals {
                        tile("Karbonhidrat", overview.carbs, "g", meals > 0 ? "Bilinmiyor" : "Kayıt yok", unknown)
                        tile("Öğün", meals > 0 ? String(meals) : nil, "kayıt", "Kayıt yok")
                    }
                }
            }
            .card()
        }
    }

    private var range: String? {
        guard let low = overview.lowestMgDl, let high = overview.highestMgDl else { return nil }
        return "\(low)–\(high)"
    }

    private var unknown: String? {
        guard let count = overview.mealsWithoutCarbs, count > 0, overview.carbs != nil else { return nil }
        return "\(count) öğünün miktarı yazılmadı"
    }

    private func tile(_ name: String, _ value: String?, _ unit: String, _ missing: String, _ about: String? = nil) -> some View {
        VStack(alignment: .leading, spacing: 1) {
            Text(name).type(.secondary).foregroundStyle(Palette.textMuted)
            if let value {
                HStack(alignment: .firstTextBaseline, spacing: 4) {
                    Text(value).type(.question)
                    Text(unit).type(.secondary)
                }
            } else {
                Text(missing).type(.section)
            }
            if let about { Text(about).type(.secondary).foregroundStyle(Palette.textMuted) }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .accessibilityElement(children: .combine)
    }
}

private struct DayChart: View {
    let view: DayView
    private static let turkey = TimeZone(secondsFromGMT: 3 * 3600)!

    var body: some View {
        let start = date("\(view.day)T00:00:00+03:00")
        let isToday = view.day == view.today
        let points = view.events.filter(\.isGlucose).compactMap { event in
            event.value.map {
                GlucoseChart.Point(id: event.id, time: date(event.effectiveAt), value: $0, text: "\($0) mg/dL",
                                   sensor: event.type == "sensor")
            }
        }
        let last = points.max { $0.time < $1.time }
        // Paylaşılmayan türün boş şeridi "kayıt yok" gibi okunmasın.
        let lanes = view.shares("meals") && view.shares("insulin") ? view.events.compactMap(lane) : nil
        GlucoseChart(title: "Şeker", idle: last.map { "Son \(formatClock($0.time, timeZone: Self.turkey)) · \($0.text)" } ?? "",
                     points: points, lanes: lanes, marksLatest: isToday,
                     start: start, end: isToday ? date(view.now) : start.addingTimeInterval(86_400), zone: Self.turkey)
    }

    private func lane(_ event: CareEvent) -> GlucoseChart.LaneMark? {
        guard event.type == "meal" || inDoseLane(event), event.carriedOver != true else { return nil }
        let isMeal = event.type == "meal", micro = event.delivery == "microbolus"
        let units = event.countedUnits ?? event.deliveredUnits ?? event.requestedUnits
        let dose = (units.map(formatNumber) ?? "") + (event.countedUnits == nil ? "?" : "")
        return GlucoseChart.LaneMark(
            id: event.id, time: date(event.effectiveAt), kind: isMeal ? .meal : micro ? .microbolus : .bolus,
            label: isMeal ? mealAmount(event) : micro ? "" : dose,
            filled: isMeal ? event.consumedCarbsG != nil : event.countedUnits != nil,
            shifted: event.possibleDuplicateOf != nil, spoken: Item(id: event.id, events: [event]).row.spoken)
    }
}

private struct InsulinTotal: View {
    let view: DayView
    let open: (Item) -> Void

    private var summary: Summary { view.summary }

    private var parts: [(name: String, units: Double?, missing: String, color: Color)] {
        var parts: [(name: String, units: Double?, missing: String, color: Color)] = [("Bolus", summary.bolus, "bilinmiyor", Palette.insulin),
                     ("Mikrobolus", summary.microbolus, "kayıt yok", Palette.text)]
        // Bazalı kalemle alan kişide pompa bazalı "bilinmiyor" değildir, yoktur.
        if summary.basal != nil || summary.longActing == nil { parts.append(("Bazal", summary.basal, "bilinmiyor", Palette.insulinBasal)) }
        if let units = summary.longActing { parts.append(("Uzun etkili", units, "", Palette.insulinBasal)) }
        return parts
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 14) {
            VStack(alignment: .leading, spacing: 6) {
                Text("Teyitli insülin").sectionTitle()
                total
            }
            if summary.total != nil {
                bar
                ViewThatFits(in: .horizontal) {
                    HStack(alignment: .top, spacing: 12) { legend }
                    VStack(alignment: .leading, spacing: 8) { legend }
                }
                notes
            }
            warnings
        }
    }

    private var total: some View {
        let asOf = view.day == view.today ? ", \(formatTime(view.now)) itibarıyla" : ""
        return HStack(alignment: .firstTextBaseline, spacing: 8) {
            if let total = summary.total {
                Text(formatNumber(total)).type(.total).tracking(-1)
                Text("ünite" + asOf).type(.body).foregroundStyle(Palette.textMuted)
            } else {
                Text("Veri yok").type(.question)
            }
        }
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(summary.total.map { formatUnits($0) + asOf } ?? "Veri yok")
    }

    private var bar: some View {
        GeometryReader { space in
            let known = parts.filter { ($0.units ?? 0) > 0 }
            let sum = known.reduce(0) { $0 + ($1.units ?? 0) }
            let free = max(0, space.size.width - CGFloat(known.count) * 7 + 2)
            HStack(spacing: 2) {
                // Küçük pay da görünsün diye her parça en az 5 puntodur.
                ForEach(known, id: \.name) { part in
                    Rectangle().fill(part.color).frame(width: 5 + free * CGFloat((part.units ?? 0) / sum))
                }
            }
        }
        .frame(height: 14)
        .clipShape(RoundedRectangle(cornerRadius: 5))
        .accessibilityHidden(true)
    }

    private var legend: some View {
        ForEach(parts, id: \.name) { part in
            VStack(alignment: .leading, spacing: 2) {
                HStack(spacing: 6) {
                    RoundedRectangle(cornerRadius: 3).fill(part.color).frame(width: 10, height: 10)
                    Text(part.name).type(.secondary).foregroundStyle(Palette.textMuted).fixedSize()
                }
                Text(part.units.map(formatNumber) ?? part.missing).type(TypeStyle(size: 18, weight: .semibold)).fixedSize()
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .accessibilityElement(children: .ignore)
            .accessibilityLabel("\(part.name): \(part.units.map { formatUnits($0) } ?? part.missing)")
        }
    }

    @ViewBuilder
    private var notes: some View {
        VStack(alignment: .leading, spacing: 4) {
            if let last = view.events.first(where: { $0.id == summary.lastBolusId }) {
                Text("Son teyitli bolus: \(formatTime(last.effectiveAt)), \(formatUnits(last.countedUnits)), \(last.source.name)")
            }
            if summary.estimated == true {
                Text("Toplamın bir kısmı gece yarısını aşan bazaldan süreye göre tahmin edildi")
            }
            if summary.gaps.isEmpty { Text("Kaynaklarda bilinen eksik yok") }
        }
        .type(.secondary).foregroundStyle(Palette.textMuted)
    }

    @ViewBuilder
    private var warnings: some View {
        let copy = summary.gaps.first { $0.code == "POSSIBLE_DUPLICATE" }
        let others = summary.gaps.filter { $0.code != "POSSIBLE_DUPLICATE" }
        if !others.isEmpty {
            Notice {
                VStack(alignment: .leading, spacing: 4) {
                    Text("Toplam kısmi, \(others.count) eksik var").fontWeight(.semibold)
                    ForEach(others, id: \.code) { gap in Text("• " + gapText(gap)) }
                }
                .accessibilityElement(children: .combine)
            }
        }
        if let copy {
            if let event = view.events.first(where: { $0.possibleDuplicateOf != nil }) {
                Button { open(Item(id: event.id, events: [event])) } label: {
                    Notice {
                        HStack(spacing: 12) {
                            VStack(alignment: .leading) {
                                Text(gapText(copy)).fontWeight(.semibold)
                                Text((copy.count == 1 && event.deliveredUnits != nil ? "\(formatUnits(event.deliveredUnits)) toplama" : "Toplama")
                                    + " katılmadı. İnceleyin.")
                            }
                            .multilineTextAlignment(.leading)
                            Spacer(minLength: 0)
                            Image(systemName: "chevron.right").accessibilityHidden(true)
                        }
                    }
                }
                .buttonStyle(.plain)
            } else {
                Notice { Text(gapText(copy)) }
            }
        }
    }
}
