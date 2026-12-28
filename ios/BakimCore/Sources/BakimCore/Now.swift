import Foundation
import Observation

/// Kişinin kendi girdiği doz hesabı değerleri; varsayılan yoktur.
public struct DoseSettings: Codable, Equatable, Sendable {
    public struct Period: Codable, Equatable, Sendable {
        public let from: String
        public let gramsPerUnit: Double
        public let mgDlPerUnit: Double
    }

    public let periods: [Period]
    public let targetMgDl: Int
    public let actionHours: Double
    public let stepUnits: Double
    public let maxUnits: Double
    public let automatic: Bool
}

/// ketones: none, present veya unknown.
public struct NowQuestion: Encodable, Equatable, Sendable {
    public var carbsG: Double?
    public var dosesComplete: Bool?
    public var ketones: String?
}

/// Şu anki duruma göre öneri. `dose` yoksa nedeni `noDose` içindedir; `activeUnits` yoksa etkisi süren insülin
/// bilinmiyordur, sıfır değildir.
public struct NowAdvice: Decodable, Sendable {
    public struct Current: Decodable, Sendable {
        public let mgDl: Int
        public let at: String
        public let source: String
        public let changePerMinute: Double?
    }

    public struct ActiveDose: Decodable, Equatable, Sendable {
        public let at: String
        public let units: Double
    }

    public struct Dose: Decodable, Sendable {
        public let units: Double
        public let steps: [String]
        public let validUntil: String
    }

    public let now: String
    public let glucose: Current?
    public let level: String
    public let title: String
    public let action: String
    public let activeUnits: Double?
    public let activeDoses: [ActiveDose]
    public let dose: Dose?
    public let noDose: [String]
    public let notes: [String]
    /// Hesabın dayandığı ölçüm, doz, öğün ve ayarların özeti.
    public let basis: String?
    /// Yalnız sabit güvenlik adımları geçerlidir, yapay zekaya sorulmaz. Eski sunucuda yoktur.
    public let rulesOnly: Bool?

    /// Kayıtlar ve ölçüm aynıysa doğrudur; etkisi süren insülinin zamanla azalması değişiklik sayılmaz.
    func sameBasis(as other: NowAdvice) -> Bool {
        basis == other.basis && activeDoses == other.activeDoses && glucose?.at == other.glucose?.at && glucose?.mgDl == other.glucose?.mgDl
    }

    public var low: Bool { level == "LOW" || level == "VERY_LOW" }
}

public func trendText(_ perMinute: Double?) -> String {
    guard let perMinute else { return tr("yönü bilinmiyor") }
    if perMinute <= -2 { return tr("hızlı düşüyor") }
    if perMinute <= -1 { return tr("düşüyor") }
    if perMinute < 1 { return tr("dengeli") }
    return perMinute < 2 ? tr("yükseliyor") : tr("hızlı yükseliyor")
}

/// Virgül de nokta da ondalık ayırıcıdır. "1,500" gibi binlik sanılabilecek yazım nil döner; `decimals` 3 yalnız binlere ulaşmayan tahlillerdedir.
public func parseNumber(_ text: String, decimals: Int = 2) -> Double? {
    parseDecimal(text, decimals: decimals).map { NSDecimalNumber(decimal: $0).doubleValue }
}

func parseDecimal(_ text: String, decimals: Int = 2) -> Decimal? {
    let text = text.trimmingCharacters(in: .whitespaces)
    guard text.range(of: "^([0-9]{1,9}([.,][0-9]{1,\(decimals)})?|0[.,][0-9]{1,9})$", options: .regularExpression) != nil else { return nil }
    return Decimal(string: text.replacingOccurrences(of: ",", with: "."), locale: Locale(identifier: "en_US_POSIX"))
}

