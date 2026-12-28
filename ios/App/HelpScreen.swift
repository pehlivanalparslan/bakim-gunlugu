import BakimCore
import SwiftUI

/// Acil numara, yakındaki hastane ve eczane, randevu yolları. Giriş yapmadan da açılır.
struct HelpSheet: View {
    /// Giriş yapılmadıysa yakındakiler listelenmez; numara ve harita kalır.
    let day: DayModel?
    /// Seyahat rehberinden seçili ülkeyle açmak için.
    var asked: String?
    let close: () -> Void

    @AppStorage("yardim-ulkesi") private var saved = "TR"
    @State private var chosen: String?
    @State private var located = false
    @State private var choosing = false
    @State private var kind: PlaceKind?
    @State private var view: PlacesView?
    @State private var failure: String?
    @State private var search: Task<Void, Never>?
    @State private var whereabouts = Whereabouts()

    private var country: String { chosen ?? asked ?? saved }
    private var number: String? { EmergencyNumbers.shared.number(for: country) }

    var body: some View {
        Page {
            VStack(alignment: .leading, spacing: 12) {
                SheetHeader(title: tr("Acil yardım"), closeLabel: tr("Kapat"), close: close)
                VStack(alignment: .leading, spacing: 12) {
                    emergency
                    nearby
                    appointment
                }
                .padding(.horizontal, 12)
            }
        }
        .sheet(isPresented: $choosing) {
            CountryList {
                (chosen, saved, located, choosing) = ($0, $0, false, false)
            } close: { choosing = false }
        }
        .onDisappear { search?.cancel() }
    }

    // MARK: Acil numara

    private var emergency: some View {
        VStack(alignment: .leading, spacing: 12) {
            if let url = telephone(number ?? EmergencyNumbers.fallback) {
                // iPhone aramadan önce onay ister.
                Link(destination: url) { Label(tr("Acil çağrı: {0}", number ?? EmergencyNumbers.fallback), systemImage: "phone.fill") }
                    .buttonStyle(PrimaryButtonStyle())
            }
            Text(tr("Bayılma, nöbet, yutamama, hızlı ve derin soluma, uyku hâli, durmayan kusma: yer aramayın, önce acil numarayı arayın. Yutamayan kişinin ağzına hiçbir şey vermeyin.")).type(.body)
            Button(tr("Bulunduğunuz ülke") + ": " + (country.isEmpty ? tr("Listede yok") : countryName(country))) { choosing = true }
                .buttonStyle(SecondaryButtonStyle())
            if located { small(tr("Ülke konumunuza göre seçildi: {0}.", countryName(country))) }
            if number == nil {
                Notice { WarningText(tr("Bu ülkenin numarasını doğrulayamadık. Çoğu ülkede cep telefonundan 112 acil hattı arar; açılmazsa yanınızdakilere yerel numarayı sorun.")) }
            } else if country != "TR" {
                small(tr("Numaralar Aralık 2026'da kontrol edildi, değişmiş olabilir. Açılmazsa 112'yi deneyin."))
            }
        }
        .card()
    }

    // MARK: Yakındakiler

    private var nearby: some View {
        VStack(alignment: .leading, spacing: 12) {
            Text(tr("Yakındakiler")).sectionTitle()
            if let day {
                ForEach(PlaceKind.allCases, id: \.self) { next in
                    Button(next.title) { find(next, in: day) }.buttonStyle(SecondaryButtonStyle())
                }
                small(tr("Konumunuz yalnız düğmeye basınca sorulur. Yaklaşık 100 metreye yuvarlanır, adınız ve sağlık verileriniz olmadan arama servisine gönderilir ve saklanmaz."))
            } else {
                small(tr("Uygulamanın içinde aramak için giriş yapın. Harita girişsiz de açılır; konumunuzu harita uygulaması kullanır."))
            }
            if let failure {
                Notice { WarningText(failure + " " + tr("Haritada arayabilirsiniz.")) }
            } else if let view, let kind {
                results(view, kind)
            } else if kind != nil {
                ProgressView(tr("Aranıyor…"))
            }
            out(tr("Haritada hastane ara"), PlaceKind.hospital.mapSearch(in: country))
            out(tr("Haritada eczane ara"), PlaceKind.pharmacy.mapSearch(in: country))
            if country == "TR" {
                small(tr("Resmî nöbetçi eczane listesi e-Devlet'tedir: \"TİTCK Nöbetçi Eczane Sorgulama\" diye arayın."))
                out("e-Devlet", URL(string: "https://www.turkiye.gov.tr/"))
            }
        }
        .card()
    }

    private func find(_ next: PlaceKind, in day: DayModel) {
        search?.cancel()
        (kind, view, failure) = (next, nil, nil)
        search = Task {
            do {
                let here = try await whereabouts.find()
                let found = try await day.request { try await $0.places(next, near: here) }
                guard !Task.isCancelled else { return }
                view = found
                if !found.test, let code = found.country, code != country { (chosen, located) = (code, true) }
            } catch {
                guard !Task.isCancelled, !(error is CancellationError) else { return }
                failure = (error as? Whereabouts.Failure)?.text ?? (error as? DiaryError)?.message ?? tr("Arama servisi yanıt vermedi.")
            }
        }
    }

