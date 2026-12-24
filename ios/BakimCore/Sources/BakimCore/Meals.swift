import Foundation

/// Hesaplanamayan alan nil kalır; nedeni notes içindedir.
public struct MealOutcome: Decodable, Identifiable, Sendable {
    /// minutesBefore eksiyse bolus öğünden sonradır.
    public struct Bolus: Decodable, Sendable {
        public let units: Double
        public let minutesBefore: Int

        public var text: String {
            let when = minutesBefore == 0 ? "yemekle birlikte" : "yemekten \(abs(minutesBefore)) dakika \(minutesBefore > 0 ? "önce" : "sonra")"
            return "Bolus \(formatUnits(units)), \(when)"
        }
    }
    public struct Point: Decodable, Equatable, Sendable { public let minute: Int; public let mgDl: Int }
    public struct Same: Decodable, Sendable { public let meals: Int; public let medianRiseMgDl: Int }

    public let id, at: String
    public let name: String?
    public let carbsG: Double?
    public let state: String
    public let startMgDl: Int?
    public let bolus: Bolus?
    public let peakMgDl, peakMinute, riseMgDl, lowestMgDl, lowestMinute: Int?
    public let notes: [String]
    public let points: [Point]
    public let same: Same?

    /// Yarım saatten uzun boşlukta çizgi kesilsin diye ayrılmış parçalar.
    public var runs: [[Point]] {
        points.reduce(into: []) { runs, point in
            if let last = runs.last?.last, point.minute - last.minute <= 30 { runs[runs.count - 1].append(point) } else { runs.append([point]) }
        }
    }
}

/// Aynı adı taşıyan öğünler. Yükselişler, en az iki öğün ölçüldüyse vardır. `withEvents`: egzersiz veya hastalıkla çakışan.
public struct SimilarMeals: Decodable, Sendable {
    public let name: String
    public let meals, measured: Int
    public var lowestRiseMgDl, medianRiseMgDl, highestRiseMgDl: Int?
    public let lows, withEvents: Int

    public var text: String {
        ["\(meals) öğün, \(measured) ölçülen", lows > 0 ? "\(lows) öğünden sonra düşük" : nil,
         withEvents > 0 ? "\(withEvents) öğün egzersiz veya hastalıkla aynı zamanda" : nil].compactMap { $0 }.joined(separator: ". ")
    }
    public var rise: String { medianRiseMgDl.map { "ortanca +\($0) mg/dL" } ?? "veri yetersiz" }
    public var range: String? {
        guard let lowestRiseMgDl, let highestRiseMgDl else { return nil }
        return "+\(lowestRiseMgDl) ile +\(highestRiseMgDl) arası"
    }
}

/// contract/openapi.yaml, MealOutcomes. Hesap ve metinler sunucudadır.
public struct MealOutcomes: Decodable, Sendable {
    public struct Group: Decodable, Sendable { public let meals: Int; public let medianRiseMgDl: Int; public let lows: Int }
    public struct Timing: Decodable, Sendable { public let text, note: String; public let early, late: Group? }

    public let days: Int
    public let from, to, now: String
    public let target: Target
    public let timing: Timing
    public let meals: [MealOutcome]
    /// Eski sunucu göndermez.
    public let similar: [SimilarMeals]?

    /// Yükselişi hesaplanamayan öğün sıralamaya girmez, sıfır sayılmaz.
    public var highestFirst: [MealOutcome] {
        meals.filter { $0.riseMgDl != nil }.sorted { ($0.riseMgDl ?? 0) > ($1.riseMgDl ?? 0) }
    }
}
