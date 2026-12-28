import BakimCore
import SwiftUI

/// Bakım sekmesinin sonundaki giriş kartı.
struct NewsCard: View {
    let model: NewsModel

    var body: some View {
        LinkCard(title: tr("Haberler ve hesaplar"), note: tr("Tip 1 diyabet haberleri, araştırmalar ve diyabetlilerin hesapları")) { model.open() }
    }
}

/// Dünyadan haberler, bilimsel yayınlar ve tip 1 diyabetli kişilerin hesapları. Bağlantılar uygulamanın dışında açılır.
struct NewsSheet: View {
    private enum Tab { case world, research, people }

    let model: NewsModel
    @State private var tab = Tab.world
    /// Boşsa bütün diller.
    @State private var lang = ""

    var body: some View {
        Page {
            VStack(alignment: .leading, spacing: 12) {
                SheetHeader(title: tr("Haberler ve hesaplar"), closeLabel: tr("Kapat")) { model.leave() }
                VStack(alignment: .leading, spacing: 12) {
                    Notice { WarningText(tr("Haberler ve paylaşımlar tıbbi öneri değildir. Dozunuzu ve tedavinizi bunlara göre değiştirmeyin.")) }
                    if model.view?.service == "test" { note(tr("Test verisi: başlıklar uydurmadır. Hesap listesi gerçektir.")) }
                    if let failure = model.failure {
                        Notice { WarningText(tr("Haberler alınamadı.") + " " + failure) }
                        Button(tr("Yeniden dene")) { Task { await model.load() } }.buttonStyle(SecondaryButtonStyle())
                    }
                    if let view = model.view {
                        Segments(label: tr("Haber türü"), options: [(.world, tr("Haberler")), (.research, tr("Araştırmalar")), (.people, tr("Hesaplar"))],
                                 selection: $tab)
                        switch tab {
                        case .world: headlines(view, "world")
                        case .research: headlines(view, "research")
                        case .people: people(view)
                        }
                    } else if model.failure == nil {
                        ProgressView(tr("Yükleniyor…")).frame(maxWidth: .infinity).padding(.top, 120)
                    }
                }
                .padding(.horizontal, 12)
            }
        }
        .task { await model.load() }
        .onChange(of: tab) { lang = "" }
    }

    private func note(_ text: String) -> some View {
        Text(text).type(.secondary).foregroundStyle(Palette.textMuted).padding(.horizontal, 8)
    }

    @ViewBuilder
    private func out(_ label: String, _ address: String) -> some View {
        if let url = URL(string: address) {
            Link(label, destination: url).type(.bodyStrong).frame(minHeight: 44).padding(.horizontal, 8)
        }
    }

    // MARK: Haberler ve araştırmalar

    @ViewBuilder
    private func headlines(_ view: NewsView, _ kind: String) -> some View {
        let languages = view.languages(kind)
        if languages.count > 1 {
            HStack {
                Text(tr("Haberin dili")).type(.bodyStrong)
                Spacer()
                Picker(tr("Haberin dili"), selection: $lang) {
                    Text(tr("Bütün diller")).tag("")
                    ForEach(languages, id: \.self) { Text(languageName($0)).tag($0) }
                }
            }
            .padding(.horizontal, 8)
        }
        if view.failed.contains(kind) {
            Notice {
                WarningText(kind == "world"
                    ? tr("Bazı haber siteleri yanıt vermedi. Liste eksik veya eski olabilir; daha sonra yeniden bakın.")
                    : tr("PubMed yanıt vermedi. Liste eksik veya eski olabilir; daha sonra yeniden bakın."))
            }
        }
        let shown = view.items(kind, lang: lang.isEmpty ? nil : lang)
        if shown.isEmpty { note(empty(view, kind)) } else { list(shown).card() }
        if kind == "world" {
            note(tr("Başlıklar üç haber sitesinden ve dünyadaki siteleri tarayan GDELT Project'ten gelir; tarih, haberin yayımlandığı veya ilk görüldüğü zamandır. Haberlerin doğruluğu denetlenmez, siteye bakıp siz değerlendirin."))
            out("The Conversation", "https://theconversation.com/")
            out("Medical Xpress", "https://medicalxpress.com/")
            out("Science Daily", "https://www.sciencedaily.com/")
            out("GDELT Project", "https://www.gdeltproject.org/")
        } else {
            note(tr("Kaynak: PubMed, ABD Ulusal Tıp Kütüphanesi. Karşılaştırmalı çalışmalar ve derlemeler; tarih, listeye eklendiği gündür. Tek bir çalışma kesin sonuç sayılmaz."))
            out("PubMed", "https://pubmed.ncbi.nlm.nih.gov/")
        }
    }

