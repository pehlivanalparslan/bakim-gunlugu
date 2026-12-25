import Foundation

extension SpokenEntry {
    /// Emin olunmayan veya gelecekte kalan saat boş bırakılır; kişi yazar.
    func moment(_ now: Date) -> (day: String, time: String?) {
        let today = turkeyDay(now)
        if unsure.contains(.time) { return (today, nil) }
        if let minutesAgo {
            let past = now.addingTimeInterval(-Double(minutesAgo) * 60)
            return (turkeyDay(past), turkeyTime(past))
        }
        guard let time else { return (today, turkeyTime(now)) }
        return (today, date("\(today)T\(time):00+03:00") <= now ? time : nil)
    }

    private func text(_ amount: Decimal) -> String { formatNumber(NSDecimalNumber(decimal: amount).doubleValue) }

    /// Formdaki miktar alanına yazılacak sayı.
    var amountText: String { amount.map(text) ?? "" }

    /// Ekranda gösterilen ve istenirse okunan geri bildirim. Kaydın henüz yapılmadığı her zaman söylenir.
    public func readBack(now: Date) -> String {
        let time = moment(now).time
        let subject = switch type {
        case .insulin: isLongActing == true ? tr("Uzun etkili insülin") : tr("Hızlı etkili insülin")
        case .fingerstick: tr("Parmak ucu şekeri")
        case .meal: [tr("Öğün"), name].compactMap(\.self).joined(separator: ", ")
        }
        let much = amount.map {
            switch type {
            case .insulin: formatUnits(NSDecimalNumber(decimal: $0).doubleValue)
            case .fingerstick: "\(text($0)) mg/dL"
            case .meal: tr("{0} gram karbonhidrat", text($0))
            }
        }
        var notes = unsure.map {
            switch $0 {
            case .amount: tr("Miktardan emin olunamadı, boş bırakıldı.")
            case .time: tr("Saat anlaşılamadı, boş bırakıldı.")
            case .weight: tr("Söylenen gram yiyeceğin ağırlığı olabilir, karbonhidrat boş bırakıldı.")
            }
        }
        if type == .insulin, isLongActing == nil { notes.insert(tr("Türü söylenmedi, hızlı etkili seçildi. Uzun etkiliyse değiştirin."), at: 0) }
        if time == nil, !unsure.contains(.time) { notes.append(tr("Söylenen saat henüz gelmedi, boş bırakıldı.")) }
        let understood = tr("Anlaşılan: {0}.", [subject, much, time.map { tr("saat {0}", $0) }].compactMap(\.self).joined(separator: ", "))
        return ([understood] + notes + [tr("Henüz kaydedilmedi. Kontrol edip Kaydet'e basın.")]).joined(separator: " ")
    }
}

extension EntryDraft {
    /// Söylenenle formu doldurur; kaydı kişi ekranda onaylar.
    mutating func fill(_ said: SpokenEntry, now: Date) {
        type = said.type
        (date, time) = said.moment(now)
        mealName = said.name ?? ""
        clearEstimate()
        // Formda önceden seçili kalan tür söylenen doza geçmez.
        isLongActing = said.isLongActing == true
        (carbs, glucose, units) = (said.type == .meal ? said.amountText : "", said.type == .fingerstick ? said.amountText : "", said.type == .insulin ? said.amountText : "")
    }
}

extension VoiceCommand.Refusal {
    public var text: String {
        switch self {
        case .two: tr("Birden çok kayıt söylendi. Her kaydı ayrı ayrı söyleyin.")
        case .notDone: tr("Yapılmamış veya iptal edilmiş bir iş söylendi, kayıt açılmadı.")
        case .pump: tr("Pompanın verdiği doz elle kaydedilmez; iki kez sayılabilir.")
        }
    }
}

private func aged(_ text: String, _ minutes: Int) -> String { minutes > 15 ? "\(text) \(tr("Güncel değil."))" : text }

/// Canlı kaynağın son ölçümü; yaşı her zaman söylenir.
public func liveAnswer(_ last: GlucoseReading, now: Date) -> String {
    let age = last.ageMinutes(now: now)
    return aged(tr("Son şeker {0}, sensör, saat {1}, {2}.", last.valueText, formatClock(last.time), formatAge(age)), age)
}

public func notShared() -> String { tr("Bu bilgi sizinle paylaşılmadı.") }

/// Sorunun günlükteki yanıtı. Yorum ve doz önerisi içermez.
public func answer(_ question: VoiceCommand.Question, _ view: DayView) -> String {
    switch question {
    case .glucose, .now:
        if !view.shares("glucose") { return notShared() }
        guard let last = view.events.last(where: \.isGlucose), let mgdl = last.value else { return tr("Bugün şeker ölçümü yok.") }
        let age = ageMinutes(last.effectiveAt, now: view.now), time = formatTime(last.effectiveAt)
        let value = last.type == "sensor" ? GlucoseReading(time: date(last.effectiveAt), mgdl: mgdl, trend: nil).valueText : "\(mgdl) mg/dL"
        return aged(last.type == "sensor" ? tr("Son şeker {0}, sensör, saat {1}, {2}.", value, time, formatAge(age))
            : tr("Son şeker {0}, parmak ucu, saat {1}, {2}.", value, time, formatAge(age)), age)
    case .insulin:
        if !view.shares("insulin") { return notShared() }
        var parts = [view.events.first { $0.id == view.summary.lastBolusId }
            .map { tr("Son teyitli bolus saat {0}, {1}.", formatTime($0.effectiveAt), formatUnits($0.countedUnits)) } ?? tr("Bugün teyitli bolus yok.")]
        if let total = view.summary.total { parts.append(tr("Bugünkü teyitli insülin {0}.", formatUnits(total))) }
        if !view.summary.gaps.isEmpty { parts.append(tr("Toplamda eksik var; ayrıntısı günlükte.")) }
        return parts.joined(separator: " ")
    case .carbs:
        if !view.shares("meals") { return notShared() }
        guard let overview = view.overview, let meals = overview.meals, meals > 0 else {
            return tr("Bugün öğün kaydı yok. Bu, öğün yenmediği anlamına gelmez.")
        }
        let missing = overview.mealsWithoutCarbs ?? 0
        var parts = [tr("Bugün {0} öğün kaydı var.", meals)]
        parts.append(missing == meals ? tr("Hiçbirinin karbonhidratı yazılmadı.") : tr("Yazılan karbonhidrat {0} gram.", formatNumber(overview.carbsG ?? 0)))
        if missing > 0, missing < meals { parts.append(tr("{0} öğünün miktarı yazılmadı.", missing)) }
        return parts.joined(separator: " ")
    }
}
