import Foundation
import Testing
@testable import BakimCore

private let code = "ABCDEFGHJKLMNP23"

@Test func adresVeKodDenetlenir() throws {
    #expect(try DiaryLogin(address: " https://192.168.1.20/ ", code: "abcd-efgh-jklm-np23", password: nil)
        == DiaryLogin(address: "192.168.1.20:8443", code: code, password: nil))
    #expect(try DiaryLogin(address: "ev.local:9000", code: code, password: nil).address == "ev.local:9000")
    #expect(try DiaryLogin(address: "[fd00::1]", code: code, password: nil).address == "[fd00::1]:8443")
    for address in ["", "http://192.168.1.20", "a b", "ad@192.168.1.20", "192.168.1.20/yol", "192.168.1.20?a", "ev:0", "ev:99999"] {
        #expect(throws: DiaryError.self, "\(address)") { try DiaryLogin(address: address, code: code, password: nil) }
    }
    #expect(try DiaryLogin(address: "https://gunluk.example.com", code: " ", password: nil).address == "gunluk.example.com:443")
    for wrong in ["ABCD", code + "A", String(repeating: "1", count: 16), "ıBCDEFGHJKLMNP2Ş"] {
        #expect(throws: DiaryError.self, "\(wrong)") { try DiaryLogin(address: "ev", code: wrong, password: nil) }
    }
    // Küçük "i" Türkçe kuralla "İ" olmamalı.
    #expect(try DiaryLogin(address: "ev", code: "iiiiiiiiiiiiiiii", password: nil).code == String(repeating: "I", count: 16))
}

@Test func baglantiHatasiKodaGoreAnlatilir() {
    let home = DiaryClient.unreachable(.cancelled, code: code, offline: "x")
    #expect(home.contains("Güvenlik kodu bu adresteki"))
    #expect(DiaryClient.unreachable(.serverCertificateUntrusted, code: nil, offline: "x").contains("güvenlik kodunu da yazın"))
    #expect(DiaryClient.unreachable(.timedOut, code: nil, offline: "x") == "x")
}

/// SHA-256 özetinin ilk 80 bitinin Base32 yazımı; arka uçtaki PhoneConnection.code ile aynı kural.
@Test func kodArkaUctakiyleAynidir() {
    #expect(serverCode(Data("deneme sertifikasi".utf8)) == "VFH4RZDQJFZMA5II")
}

@Test func ulasilamayanSunucuAnlasilirIletiVerir() async {
    let diary = DiaryClient(baseURL: URL(string: "http://127.0.0.1:1")!)
    await #expect { try await diary.day("today") } throws: { ($0 as? DiaryError)?.message.contains("ulaşılamadı") == true }
    await #expect { try await diary.saveEntry(id: "a", Entry(type: "meal", effectiveAt: "x")) } throws: {
        ($0 as? DiaryError)?.message.contains("iki kez eklenmez") == true
    }
}
