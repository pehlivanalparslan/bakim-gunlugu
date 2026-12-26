import BakimCore
import Foundation
@preconcurrency import HealthKit

/// iPhone'un Sağlık uygulamasından okunanlar; yazılan tek şey şekerdir (HealthGlucose). Şeker, insülin ve karbonhidrat bilerek alınmaz: günlüğe sensör ve pompa
/// bağlantısından gelirler, buradan da gelseler iki kez sayılırlardı.
enum AppleHealth {
    static var name: String { tr("Apple Sağlık") }
    static let days = 90

    static var available: Bool { HKHealthStore.isHealthDataAvailable() }

    private struct Source: Sendable {
        let type: String
        let id: HKQuantityTypeIdentifier
        let unit: HKUnit
        /// Adım gibi toplananlar; ötekilerin günlük ortalaması alınır.
        var total = false
    }

    private static let sources = [
        Source(type: "weight", id: .bodyMass, unit: .gramUnit(with: .kilo)),
        Source(type: "height", id: .height, unit: .meterUnit(with: .centi)),
        Source(type: "restingHeartRate", id: .restingHeartRate, unit: .count().unitDivided(by: .minute())),
        Source(type: "steps", id: .stepCount, unit: .count(), total: true),
        Source(type: "activeMinutes", id: .appleExerciseTime, unit: .minute(), total: true),
    ]
    private static let systolic = Source(type: "bloodPressure", id: .bloodPressureSystolic, unit: .millimeterOfMercury())
    private static let diastolic = Source(type: "bloodPressure", id: .bloodPressureDiastolic, unit: .millimeterOfMercury())

    /// İzin ister ve günlük değerleri okur. iOS hangi izinlerin verildiğini uygulamaya söylemez; verilmeyen tür boş gelir. Hata olursa nil.
    static func read(now: Date = .now, calendar: Calendar = .current) async -> [DailyValue]? {
        let store = HKHealthStore()
        let sleep = HKCategoryType(.sleepAnalysis)
        let quantities = sources + [systolic, diastolic]
        let first = calendar.startOfDay(for: now.addingTimeInterval(-Double(days - 1) * 86_400))
        do {
            try await store.requestAuthorization(toShare: [], read: Set(quantities.map { HKQuantityType($0.id) as HKObjectType } + [sleep]))
            var values: [DailyValue] = []
            for source in sources {
                values += try await daily(source, store, first, now, calendar).map { DailyValue(type: source.type, day: $0.key, value: $0.value) }
            }
            let low = try await daily(diastolic, store, first, now, calendar)
            values += try await daily(systolic, store, first, now, calendar).map { DailyValue(type: systolic.type, day: $0.key, value: $0.value, value2: low[$0.key]) }

            let asleep = HKCategoryValueSleepAnalysis.allAsleepValues.map(\.rawValue)
            let nights = try await HKSampleQueryDescriptor(
                predicates: [.categorySample(type: sleep, predicate: HKQuery.predicateForSamples(withStart: first.addingTimeInterval(-6 * 3600), end: now))],
                sortDescriptors: []
            ).result(for: store)
            values += sleepHours(nights.filter { asleep.contains($0.value) }.map { DateInterval(start: $0.startDate, end: $0.endDate) }, calendar: calendar)
            return values
        } catch {
            return nil
        }
    }

    /// HealthKit telefon ve saatin çakışan adımlarını kendisi ayıklar.
    private static func daily(_ source: Source, _ store: HKHealthStore, _ first: Date, _ now: Date, _ calendar: Calendar) async throws -> [String: Double] {
        let query = HKStatisticsCollectionQueryDescriptor(
            predicate: .quantitySample(type: HKQuantityType(source.id), predicate: HKQuery.predicateForSamples(withStart: first, end: now)),
            options: source.total ? .cumulativeSum : .discreteAverage, anchorDate: first, intervalComponents: DateComponents(day: 1))
        var result: [String: Double] = [:]
        for day in try await query.result(for: store).statistics() {
            if let value = source.total ? day.sumQuantity() : day.averageQuantity() { result[isoDay(day.startDate, calendar)] = value.doubleValue(for: source.unit) }
        }
        return result
    }
}
