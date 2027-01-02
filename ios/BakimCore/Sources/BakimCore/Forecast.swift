import Foundation

// Şekerin yakın gelecekteki tahmini seyri. Yalnız gösterilir: doz hesabına ve uyarılara girmez.
// İnsülin ve karbonhidratı da katan uzun tahmini sunucu hesaplar (Forecast.java). Android'deki karşılığı: Forecast.kt.

public struct Forecast: Codable, Equatable, Sendable {
    public struct Start: Codable, Equatable, Sendable {
        public let at: String
        public let mgDl: Int

        public var time: Date { date(at) }
    }

    /// `low` ve `high`: benzetimde on ölçümün sekizinin kaldığı aralık; Loop'un tahmininde aralık yoktur, ikisi de değerin kendisidir.
    public struct Point: Codable, Equatable, Sendable {
        public let minutes: Int
        public let mgDl: Int
        public let low: Int
        public let high: Int
    }

    /// records (yön, insülin, karbonhidrat), trend (yalnız yön), loop (Loop'un kendi tahmini) veya none (çizilmez).
    public let method: String
    public var start: Start?
    public var points: [Point] = []
    /// Tahminde kullanılanlar.
    public var used: [String] = []
    /// Tahminin neden kısa olduğu veya çizilmediği.
    public var missing: [String] = []

    public var drawn: Bool { start != nil && !points.isEmpty }
    public var minutes: Int { points.last?.minutes ?? 0 }

    /// Yalnız tahmin 70'in altına iniyorsa vardır.
    public var warning: String? {
        points.first { $0.mgDl < GlucoseLimits.urgent }
            .map { tr("Tahmin {0} dakika içinde 70'in altına iniyor. Hızlı karbonhidratı hazırlayın ve yeniden ölçün.", $0.minutes) }
    }

    /// Grafiğin altındaki açıklama.
    public func notes(timeZone: TimeZone = .current) -> [String] {
        guard let start, drawn else { return [tr("Şu an çizilmiyor: {0}", missing.joined(separator: " "))] }
        let from = formatClock(start.time, timeZone: timeZone)
        if method == "loop" {
            return [tr("Loop'un kendi tahmini: {0} ölçümünden sonraki {1} dakika.", from, minutes),
                    tr("Bilgi içindir; doz için kullanmayın, düşük uyarısının yerine geçmez.")]
        }
        return [tr("{0} ölçümünden sonraki {1} dakika. Kullanılan: {2}.", from, minutes, used.joined(separator: ", "))]
            + (missing.isEmpty ? [] : [tr("Yalnız yakın süre çiziliyor: {0}", missing.joined(separator: " "))])
            + [tr("Bilgi içindir; doz için kullanmayın, düşük uyarısının yerine geçmez. Açık renkli alan, benzetimde on ölçümün sekizinin kaldığı aralıktır.")]
    }
}

/// Bundan eski ölçümden tahmin çizilmez. Sunucudaki kuralın aynısı.
private let freshFor: TimeInterval = 10 * 60
private let step = 5
private let trendMinutes = 30
private let loopMinutes = 120
/// Aralığın yarısı; dakika ve mg/dL. Benzetimde ölçülen hatadan.
private let band: [(minute: Int, half: Double)] = [(0, 0), (5, 4), (15, 14), (30, 22)]

/// Tahmin çizilmeyecekse nedeni. `readings` zaman sırasındadır.
private func refusal(_ readings: [GlucoseReading], now: Date) -> Forecast? {
    func none(_ reason: String) -> Forecast { Forecast(method: "none", missing: [reason]) }
    guard let last = readings.last, now.timeIntervalSince(last.time) <= freshFor, now.timeIntervalSince(last.time) >= -60 else {
        return none(tr("Son 10 dakikada şeker ölçümü yok."))
    }
    if last.mgdl < GlucoseLimits.urgent { return none(tr("Şeker düşük; önce düşüğü tedavi edin.")) }
    return last.mgdl > 400 ? none(tr("Değer sensörün ölçebildiği aralığın dışında.")) : nil
}

/// Yalnız son 20 dakikanın yönünden kısa tahmin; yönün etkisi 20 dakikada söner. `readings` zaman sırasındadır.
public func trendForecast(_ readings: [GlucoseReading], now: Date) -> Forecast {
    if let refused = refusal(readings, now: now) { return refused }
    guard let last = readings.last, let slope = slope(readings) else {
        return Forecast(method: "none", missing: [tr("Yönü görmek için son 20 dakikada en az üç ölçüm gerekir.")])
    }
    var value = Double(last.mgdl)
    let points = stride(from: step, through: trendMinutes, by: step).map { minute in
        value += slope * Double(step) * (1 - min(1, Double(minute - step) / 15))
        let upper = band.firstIndex { $0.minute >= minute }!
        let from = band[upper - 1], to = band[upper]
        let half = from.half + Double(minute - from.minute) / Double(to.minute - from.minute) * (to.half - from.half)
        return Forecast.Point(minutes: minute, mgDl: whole(value), low: whole(value - half), high: whole(value + half))
    }
    return Forecast(method: "trend", start: start(last), points: points, used: [tr("son 20 dakikanın yönü")])
}

private func start(_ reading: GlucoseReading) -> Forecast.Start {
    .init(at: ISO8601DateFormatter().string(from: reading.time), mgDl: reading.mgdl)
}

/// Sunucudaki Math.round gibi yarım yukarı yuvarlanır.
private func whole(_ value: Double) -> Int { Int((min(max(value, 40), 400) + 0.5).rounded(.down)) }

/// Gösterilecek tahmin: önce Loop'un kendisininki, sonra günlükteki kayıtlardan hesaplanan, ikisi de yoksa kısa yön tahmini.
/// Günlüğün tahmini yalnız ekrandaki son ölçümden başlıyorsa kullanılır; başka kişinin veya eski bir ölçümün tahmini karışmaz.
public func chosenForecast(_ readings: [GlucoseReading], now: Date, loop: LoopStatus?, diary: Forecast?) -> Forecast {
    if let refused = refusal(readings, now: now) { return refused }
    if let last = readings.last {
        if let own = loop?.forecast(from: last, now: now) { return own }
        if let diary, diary.drawn, let start = diary.start, start.mgDl == last.mgdl, abs(start.time.timeIntervalSince(last.time)) <= 60 { return diary }
    }
    var short = trendForecast(readings, now: now)
    if short.drawn { short.missing = [tr("İnsülin ve karbonhidrat kayıtları bu ölçümle eşleşmedi veya okunamıyor.")] }
    return short
}

private extension LoopStatus {
    /// Loop durduysa veya son tahmini eskiyse nil. Kayıtlar 5 dakikada birdir.
    func forecast(from last: GlucoseReading, now: Date) -> Forecast? {
        guard let own = predicted, !stopped(now: now), now.timeIntervalSince(own.start) <= Self.limit else { return nil }
        let points = own.values.enumerated().compactMap { index, value -> Forecast.Point? in
            let minutes = Int((own.start.addingTimeInterval(Double(index) * 300).timeIntervalSince(last.time) / 60).rounded())
            guard (1...loopMinutes).contains(minutes) else { return nil }
            let value = whole(value)
            return .init(minutes: minutes, mgDl: value, low: value, high: value)
        }
        return points.isEmpty ? nil : Forecast(method: "loop", start: Forecast.Start(at: ISO8601DateFormatter().string(from: last.time), mgDl: last.mgdl), points: points)
    }
}
