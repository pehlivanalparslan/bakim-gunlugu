import Foundation
import Testing
@testable import BakimCore

private let now = Date(timeIntervalSince1970: 1_798_000_000)
private func reading(_ minutes: Double) -> GlucoseReading { GlucoseReading(time: now.addingTimeInterval(-minutes * 60), mgdl: 120, trend: .flat) }

private struct Empty: DiaryStore {
    func load() -> DiaryLogin? { nil }
    func save(_ login: DiaryLogin) throws {}
    func delete() throws {}
}

@Test func rehberAdimlariSirayla() {
    #expect(GuideStep.count == 5)
    #expect(GuideStep.allCases.map(\.number) == [nil, 1, 2, 3, 4, 5, nil])
    #expect(GuideStep.welcome.next == .design && GuideStep.design.next == .sensor && GuideStep.diary.next == .done && GuideStep.done.next == .done)
    #expect(GuideStep.welcome.previous == nil && GuideStep.pump.previous == .sensor)
}

@Test func sensorunDurumuNeYapilacaginiSoyler() {
    func line(_ vendor: Vendor?, last: GlucoseReading? = nil, loaded: Bool = true, error: SourceError? = nil) -> SetupLine {
        sensorLine(vendor, last: last, loaded: loaded, error: error, now: now)
    }
    #expect(line(nil).state == .missing)
    #expect(line(.dexcom, last: reading(3)) == SetupLine(.working, "Çalışıyor. Son ölçüm 3 dakika önce."))
    #expect(line(.dexcom, last: reading(40)).state == .problem)
    #expect(line(.dexcom, loaded: false).state == .working)
    // Dexcom'da en sık neden: Paylaşım kapalıdır.
    #expect(line(.dexcom).text.contains("Paylaşım"))
    // Eski ölçüm dururken giriş reddedildiyse önce giriş gerekir.
    #expect(line(.dexcom, last: reading(3), error: .badLogin) == SetupLine(.problem, SourceError.badLogin.text(.dexcom)))
}

@Test func pompaYalnizOkunabiliyorsaBagliGorunur() {
    func log(_ minutes: Double) -> InsulinLog {
        InsulinLog(boluses: [], basals: [], incomplete: false, from: now.addingTimeInterval(-86_400), to: now.addingTimeInterval(-minutes * 60))
    }
    // Glooko gibi geç gelen kaynakta okuma yeni olsa da son dozlar bilinmez.
    let late = pumpLine(.glooko, log: log(40), readAt: now, error: nil, now: now)
    #expect(late.state == .problem && late.text.contains("Sonraki dozlar bilinmiyor"))
    #expect(pumpLine(nil, log: nil, readAt: nil, error: nil, now: now).state == .missing)
    #expect(pumpLine(.nightscout, log: log(2), readAt: now.addingTimeInterval(-120), error: nil, now: now) == SetupLine(.working, "Dozlar Nightscout üzerinden geliyor. Son okuma 2 dakika önce."))
    #expect(pumpLine(.nightscout, log: log(0), readAt: now, error: .offline, now: now).state == .problem)
}

@Test func kalemEksikGorunmezBagliPompaKendiDurumunuGosterir() {
    #expect(pumpLine(nil, log: nil, readAt: nil, error: nil, pen: true, now: now) == SetupLine(.working, "Elle giriş. Dozlarınızı günlükte \"+\" düğmesiyle yazın."))
    #expect(pumpLine(.glooko, log: nil, readAt: nil, error: .offline, pen: true, now: now).state == .problem)
    #expect(pumpLine(.nightscout, log: nil, readAt: nil, error: nil, pen: true, now: now) == pumpLine(.nightscout, log: nil, readAt: nil, error: nil, now: now))
}

@Test func ozetUyarininKapaliOldugunuYazar() {
    #expect(alertLine(on: false, allowed: true, sensor: true) == SetupLine(.missing, "Kapalı. Şeker düşünce bildirim gelmez."))
    #expect(alertLine(on: true, allowed: false, sensor: true).state == .problem)
    #expect(alertLine(on: true, allowed: true, sensor: true) == SetupLine(.working, "Açık. Şeker düşünce bildirim gelir."))
    #expect(alertLine(on: true, allowed: true, sensor: false).text == "Açık. Sensörü bağlayınca çalışır.")
}

@Test func eksiklerBilerekGecileniSaymaz() {
    let missing = SetupLine(.missing, ""), broken = SetupLine(.problem, "")
    func gaps(_ diary: SetupLine, lock: Bool = false, alerts: Bool = false, skipped: Bool = false, sensor: Bool = true) -> Int {
        setupGaps(sensor: sensor, lockScreenBlocked: lock, alertsBlocked: alerts, diary: diary, diarySkipped: skipped).count
    }
    #expect(gaps(missing) == 1 && gaps(missing, skipped: true) == 0)
    // Bağlı günlük bozulursa, önceden geçilmiş olması gizlemez.
    #expect(gaps(broken, skipped: true) == 1)
    #expect(gaps(missing, lock: true, alerts: true) == 3 && gaps(missing, lock: true, sensor: false) == 1)
}

@MainActor @Test func telefondaOrnekSunucuYoksaGunlukBagliDegildir() async {
    let day = DayModel(store: Empty(), sample: nil)
    #expect(day.notConnected && day.needsConnection && !day.personal && day.line.state == .missing)
    day.load("today")
    day.retry()
    day.refresh()
    // Yükleniyor görünüp beklenmez, istek gönderilmez.
    #expect(day.notConnected && day.task == nil && !day.canAdd)
    await #expect(throws: DiaryError.self) { try await day.request { try await $0.day("today") } }
    #expect(day.notConnected)
    day.openConnect(in: .setup)
    #expect(day.connecting && day.connectPlace == .setup)
    day.closeConnect()
    #expect(!day.connecting)
}
