import BakimCore
import Foundation
@preconcurrency import HealthKit

/// Başka uygulamaların Sağlık'a yazdığı şeker ve insülin. Yalnız kişinin seçtiği uygulamanın kayıtları okunur; hiçbir şey yazılmaz.
struct AppleHealthRecords: HealthRecords {
    private static let glucoseType = HKQuantityType(.bloodGlucose)
    private static let insulinType = HKQuantityType(.insulinDelivery)
    private static let mgdl = HKUnit.gramUnit(with: .milli).unitDivided(by: .literUnit(with: .deci))
    /// Loop, Trio ve iAPS'nin (LoopKit) kayda eklediği bilgiler.
    private static let automaticKey = "com.loopkit.InsulinKit.MetadataKeyAutomaticallyIssued"
    private static let suspendKey = "com.loopkit.InsulinKit.MetadataKeyIsSuspend"

    private let store = HKHealthStore()

    /// İzin ister ve kayıt yazmış uygulamaları döndürür. iOS, okuma izninin verilmediğini söylemez; o zaman liste boştur.
    static func choices(forPump: Bool) async throws -> [SourceLogin] {
        guard HKHealthStore.isHealthDataAvailable() else { throw SourceError.noPerson }
        let records = AppleHealthRecords()
        try await reading { try await records.store.requestAuthorization(toShare: [], read: [glucoseType, insulinType]) }
        async let glucose = records.apps(glucoseType)
        async let insulin = records.apps(insulinType)
        let found = HealthLogin.choices(glucose: try await glucose, insulin: try await insulin, forPump: forPump)
        if found.isEmpty { throw SourceError.noPerson }
        return found.map(SourceLogin.health)
    }

    private func sources(_ type: HKQuantityType) async throws -> [HKSource] {
        try await Self.reading { try await HKSourceQueryDescriptor(predicate: .quantitySample(type: type)).result(for: store) }
    }

    private func apps(_ type: HKQuantityType) async throws -> [HealthApp] {
        let own = Bundle.main.bundleIdentifier ?? ""
        return try await sources(type).filter { !$0.bundleIdentifier.hasPrefix(own) }.map { HealthApp(bundle: $0.bundleIdentifier, name: $0.name) }
    }

    /// Uygulamanın bu türdeki kayıtları; uygulama hiç yazmadıysa boş. Aralığa değen kayıt da gelir.
    private func samples(_ type: HKQuantityType, _ bundle: String, from: Date? = nil, to: Date? = nil,
                         newestFirst: Bool = false, limit: Int? = nil) async throws -> [HKQuantitySample] {
        let writers = try await sources(type).filter { $0.bundleIdentifier == bundle }
        guard !writers.isEmpty else { return [] }
        let predicate = NSCompoundPredicate(andPredicateWithSubpredicates: [
            HKQuery.predicateForObjects(from: Set(writers)), HKQuery.predicateForSamples(withStart: from, end: to),
        ])
        return try await Self.reading {
            try await HKSampleQueryDescriptor(predicates: [.quantitySample(type: type, predicate: predicate)],
                                              sortDescriptors: [SortDescriptor(\.endDate, order: newestFirst ? .reverse : .forward)],
                                              limit: limit).result(for: store)
        }
    }

    func glucose(_ bundle: String, from: Date, to: Date) async throws -> [(time: Date, mgdl: Double)] {
        try await samples(Self.glucoseType, bundle, from: from, to: to)
            .filter { $0.metadata?[HKMetadataKeyWasUserEntered] as? Bool != true }
            .map { ($0.startDate, $0.quantity.doubleValue(for: Self.mgdl)) }
    }

    func insulin(_ bundle: String, from: Date, to: Date) async throws -> [HealthDose] {
        try await samples(Self.insulinType, bundle, from: from, to: to).map { sample in
            let data = sample.metadata ?? [:]
            let basal = data[HKMetadataKeyInsulinDeliveryReason] as? Int == HKInsulinDeliveryReason.basal.rawValue
            // Kayıt sonradan düzeltilince Sağlık'taki kimliği değişir, uygulamanın verdiği kimlik kalır.
            return HealthDose(id: data[HKMetadataKeySyncIdentifier] as? String ?? sample.uuid.uuidString, start: sample.startDate, end: sample.endDate,
                              units: sample.quantity.doubleValue(for: .internationalUnit()),
                              kind: !basal ? .bolus : data[Self.suspendKey] as? Bool == true ? .suspended : .basal,
                              automatic: data[Self.automaticKey] as? Bool == true)
        }
    }

    func lastInsulin(_ bundle: String) async throws -> Date? {
        try await samples(Self.insulinType, bundle, to: .now, newestFirst: true, limit: 1).first?.endDate
    }

    /// Kilitli telefonda Sağlık kapalıdır; sonraki okumada yeniden denenir.
    private static func reading<Value>(_ block: () async throws -> Value) async throws -> Value {
        do { return try await block() } catch let error as CancellationError { throw error } catch { throw SourceError.offline }
    }
}
