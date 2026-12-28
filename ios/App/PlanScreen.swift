import BakimCore
import SwiftUI

extension EnvironmentValues {
    /// Paket yetmediğinde hatanın yanında paketleri önermek için; pencerelere de geçer.
    @Entry var plans: PlanModel?
}

/// Paketler ve deneme. Uygulama ödeme almaz; paket yalnız sunucuda açıksa görünür.
struct PlanScreen: View {
    let plans: PlanModel
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        Page {
            VStack(alignment: .leading, spacing: 16) {
                SheetHeader(title: tr("Paketler"), closeLabel: tr("Kapat")) { dismiss() }
                VStack(alignment: .leading, spacing: 16) {
                    if let mine = plans.mine { account(mine) }
                    if let here = plans.here { diary(here) }
                    if plans.mine == nil, plans.here == nil { Notice { WarningText(tr("Paket bilgisi alınamadı. Yeniden deneyin.")) } }
                    VStack(alignment: .leading, spacing: 8) {
                        Text(tr("Her pakette açık")).sectionTitle()
                        Text(tr("Canlı şeker, uyarılar, kilit ekranı, elle kayıt, doz hesabı, 7 ve 14 günlük raporlar ve kayıtlarınızı indirme hiçbir pakete bağlı değildir.")).type(.body)
                        Text(tr("Paket bitince kayıtlarınız, eklediğiniz kişiler ve belgeler silinmez ve gizlenmez; yalnız sınırı aşan yenileri eklenemez.")).type(.body)
                    }
                    .card()
                    ForEach(plans.mine?.offers ?? []) { offer($0) }
                    muted(tr("Ücretli paketler henüz satışta değil. Uygulama ödeme almaz.")).padding(.horizontal, 8)
                }
                .padding(.horizontal, 20)
            }
        }
        .task { await plans.load() }
        .onDisappear { plans.clearMessage() }
        .onChange(of: plans.message) { if let message = plans.message { AccessibilityNotification.Announcement(message).post() } }
    }

    private func account(_ mine: AccountPlan) -> some View {
        VStack(alignment: .leading, spacing: 10) {
            Text(tr("Hesabınızın paketi")).sectionTitle()
            Text(mine.summary).type(.bodyStrong).accessibilityIdentifier("paketim")
            if let message = plans.message { Notice { WarningText(message) } }
            if mine.trialAvailable == true, let days = mine.trialDays {
                Text(tr("Aile paketini {0} gün deneyebilirsiniz. Ödeme bilgisi istenmez, süre bitince kendiliğinden ücretsize döner. Hesap başına bir kezdir.", days)).type(.body)
                Button(plans.busy ? tr("Lütfen bekleyin…") : tr("Ücretsiz denemeyi başlat")) { Task { await plans.startTrial() } }
                    .buttonStyle(PrimaryButtonStyle()).disabled(plans.busy)
            }
        }
        .card()
    }

    private func diary(_ here: DiaryPlan) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            Text(tr("Günlük:") + " " + (plans.person ?? "")).sectionTitle()
            Text(here.name ?? "").type(.bodyStrong)
            if !plans.ownsDiary { Text(tr("Bu günlükte sahibinin paketi geçer. Sizin paketiniz kendi günlüklerinizde geçerlidir.")).type(.body) }
            if let comments = here.comments, comments.limit > 0 { Text(commentsLeft(comments)).type(.body) }
            if let photos = here.photos, photos.limit > 0 { Text(photosLeft(photos)).type(.body) }
        }
        .card()
    }

    private func offer(_ offer: PlanOffer) -> some View {
        let on = offer.plan == plans.mine?.plan
        return VStack(alignment: .leading, spacing: 6) {
            HStack(spacing: 8) {
                Text(offer.name).sectionTitle()
                if on {
                    Image(systemName: "checkmark.circle.fill").foregroundStyle(Palette.accent).accessibilityHidden(true)
                    Text(tr("Paketiniz")).type(.secondary).foregroundStyle(Palette.textMuted)
                }
            }
            ForEach(offer.lines, id: \.self) { Text("• \($0)").type(.body) }
        }
        .card()
    }
}

func commentsLeft(_ quota: PlanQuota) -> String { tr("Bu ay kalan yorum hakkı: {0} / {1}", quota.left, quota.limit) }
func photosLeft(_ quota: PlanQuota) -> String { tr("Bu ay kalan fotoğraf hakkı: {0} / {1}", quota.left, quota.limit) }

/// Paket ekranını, hangi pencerede olursa olsun onun üstünde açar.
struct PlansButton: View {
    let plans: PlanModel
    @State private var open = false

    var body: some View {
        Button(tr("Paketleri gör")) { open = true }
            .buttonStyle(SecondaryButtonStyle())
            .sheet(isPresented: $open) { PlanScreen(plans: plans) }
    }
}

/// Ekrandaki hata paket yetmediği için çıktıysa paketleri önerir; değilse yer kaplamaz.
struct RefusedByPlan: View {
    let message: String?
    @Environment(\.plans) private var plans

    var body: some View {
        if let plans, plans.refused(message) { PlansButton(plans: plans) }
    }
}

/// Günlüğün paketinde olmayan özelliğin düğmesi yerine.
struct LockedFeature: View {
    let feature: PlanFeature
    let plans: PlanModel

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            Label(plans.about(feature), systemImage: "lock").type(.body)
            PlansButton(plans: plans)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }
}
