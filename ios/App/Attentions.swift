import BakimCore
import SwiftUI
import UserNotifications

/// "Ben ilgileniyorum" ve "Bakabilir misiniz?" haberlerinin uygulama kapalıyken alınıp verilmesi. Haber, uygulama yeni ölçüm için
/// uyandığında kişisel günlükten okunur; bu yüzden gecikebilir. Kimsenin şeker uyarısını susturmaz.
@MainActor @Observable
final class Attentions {
    static let shared = Attentions()
    nonisolated static let category = "ilgilen"
    nonisolated static let answer = "ilgileniyorum"
    /// Bildirimin ait olduğu günlük; sunucudan gelen uyarıda da aynı adla yazar.
    nonisolated static let diaryKey = "diary"
    private static let id = "haber"

    private(set) var on = UserDefaults.standard.bool(forKey: "attention")
    @ObservationIgnored let session = DiarySession()
    /// Günlüğün bağlantısı telefon kilitliyken okunamaz; uygulama arkada yaşadığı sürece son okunan kullanılır.
    @ObservationIgnored private var login: DiaryLogin?

    /// Bildirimdeki düğme telefonun kilidini açtırır: günlüğün şifresi yalnız o zaman okunur ve başkası haber veremez.
    func start() {
        guard on else { return }
        let action = UNNotificationAction(identifier: Self.answer, title: AttentionKind.handling.label, options: [.authenticationRequired])
        UNUserNotificationCenter.current().setNotificationCategories([UNNotificationCategory(identifier: Self.category, actions: [action], intentIdentifiers: [])])
        remember()
    }

    func turn(_ next: Bool) async {
        on = next
        UserDefaults.standard.set(next, forKey: "attention")
        if next {
            _ = try? await UNUserNotificationCenter.current().requestAuthorization(options: [.alert, .sound])
            start()
        } else {
            login = nil
            dismiss()
        }
        RemoteAlerts.shared.sync()
    }

    /// Günlükten çıkıldı veya başka kişi girdi.
    func forget() async { if on { await turn(false) } }

    /// Düşük şeker bildirimine haber düğmesi ekler. Şeker sensörden gelir; birden çok günlük varsa haber yalnız o sensörün günlüğüne gider.
    func addAnswer(_ content: UNMutableNotificationContent) {
        remember()
        guard on, let login else { return }
        if login.many == true {
            guard let diary = LiveModel.shared.export.diaryId else { return }
            content.userInfo = [Self.diaryKey: diary]
        }
        content.categoryIdentifier = Self.category
    }

    private func remember() { if let saved = DiaryKeychain().load() { login = saved } }

    /// Başkasının yeni haberi varsa bildirir. Günlüğe ulaşılamazsa sessiz kalır; bir sonraki uyanmada yeniden bakılır.
    func check(now: Date = .now) async {
        guard on else { return }
        remember()
        guard let login, login.many != true || login.diary != nil, let view = try? await session.ask(login, { try await $0.attention() }), on else { return }
        if view.signal == nil { dismiss() }
        guard let signal = view.news(seen: UserDefaults.standard.string(forKey: "attention-seen"), now: now) else { return }
        seen(signal.id)
        await show(login.person.map { "\($0): \(signal.title)" } ?? signal.title, signal.detail, answers: signal.kind == .help, diary: login.diary)
    }

    /// Uygulamada görülen haber ayrıca bildirilmez.
    func seen(_ id: String) { UserDefaults.standard.set(id, forKey: "attention-seen") }