/// "Şimdi ne yapmalı?" ekranı. Hesap kaydedilmez, hiçbir cihaza gönderilmez.
@MainActor @Observable
public final class NowModel {
    public private(set) var settings: DoseSettings?
    public private(set) var advice: NowAdvice? { didSet { ai.update(state: advice.map { "\($0.level) \($0.rulesOnly == true)" }, basis: advice?.basis, never: advice?.rulesOnly == true) } }
    /// Gösterilen öneri, girilen değerlerle yapılmış hesaptır.
    public private(set) var calculated = false
    public private(set) var busy = false
    public private(set) var error: String?
    /// Rakamın neden kalktığı; yeni hesap veya değişiklikte silinir.
    public private(set) var gone: String?
    /// Her yanıtta artar; ekrandaki süre bununla yeniden başlar.
    public private(set) var answers = 0

    public var carbs = "" { didSet { if carbs != oldValue { changed() } } }
    /// "Bütün dozlar günlükte" onayı. Tek bir hesap içindir; hesap yapılınca, süresi dolunca veya günlükteki dozlar değişince düşer.
    public var dosesComplete: Bool {
        get { confirmedAt != nil }
        set {
            guard newValue != dosesComplete else { return }
            confirmedAt = newValue ? clock() : nil
            changed()
        }
    }
    public var ketones: String? {
        get { chosenKetones }
        set {
            guard newValue != chosenKetones else { return }
            chosenKetones = newValue
            changed()
        }
    }
    private var chosenKetones: String?

    /// Telefon uyurken de ilerler.
    var confirmedAt: ContinuousClock.Instant?
    private var settingsKnown = false
    /// Gösterilen rakamın dayandığı kayıtlar bu aralıkla (saniye) yeniden sorulur; bundan geç gelen yanıtın rakamı gösterilmez.
    static let checkEvery = 30.0
    /// Telefon uyurken de ilerler.
    var clock: () -> ContinuousClock.Instant = { .now }
    /// Gösterilen yanıtın sorusu ve sorulduğu an; geçerlilik yanıtın gelişinden değil buradan sayılır.
    private var asked = NowQuestion()
    private var askedAt = ContinuousClock.now
    /// Rakamın kayıtlarla son karşılaştırıldığı an.
    private var checkedAt = ContinuousClock.now
    private var calculating = false
    private(set) var task: Task<Void, Never>?
    public let day: DayModel
    public let ai: AiModel

    public init(day: DayModel) {
        self.day = day
        ai = AiModel(day: day) { try await $0.askAiNow(again: $1) }
    }

    public var canCalculate: Bool { advice.map { !$0.low } == true && settings != nil }
    public var needsSettings: Bool { advice.map { !$0.low } == true && settingsKnown && settings == nil }
    public var asksKetones: Bool { (advice?.glucose?.mgDl ?? 0) > 250 || ketones == "present" }

    /// Durumu hesapsız yeniler.
    public func refresh() { ask(NowQuestion(), calculate: false) }

    public func calculate() {
        dropOldConfirmation()
        let amount = parseNumber(carbs)
        if amount == nil, !carbs.trimmingCharacters(in: .whitespaces).isEmpty {
            error = tr("Karbonhidratı sayı olarak yazın, örneğin 45. Yemeyecekseniz boş bırakın.")
            return
        }
        gone = nil
        ask(NowQuestion(carbsG: amount, dosesComplete: dosesComplete, ketones: asksKetones ? ketones : nil), calculate: true)
    }

    /// Yanıtın ekranda kalacağı süre; ölçüm eskiyince rakam kalkar. Örnek kipte saat ilerlemez.
    public var lifetime: Double? {
        guard day.personal, let advice else { return nil }
        guard calculated else { return 60 }
        guard let dose = advice.dose else { return 300 }
        return max(1, date(dose.validUntil).timeIntervalSince(date(advice.now)))
    }

    /// `lifetime` süresinden kalan; sıfır veya altıysa yanıt eskimiştir.
    public var remaining: Double? {
        lifetime.map { $0 - seconds(since: askedAt) }
    }

    private func seconds(since start: ContinuousClock.Instant) -> Double {
        let time = (clock() - start).components
        return Double(time.seconds) + Double(time.attoseconds) / 1e18
    }