    private func empty(_ view: NewsView, _ kind: String) -> String {
        if view.service == "none" { return tr("Haber alma bu sunucuda kapalı.") }
        if view.failed.contains(kind) { return tr("Gösterilecek başlık yok.") }
        return kind == "world" ? tr("Yeni haber bulunamadı.") : tr("Yeni yayın bulunamadı.")
    }

    private func list(_ items: [NewsItem]) -> some View {
        VStack(alignment: .leading, spacing: 0) {
            ForEach(items) { item in
                if item.id != items.first?.id { Divider() }
                if let url = URL(string: item.url) {
                    Link(destination: url) {
                        VStack(alignment: .leading, spacing: 2) {
                            Text(item.title).type(.bodyStrong).foregroundStyle(Palette.text)
                            Text(item.about).type(.secondary).foregroundStyle(Palette.textMuted)
                        }
                        .multilineTextAlignment(.leading)
                        .frame(maxWidth: .infinity, minHeight: 56, alignment: .leading)
                        .padding(.vertical, 8)
                        .contentShape(Rectangle())
                    }
                }
            }
        }
    }

    // MARK: Hesaplar

    @ViewBuilder
    private func people(_ view: NewsView) -> some View {
        note(tr("Kendi tip 1 diyabetini herkese açık anlatan kişiler. Bu uygulamayla bağları yoktur, uygulamayı önermezler. Yazdıkları kendi deneyimleridir."))
        if view.failed.contains("post") {
            Notice { WarningText(tr("Bazı hesaplar yanıt vermedi. Liste eksik veya eski olabilir; daha sonra yeniden bakın.")) }
        }
        let posts = view.items("post")
        if !posts.isEmpty {
            VStack(alignment: .leading, spacing: 4) {
                Text(tr("Son paylaşımlar")).sectionTitle()
                list(posts)
            }
            .card()
        }
        VStack(alignment: .leading, spacing: 12) {
            Text(tr("Kişiler")).sectionTitle()
            ForEach(view.creators) { creator in
                if creator.id != view.creators.first?.id { Divider() }
                person(creator)
            }
        }
        .card()
        note(tr("Bağlantılar o servisin kendi sitesinde veya uygulamasında açılır; orada o servisin gizlilik kuralları geçerlidir."))
        if view.youtube {
            note(tr("Video başlıkları YouTube API Hizmetleri ile alınır."))
            out(tr("YouTube Hizmet Şartları"), "https://www.youtube.com/t/terms")
            out(tr("Google Gizlilik Politikası"), "https://policies.google.com/privacy")
        } else {
            note(tr("Son paylaşımlar yalnız blog yazılarını gösterir; videolar ve sosyal medya paylaşımları için hesaba gidin."))
        }
    }

    private func person(_ creator: Creator) -> some View {
        VStack(alignment: .leading, spacing: 4) {
            Text(creator.name).type(.bodyStrong)
            Text(creator.about).type(.secondary).foregroundStyle(Palette.textMuted)
            // Büyük yazıda düğmeler alt alta geçer.
            ViewThatFits(in: .horizontal) {
                HStack(spacing: 8) { links(creator) }
                VStack(alignment: .leading, spacing: 8) { links(creator) }
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }

    private func links(_ creator: Creator) -> some View {
        ForEach(creator.links) { link in
            if let url = URL(string: link.url) {
                Link(destination: url) {
                    Text(link.label).type(.bodyStrong).foregroundStyle(Palette.accent)
                        .fixedSize()
                        .padding(.horizontal, 14)
                        .frame(minHeight: 44)
                        .overlay(RoundedRectangle(cornerRadius: Corner.control, style: .continuous).stroke(Palette.line))
                        .contentShape(Rectangle())
                }
                .accessibilityLabel("\(creator.name), \(link.label)")
            }
        }
    }
}