    /// Bildirimdeki düğme. Sonuç her durumda bildirilir; gitmeyen haber gitmiş sanılmasın.
    /// `diary`: bildirimin günlüğü; o sırada ekranda başkası açık olabilir.
    func tell(_ kind: AttentionKind, diary: String?) async {
        remember()
        var login = login
        if login?.many == true, let diary { login?.diary = diary }
        var problem: String?
        if let login {
            do { try await session.ask(login) { try await $0.tell(kind) } } catch let error as DiaryError { problem = error.message } catch { problem = tr("Haber verildiği doğrulanamadı. Yeniden deneyin.") }
        } else { problem = tr("Günlüğe giriş yapılmamış. Önce giriş yapın.") }
        if let problem { await show(tr("Haber verilemedi"), tr("{0} Diğer kişileri telefonla arayın.", problem)) } else {
            await show(tr("Haber verildi"), tr("Diğer kişilerin telefonu bir sonraki okumada bildirir; birkaç dakika sürebilir."), quiet: true)
        }
    }

    private func show(_ title: String, _ text: String, answers: Bool = false, quiet: Bool = false, diary: String? = nil) async {
        let content = UNMutableNotificationContent()
        content.title = title
        content.body = text
        if !quiet { content.sound = .default }
        if answers { content.categoryIdentifier = Self.category }
        if let diary { content.userInfo = [Self.diaryKey: diary] }
        try? await UNUserNotificationCenter.current().add(UNNotificationRequest(identifier: Self.id, content: content, trigger: nil))
    }

    private func dismiss() { UNUserNotificationCenter.current().removeDeliveredNotifications(withIdentifiers: [Self.id]) }
}

/// "Canlı" sekmesinde son haber ve haber verme düğmeleri.
struct AttentionCard: View {
    let model: AttentionModel
    let day: DayModel
    private let attentions = Attentions.shared
    @Environment(\.scenePhase) private var scenePhase

    init(model: AttentionModel, day: DayModel) {
        self.model = model
        self.day = day
    }

    private struct Key: Equatable { let who: String?; let active: Bool }

    var body: some View {
        if model.possible {
            VStack(alignment: .leading, spacing: 10) {
                Text(tr("Kim ilgileniyor?")).sectionTitle()
                if let signal = model.signal {
                    VStack(alignment: .leading, spacing: 2) {
                        Text(signal.title).type(.bodyStrong)
                        muted(signal.detail)
                    }
                    .accessibilityElement(children: .combine)
                } else {
                    muted(tr("Şeker düştüğünde ilgilendiğinizi buradan yazın; şekeri izleyen diğer kişiler görür. Haber 30 dakika kalır ve kimsenin uyarısını susturmaz."))
                }
                if let problem = model.problem { Notice { WarningText(problem) } }
                ForEach(AttentionKind.allCases.filter { model.signal?.mine != true || model.signal?.kind != $0 }, id: \.self) { kind in
                    Button(kind.label) { Task { await model.tell(kind) } }.buttonStyle(SecondaryButtonStyle()).disabled(model.busy)
                }
                if model.signal?.mine == true {
                    Button(tr("Haberi geri al")) { Task { await model.withdraw() } }.buttonStyle(SecondaryButtonStyle()).disabled(model.busy)
                }
                background
            }
            .card()
            .task(id: Key(who: day.who, active: scenePhase == .active)) {
                guard scenePhase == .active else { return }
                while !Task.isCancelled {
                    await model.load()
                    try? await Task.sleep(for: .seconds(30))
                }
            }
            .onChange(of: model.signal?.id, initial: true) { if let id = model.signal?.id { attentions.seen(id) } }
        }
    }

    @ViewBuilder
    private var background: some View {
        let keeps = day.login?.password != nil
        Toggle(tr("Uygulama kapalıyken de haber al"), isOn: Binding { attentions.on && keeps } set: { on in Task { await attentions.turn(on) } })
            .type(.bodyStrong).tint(Palette.accent).disabled(!keeps)
        muted(keeps ? tr("Haber, uygulama yeni ölçüm için uyanınca okunur; gecikebilir. Telefon yeniden başladıysa uygulamayı bir kez açın. Düşük şeker bildirimine \"Ben ilgileniyorum\" düğmesi de eklenir.")
            : tr("Bunun için günlüğe şifreyi telefonda saklayarak giriş yapın."))
    }

    private func muted(_ text: String) -> some View {
        Text(text).type(.secondary).foregroundStyle(Palette.textMuted)
    }
}