    /// Yanıt eskiyince durumu yeniler. Rakam gösteriliyorsa arada kayıtları denetler; ekran öne gelince yeniden çağrılır.
    public func watch() async {
        while let remaining {
            if remaining <= 0 { return refresh() }
            let checks = calculated && advice?.dose != nil
            let pause = checks ? min(remaining, Self.checkEvery - seconds(since: checkedAt)) : remaining
            if pause > 0 {
                do { try await Task.sleep(for: .seconds(pause)) } catch { return }
                continue
            }
            guard await check() else { return }
        }
    }

    /// Gösterilen rakam başkasının girdiği kayıtla veya yeni ölçümle eskiyebilir. Yeni rakam gösterilmez, yalnız eskisi kalkar.
    func check() async -> Bool {
        guard calculated, let shown = advice, shown.dose != nil else { return false }
        let turn = answers, question = asked, sent = clock()
        do {
            let again = try await day.request { try await $0.now(question) }
            guard !Task.isCancelled, calculated, answers == turn else { return false }
            if again.dose != nil, again.sameBasis(as: shown) {
                checkedAt = sent
                return true
            }
            show(again, NowQuestion(), at: sent, calculate: false)
            gone = tr("Şeker ölçümü veya günlükteki kayıtlar değişti, önceki rakam kaldırıldı. Yeniden hesaplayın.")
        } catch {
            guard !Task.isCancelled, calculated, answers == turn else { return false }
            advice = nil
            calculated = false
            self.error = (error as? DiaryError)?.message ?? tr("Öneri alınamadı. Yeniden deneyin.")
        }
        confirmedAt = nil
        answers += 1
        return false
    }

    private func show(_ answer: NowAdvice, _ question: NowQuestion, at sent: ContinuousClock.Instant, calculate: Bool) {
        advice = answer
        calculated = calculate
        (asked, askedAt, checkedAt) = (question, sent, sent)
        // Gizlenen yanıt saklanmaz ve gönderilmez. "Var" hesabı durdurduğu için kişi değiştirene kadar görünür kalır.
        if !asksKetones, ketones != nil { chosenKetones = nil }
    }

    /// Onayın düşmesine kalan saniye; onay yoksa nil.
    public var confirmationLeft: Double? {
        confirmedAt.map { 300 - seconds(since: $0) }
    }

    /// Gösterilen sonuç kalır, yalnız süresi dolan onay düşer.
    public func dropOldConfirmation() {
        if let left = confirmationLeft, left <= 0 { confirmedAt = nil }
    }

    /// Kaydedildiyse nil, olmadıysa nedeni.
    public func save(_ next: DoseSettings) async -> String? {
        do {
            try await day.request { try await $0.saveDoseSettings(next) }
        } catch let error as DiaryError {
            return error.message
        } catch { return tr("Kaydedildiği doğrulanamadı. Yeniden deneyin.") }
        use(next)
        return nil
    }

    /// Kayıtlardan çıkan değerler uygulanınca eski hesap kalkar.
    public func use(_ next: DoseSettings) {
        settings = next
        settingsKnown = true
        refresh()
    }

    public func stop() {
        task?.cancel()
        ai.stop()
    }

    /// Yalnız son sorunun yanıtı gösterilir.
    private func ask(_ question: NowQuestion, calculate: Bool) {
        task?.cancel()
        // Hesabın yanıtı beklenirken durum yenilendi; geç gelecek rakam gösterilmez.
        if busy, calculating, !calculate { gone = tr("Yanıt geç geldiği için doz rakamı gösterilmedi. Yeniden hesaplayın.") }
        busy = true
        calculating = calculate
        error = nil
        calculated = false
        let sent = clock()
        task = Task {
            do {
                if !settingsKnown {
                    let saved = try await day.request { try await $0.doseSettings() }
                    guard !Task.isCancelled else { return }
                    settings = saved
                    settingsKnown = true
                }
                let answer = try await day.request { try await $0.now(question) }
                guard !Task.isCancelled else { return }
                if calculate || advice.map({ $0.activeDoses != answer.activeDoses }) == true { confirmedAt = nil }
                let late = day.personal && calculate && answer.dose != nil && seconds(since: sent) >= Self.checkEvery
                show(answer, question, at: sent, calculate: calculate && !late)
                if late { gone = tr("Yanıt geç geldiği için doz rakamı gösterilmedi. Yeniden hesaplayın.") }
            } catch {
                guard !Task.isCancelled else { return }
                advice = nil
                confirmedAt = nil
                askedAt = sent
                self.error = (error as? DiaryError)?.message ?? tr("Öneri alınamadı. Yeniden deneyin.")
            }
            answers += 1
            busy = false
        }
    }

