import BakimCore
import SwiftUI

/// Loop'un kaynağa yazdığı durum. Yalnız gösterir; pompaya komut veya doz önerisi yoktur.
struct LoopCard: View {
    let model: LiveModel
    let vendor: Vendor
    let now: Date

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            Text(tr("Loop durumu")).sectionTitle()
            if let error = model.loopError { Notice { WarningText(errorText(error)) } }
            if let status = model.loop {
                if status.stopped(now: now) {
                    StoppedNotice(minutes: status.lastRun.map { minutes(since: $0) }, vendor: vendor)
                } else if status.failedSince {
                    Notice { WarningText(tr("Loop'un son denemesi hata verdi. Loop uygulamasına bakın.")) }
                }
                facts(status)
            } else if model.loopError == nil {
                ProgressView(tr("Yükleniyor…"))
            }
        }
    }

    private func minutes(since time: Date) -> Int { max(0, Int(now.timeIntervalSince(time) / 60)) }

    private func facts(_ status: LoopStatus) -> some View {
        VStack(alignment: .leading, spacing: 10) {
            if let last = status.lastRun {
                fact(tr("Son çalışma"), "\(formatAge(minutes(since: last))) · \(formatClock(last))")
            } else if status.failedSince {
                fact(tr("Son çalışma"), tr("Son kayıtların hepsi hatalı"))
            } else {
                Text(tr("Son 24 saatte Loop kaydı yok. Loop kullanıyorsanız Loop uygulamasını ve {0} bağlantısını kontrol edin.", vendor.title))
                    .type(.body)
            }
            if status.lastRun != nil || status.insulin != nil {
                fact(tr("Etkisi süren insülin (IOB)"), text(status.insulin) { tr("{0} ünite", formatNumber($0)) })
            }
            if status.lastRun != nil || status.carbs != nil {
                fact(tr("Emilmekte olan karbonhidrat (COB)"), text(status.carbs) { tr("{0} g", formatNumber($0)) })
            }
            Rectangle().fill(Palette.line).frame(height: 1).padding(.vertical, 4)
            fact(tr("Sensör yaşı"), age(status.sensorAt))
            fact(tr("Set veya pod yaşı"), age(status.setAt))
            Text(tr("Sayılar Loop'un kendi hesabıdır, {0} üzerinden okunur. Buradan pompaya komut gönderilmez ve doz önerilmez.", vendor.title))
                .type(.secondary).foregroundStyle(Palette.textMuted)
        }
        .card()
    }

    private func age(_ time: Date?) -> String { time.map { formatDays(from: $0, now: now) } ?? tr("Son 30 günde kayıt yok") }

    /// Eski sayı güncel gibi görünmesin.
    private func text(_ reported: LoopStatus.Reported?, _ format: (Double) -> String) -> String {
        guard let reported else { return tr("Bilinmiyor") }
        return reported.isStale(now: now) ? tr("Güncel değil. {0} değeri: {1}", formatClock(reported.time), format(reported.value))
            : format(reported.value)
    }

    private func fact(_ title: String, _ value: String) -> some View {
        ViewThatFits(in: .horizontal) {
            HStack(alignment: .firstTextBaseline) {
                Text(title).type(.body).foregroundStyle(Palette.textMuted)
                Spacer(minLength: 12)
                Text(value).type(.bodyStrong)
            }
            VStack(alignment: .leading, spacing: 2) {
                Text(title).type(.body).foregroundStyle(Palette.textMuted)
                Text(value).type(.bodyStrong)
            }
        }
        .accessibilityElement(children: .combine)
    }

    private func errorText(_ error: SourceError) -> String {
        error == .badLogin
            ? tr("{0} Loop durumunu okuma izni vermedi. Erişim anahtarının yetkisini kontrol edin.", vendor.title)
            : tr("Loop durumu okunamadı. {0}", error.text(vendor))
    }
}

private struct StoppedNotice: View {
    /// nil: okunan kayıtların hepsi hatalı.
    let minutes: Int?
    let vendor: Vendor

    private var title: String {
        guard let minutes else { return tr("Loop çalışmayı tamamlayamıyor") }
        return minutes < 120 ? tr("{0} dakikadır Loop çalışması görünmüyor", minutes) : tr("{0} saattir Loop çalışması görünmüyor", minutes / 60)
    }

    var body: some View {
        Notice {
            VStack(alignment: .leading, spacing: 8) {
                WarningText(title).fontWeight(.semibold)
                Text(tr("Loop çalışıyor ama telefonunun interneti yok da olabilir; önce Loop uygulamasına bakın."))
                list(tr("Kontrol edin"), [
                    tr("Loop uygulaması açık mı, bir hata gösteriyor mu?"),
                    tr("Loop'un telefonu pompanın yakınında mı, Bluetooth açık mı?"),
                    tr("Sensör değeri geliyor mu?"),
                    tr("Pompada alarm, boş hazne, bitmiş pil veya durdurma var mı?"),
                    tr("Telefonun interneti ve {0} çalışıyor mu?", vendor.title),
                ])
                list(tr("Düzelene kadar"), [
                    tr("Loop dururken insülin kendiliğinden ayarlanmaz. Pompanın şu an ne verdiğini pompadan veya Loop uygulamasından doğrulayın."),
                    tr("Şekeri sensörün kendi uygulamasından izleyin, sensör yoksa parmak ucundan ölçün."),
                    tr("Pompa insülin vermiyorsa keton ölçün ve ekibinizin pompa arızası planını uygulayın. Planınız yoksa ekibinizi arayın."),
                ])
            }
        }
    }

    @ViewBuilder
    private func list(_ title: String, _ items: [String]) -> some View {
        Text(title).fontWeight(.semibold)
        ForEach(items, id: \.self) { Text("• \($0)") }
    }
}