    @ViewBuilder
    private func results(_ view: PlacesView, _ kind: PlaceKind) -> some View {
        if view.test { small(tr("Test verisi: yerler uydurmadır.")) }
        if view.onDuty {
            Text(tr("Şu an nöbetçi olduğu yazan eczaneler. Liste resmî değildir; gitmeden önce arayın.")).type(.body)
        } else if kind == .pharmacy {
            Notice {
                VStack(alignment: .leading, spacing: 6) {
                    if view.duty == "failed" { WarningText(tr("Nöbetçi listesi alınamadı.")) }
                    WarningText(tr("Bu eczanelerin şu an açık veya nöbetçi olduğu bilinmiyor. Gitmeden önce arayın."))
                }
            }
        } else {
            Notice { WarningText(tr("Hastanenin şu an açık olduğu ve diyabet aciline baktığı bilinmiyor. Durum acilse önce acil numarayı arayın.")) }
        }
        if view.places.isEmpty { Text(tr("Kaynakta yakın bir yer bulunamadı. Bu, yakında olmadığı anlamına gelmez.")).type(.body) }
        ForEach(view.places) { place in
            if place.id != view.places.first?.id { Divider() }
            row(place, kind)
        }
        if !view.onDuty, !view.test {
            small(tr("Kaynak:") + " © OpenStreetMap. " + tr("Gönüllülerin yazdığı veridir; eksik veya eski olabilir. Uzaklık kuş uçuşudur."))
            out("© OpenStreetMap", URL(string: "https://www.openstreetmap.org/copyright"))
        }
    }

    private func row(_ place: Place, _ kind: PlaceKind) -> some View {
        let name = place.name ?? kind.unnamed
        return VStack(alignment: .leading, spacing: 4) {
            Text(name).type(.bodyStrong).accessibilityAddTraits(.isHeader)
            small(place.about)
            if kind == .hospital { Text(place.emergencyNote).type(.body) }
            if let until = place.dutyUntil { Text(tr("Nöbet bitişi: {0}", formatDateTime(until))).type(.body) }
            if let hours = place.hours { small(tr("Kaynakta yazan saatler: {0}", hours)) }
            if let phone = place.phone, let url = telephone(phone) { out(phone, url, spoken: tr("{0}, ara", name)) }
            out(tr("Yol tarifi"), place.directions, spoken: tr("{0}, yol tarifi", name))
        }
    }

    // MARK: Randevu

    private var appointment: some View {
        VStack(alignment: .leading, spacing: 12) {
            Text(tr("Randevu")).sectionTitle()
            if country == "TR" {
                Text(tr("Devlet hastanesinde doktor ve saat MHRS'de seçilir. MHRS'nin başka uygulamalara açık bir randevu servisi bulunamadığı için buradan yalnız oraya geçilir.")).type(.body)
                out(tr("MHRS'yi aç"), URL(string: "https://www.mhrs.gov.tr/"))
                out(tr("Alo 182"), telephone("182"))
                Text(tr("Özel hastanede randevu, hastanenin kendi sitesinden veya telefonundan alınır.")).type(.body)
            } else {
                Text(tr("Seyahat sağlık sigortanızın yardım hattı anlaşmalı hastaneyi söyler ve çoğu zaman randevuyu da alır. Sigortanız yoksa hastaneyi doğrudan arayın.")).type(.body)
            }
        }
        .card()
    }

    private func small(_ text: String) -> some View { Text(text).type(.secondary).foregroundStyle(Palette.textMuted) }

    @ViewBuilder
    private func out(_ label: String, _ url: URL?, spoken: String? = nil) -> some View {
        if let url {
            Link(destination: url) {
                Text(label).type(.bodyStrong).foregroundStyle(Palette.accent).frame(maxWidth: .infinity, minHeight: 44, alignment: .leading).contentShape(Rectangle())
            }
            .accessibilityLabel(spoken ?? label)
        }
    }
}

private struct CountryList: View {
    let pick: (String) -> Void
    let close: () -> Void
    @State private var search = ""

    private var shown: [String] {
        let words = search.trimmingCharacters(in: .whitespaces)
        return EmergencyNumbers.shared.countries.filter { words.isEmpty || countryName($0).range(of: words, options: [.caseInsensitive, .diacriticInsensitive], locale: Language.locale) != nil }
    }

    var body: some View {
        NavigationStack {
            List {
                ForEach(shown, id: \.self) { code in Button(countryName(code)) { pick(code) } }
                Button(tr("Listede yok")) { pick("") }
            }
            .foregroundStyle(Palette.text)
            .searchable(text: $search, placement: .navigationBarDrawer(displayMode: .always), prompt: tr("Ülke ara"))
            .navigationTitle(tr("Bulunduğunuz ülke"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .cancellationAction) { Button(tr("Vazgeç"), action: close) } }
        }
    }
}