    /// Girdi değişince eski sonuç ve bekleyen hesap kalkar; durumun kendiliğinden yenilenmesi sürer.
    private func changed() {
        calculated = false
        error = nil
        gone = nil
        guard busy, calculating else { return }
        task?.cancel()
        busy = false
        // İptal edilen hesabın yerine durum yenilenir; eski ölçüm ekranda süresiz kalmasın.
        answers += 1
    }
}

/// Doz ayarları formunda yazılanlar.
public struct DoseSettingsDraft: Equatable, Sendable {
    public struct Period: Equatable, Identifiable, Sendable {
        public let id = UUID()
        /// Seçilmediyse nil.
        public var from: String?
        public var grams = ""
        public var factor = ""

        public init(from: String?) { self.from = from }
    }

    public var periods: [Period]
    public var target = ""
    public var hours = ""
    public var max = ""
    public var step: Double?
    public var automatic: Bool?

    /// `estimated`: ayar yokken kayıtlardan çıkan değerler; kaydedilmeden kullanılmaz.
    public init(_ saved: DoseSettings?, estimated: [DoseEstimate.Draft]? = nil) {
        guard let saved else {
            periods = estimated?.map {
                var period = Period(from: $0.from)
                period.grams = $0.gramsPerUnit.map(formatNumber) ?? ""
                period.factor = $0.mgDlPerUnit.map(formatNumber) ?? ""
                return period
            } ?? [Period(from: "00:00")]
            return
        }
        periods = saved.periods.map {
            var period = Period(from: $0.from)
            period.grams = formatNumber($0.gramsPerUnit)
            period.factor = formatNumber($0.mgDlPerUnit)
            return period
        }
        target = String(saved.targetMgDl)
        hours = formatNumber(saved.actionHours)
        max = formatNumber(saved.maxUnits)
        step = saved.stepUnits
        automatic = saved.automatic
    }

    /// Eksik değer varsa InvalidEntry fırlatır. Değer sınırlarını sunucu denetler.
    public func settings() throws -> DoseSettings {
        func number(_ text: String) throws -> Double {
            guard let value = parseNumber(text) else { throw InvalidEntry(message: tr("Bütün değerleri sayı olarak yazın, örneğin 10 veya 4,5.")) }
            return value
        }
        let rows = try periods.map {
            guard let from = $0.from else { throw InvalidEntry(message: tr("Her dilimin başlangıç saatini seçin.")) }
            return DoseSettings.Period(from: from, gramsPerUnit: try number($0.grams), mgDlPerUnit: try number($0.factor))
        }
        let goal = try number(target)
        guard goal == goal.rounded() else { throw InvalidEntry(message: tr("Hedef şekeri tam sayı olarak yazın.")) }
        let actionHours = try number(hours), maxUnits = try number(max)
        guard let step else { throw InvalidEntry(message: tr("Kaleminizin veya pompanızın doz adımını seçin.")) }
        guard let automatic else { throw InvalidEntry(message: tr("Otomatik insülin veren bir sistem kullanıp kullanmadığınızı seçin.")) }
        return DoseSettings(periods: rows.sorted { $0.from < $1.from }, targetMgDl: Int(goal), actionHours: actionHours,
                            stepUnits: step, maxUnits: maxUnits, automatic: automatic)
    }
}
