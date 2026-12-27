import BakimCore
import Foundation
@preconcurrency import HealthKit
import Observation

/// Okunan ölçümleri iPhone'un Sağlık uygulamasına yazar. Kapalı gelir: Sağlık'taki kayıt telefonun sahibine ait sayılır.
/// Yalnız açıldıktan sonraki ölçümler yazılır; Sağlık'tan okurken (AppleHealthRecords) bu uygulamanın yazdıkları sayılmaz, bu yüzden değer günlüğe geri dönmez.
@MainActor @Observable
final class HealthGlucose {
    static let shared = HealthGlucose()

    private(set) var on = UserDefaults.standard.bool(forKey: "health-glucose")
    private(set) var problem: String?
    private(set) var busy = false
    /// Son yazılan ölçüm; açıldığı an ile başlar.
    @ObservationIgnored private var written = UserDefaults.standard.object(forKey: "health-glucose-written") as? Date ?? .distantFuture

    private let store = HKHealthStore()
    private let type = HKQuantityType(.bloodGlucose)
    private let unit = HKUnit.gramUnit(with: .milli).unitDivided(by: .literUnit(with: .deci))

    func turnOn() async {
        guard !busy else { return }
        busy = true
        defer { busy = false }
        try? await store.requestAuthorization(toShare: [type], read: [])
        guard store.authorizationStatus(for: type) == .sharingAuthorized else {
            problem = tr("Yazma izni verilmedi. Sağlık uygulamasında Paylaşım bölümünden Bakım Günlüğü'ne kan şekeri yazma izni verin.")
            return
        }
        problem = nil
        keep(.now)
        on = true
        UserDefaults.standard.set(true, forKey: "health-glucose")
    }

    func turnOff() {
        on = false
        problem = nil
        UserDefaults.standard.set(false, forKey: "health-glucose")
    }

    /// Telefon kilitliyken de yazılabilir. Yazılamayan ölçüm bir sonraki okumada yeniden denenir.
    func write(_ readings: [GlucoseReading]) async {
        guard on, !busy else { return }
        let new = readings.filter { $0.time > written && (40...400).contains($0.mgdl) }
        guard let last = new.map(\.time).max() else { return }
        busy = true
        defer { busy = false }
        let samples = new.map { reading in
            // Aynı ölçüm ikinci kez gönderilirse Sağlık yenisini eklemez.
            HKQuantitySample(type: type, quantity: HKQuantity(unit: unit, doubleValue: Double(reading.mgdl)), start: reading.time, end: reading.time,
                             metadata: [HKMetadataKeySyncIdentifier: "bakim-\(Int(reading.time.timeIntervalSince1970))", HKMetadataKeySyncVersion: 1])
        }
        do {
            try await store.save(samples)
            keep(last)
            problem = nil
        } catch {
            problem = tr("Son ölçümler Apple Sağlık'a yazılamadı. Sağlık uygulamasındaki izni kontrol edin.")
        }
    }

    /// Yalnız bu uygulamanın yazdıkları silinir.
    func deleteWritten() async {
        guard !busy else { return }
        busy = true
        defer { busy = false }
        do {
            _ = try await store.deleteObjects(of: type, predicate: HKQuery.predicateForObjects(from: .default()))
            problem = nil
        } catch {
            problem = tr("Yazılan ölçümler silinemedi. Sağlık uygulamasından silebilirsiniz.")
        }
    }

    private func keep(_ time: Date) {
        written = time
        UserDefaults.standard.set(time, forKey: "health-glucose-written")
    }
}
