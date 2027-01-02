import Foundation
import Observation

public enum DayState: Sendable {
    case loading
    case failed(String)
    case loaded(DayView)
    /// Şeker, insülin ve öğün bu kişiyle paylaşılmıyor. "Kayıt yok" anlamına gelmez.
    case notShared
    /// Kişisel günlüğün oturumu yok; şifre istenir.
    case signedOut
    /// Giriş yapıldı ama kimin günlüğünün açılacağı seçilmedi.
    case choosing
    /// Günlük sahibi açık rıza vermeden hiçbir kayıt alınmaz ve gösterilmez.
    case consent(ConsentInfo)
    /// Bağlı günlük yok ve örnek sunucu da yok; gerçek telefonda ilk açılış böyledir.
    case notConnected
}

/// Bağlanma formunu açan ekran. Form yalnız o ekranda gösterilir; iOS iki yerden aynı anda pencere açamaz.
public enum ConnectPlace: Sendable { case main, setup }

/// Kişisel günlüğün bağlantısının saklandığı yer.
@MainActor
public protocol DiaryStore {
    func load() -> DiaryLogin?
    func save(_ login: DiaryLogin) throws
    func delete() throws
}

/// Örnek günlük veya bağlanılan kişisel günlük.
@MainActor @Observable
public final class DayModel {
    /// Yoksa örnek kiptir.
    public private(set) var login: DiaryLogin?
    public private(set) var state = DayState.loading
    /// Giren kişi ve izinleri; sunucu her gün yanıtından önce yeniden söyler.
    public private(set) var me: Me?
    /// Birden çok günlüklü sunucudaki hesap ve günlükleri; henüz okunmadıysa nil.
    public private(set) var account: Account?
    /// Bağlantıyla gelen veya elle yazılan davet; kabul edilene veya vazgeçilene kadar durur.
    public var invitation: InviteLink?
    /// Bağlanma formu açık.
    public var connecting: Bool { connectPlace != nil }
    public private(set) var connectPlace: ConnectPlace?
    /// Davet için gereken formu gösterecek ekran; rehber ana ekranı örterken rehberdir.
    public var invitePlace = ConnectPlace.main
    /// Açık kayıt formu. Oturum kapansa da yazılanlar durur.
    public private(set) var draft: EntryDraft?
    /// Açık formun üstündeki karbonhidrat tahmini.
    public private(set) var meal: MealEstimate?
    /// Son 30 günde sık yenenler; öğün formunda önerilir.
    public private(set) var frequent: [FrequentMeal] = []
    /// Formu dolduran söz ve ondan anlaşılan; elle bir şey değişince kalkar.
    public private(set) var heard: (text: String, read: String)?
    /// Form gönderiliyor.
    public private(set) var busy = false
    /// "Şimdi ne yapmalı?" ekranı açık.
    public var advising = false
    /// Açık formun hatası.
    public private(set) var message: String?

    private var savedId: String?
    private var deleted = false
    private var requested = "today"
    private var fetchedAt = Date.distantPast
    private var fetching = false
    /// Sensör veya pompadan günlüğe yeni kayıt yazıldıkça artar; açık olan gün ekranı bir dakikayı beklemeden yenilenir.
    public private(set) var arrivals = 0
    private(set) var task: Task<Void, Never>?
    private var diary: (any Diary)? { didSet { entrance = SharedSignIn() } }
    private var entrance = SharedSignIn()
    private let sample: (any Diary)?
    private let store: any DiaryStore
    private let makeDiary: (DiaryLogin) -> any Diary
    private let clock: () -> Date

    public init(store: any DiaryStore, sample: (any Diary)?, makeDiary: @escaping (DiaryLogin) -> any Diary = { $0.makeDiary() },
                clock: @escaping () -> Date = { .now }) {
        self.store = store
        self.sample = sample
        self.makeDiary = makeDiary
        self.clock = clock
        let saved = store.load()
        login = saved
        diary = saved.map(makeDiary) ?? sample
        if diary == nil { state = .notConnected }
    }

    public var personal: Bool { login != nil }

    /// Bağlanılan günlük ve giren kişi; örnek kipte nil. Birinin ekranı veya formu diğerine taşınmasın diye karşılaştırılır.
    public var who: String? { login?.who }

    /// Birden çok günlüklü sunucuda açık olan günlüğün kime ait olduğu; diğerlerinde nil.
    public var person: String? { login?.many == true && login?.diary != nil ? login?.person : nil }

    /// Yalnız görünüm içindir: yapılamayacak işin düğmesi gösterilmez. Yetkiyi sunucu denetler.
    public func may(_ needed: String...) -> Bool {
        guard let me else { return login?.name == nil }
        return needed.allSatisfy(me.permissions.contains)
    }

    /// Not, soru, uyku, seyahat ve randevu özeti yalnız günlük sahibine açıktır.
    public var owner: Bool { me?.owner ?? (login?.name == nil) }

    public var seesReport: Bool { may("glucose", "insulin", "meals", "history") }
    public var seesCare: Bool { may("care") || may("card") || may("health") || may("tasks") }

    /// Eklenebilecek kayıt türleri.
    public var entryTypes: [EntryType] {
        guard may("write") else { return [] }
        return EntryType.allCases.filter {
            switch $0 {
            case .meal: may("meals")
            case .fingerstick: may("glucose")
            case .insulin: may("insulin")
            }
        }
    }

    /// "+" menüsünde bu kişinin ekleyebileceği türler.
    public var addKinds: [AddKind] { AddKind.allCases.filter { may("write", $0.permission) && (!$0.ownerOnly || owner) } }

    public var view: DayView? { if case .loaded(let view) = state { view } else { nil } }

    /// Canlı grafiklerin aralığı. Örnek günlüğün hedefi gerçek ölçümlere uygulanmaz; yanıt henüz gelmediyse nil.
    public var liveLimits: GlucoseLimits? {
        guard personal else { return .general }
        return switch state {
        case .loaded(let view): GlucoseLimits(view.target)
        case .notShared, .notConnected: .general
        case .loading, .failed, .signedOut, .choosing, .consent: nil
        }
    }

    public var signedOut: Bool { if case .signedOut = state { true } else { false } }

    /// Son kaydetme veya silmenin sonucu.
    public var notice: String? {
        deleted ? tr("Kayıt silindi.") : view?.events.first { $0.id == savedId }.map(savedText)
    }

    // MARK: Gün

    /// Yeni gün istenince eski veri hemen kaldırılır; yanlış tarih altında görünmez.
    public func load(_ day: String) {
        clearNotice()
        show(day)
    }

    /// Ekrandaki günden önceki veya sonraki gün; bugünden sonrası yoktur.
    public func step(_ days: Int) {
        guard let view, days < 0 || view.day != view.today else { return }
        let next = addDays(view.day, days)
        load(next == view.today ? "today" : next)
    }

    public func retry() { show(requested) }

    private func show(_ day: String) {
        requested = day
        guard diary != nil else {
            stopFetching()
            state = .notConnected
            return
        }
        state = .loading
        if login?.many == true, login?.diary == nil || account == nil { findDiary() } else { fetch() }
    }

    /// Gerçek saatte açık kalan ekran eski değeri yeni gibi göstermesin diye bir dakikadan eski günü yerinde yeniler.
    /// Yenilenemezse hata gösterilir; hata ekranı da böyle kendiliğinden düzelir.
    public func refresh() {
        guard personal, !fetching, !busy, draft == nil, abs(clock().timeIntervalSince(fetchedAt)) >= 60 else { return }
        switch state {
        case .loaded, .notShared, .failed: fetch()
        case .loading, .signedOut, .notConnected, .choosing, .consent: break
        }
    }

    /// Hedef değişince açık gün de yeni aralıkla çizilir.
    public func targetChanged() {
        if case .loaded = state { fetch() }
    }

    func received() {
        fetchedAt = .distantPast
        arrivals += 1
    }

    private func fetch() {
        let day = requested
        fetchedAt = clock()
        task?.cancel()
        fetching = true
        task = Task {
            do {
                let (person, view, missing) = try await ask { diary in
                    let me = try await diary.me()
                    if let missing = diary.consent, missing.givenAt == nil { return (me, nil as DayView?, missing as ConsentInfo?) }
                    let sees = me.map { !Set($0.permissions).isDisjoint(with: ["glucose", "insulin", "meals"]) } ?? true
                    return (me, sees ? try await diary.day(day) : nil, nil)
                }
                try Task.checkCancellation()
                me = person
                state = missing.map(DayState.consent) ?? view.map(DayState.loaded) ?? .notShared
            } catch let error as DiaryError {
                guard !Task.isCancelled else { return }
                if !handleSignedOut(error) { state = .failed(error.message) }
            } catch { return }
            fetching = false
        }
    }

    // MARK: Günlük seçimi

    /// Hesabın günlüklerini okur; seçilmiş olan artık yoksa seçim ekranına döner.
    private func findDiary() {
        task?.cancel()
        fetching = true
        task = Task {
            do {
                let before = login?.diary
                try await loadAccount()
                try Task.checkCancellation()
                fetching = false
                // Değiştiyse yeni günlük zaten açılıyor.
                if login?.diary == before { if before == nil { state = .choosing } else { fetch() } }
            } catch let error as DiaryError {
                guard !Task.isCancelled else { return }
                fetching = false
                if !handleSignedOut(error) { state = .failed(error.message) }
            } catch {}
        }
    }

    /// Günlüğün adı değiştiyse ekranda da değişir; erişim bittiyse veya günlük silindiyse kapanır.
    public func loadAccount() async throws {
        let before = who
        let found = try await ask { try await $0.account() }
        guard who == before else { return }
        account = found
        let opened = found.diaries.first { $0.id == login?.diary } ?? (found.diaries.count == 1 ? found.diaries[0] : nil)
        if opened?.id != login?.diary { use(opened) } else if let opened, opened.person != login?.person, var next = login {
            next.person = opened.person
            if (try? store.save(next)) != nil { login = next }
        }
    }

    /// Başka günlüğü açar. Öncekinin ekranı ve formu ondan önce kapanır; gönderilmekte olan kayıt varken geçilmez.
    @discardableResult
    public func open(_ choice: DiaryChoice?) -> Bool {
        guard !busy, login?.many == true else { return false }
        use(choice)
        return true
    }

    private func use(_ choice: DiaryChoice?) {
        guard var next = login else { return }
        (next.diary, next.person) = (choice?.id, choice?.person)
        clearNotice()
        forgetPerson()
        // Saklanamazsa yalnız uygulama yeniden açılınca önceki günlük gelir; adı ekranda yazar.
        try? store.save(next)
        login = next
        diary = diary?.open(next.diary)
        if choice == nil {
            stopFetching()
            state = .choosing
        } else { load("today") }
    }

    private func stopFetching() {
        task?.cancel()
        fetching = false
    }

    /// Oturum kapandıysa ve şifre saklıysa bir kez yeniden giriş yapıp isteği yineler.
    func ask<Value: Sendable>(_ action: @Sendable (any Diary) async throws -> Value) async throws -> Value {
        guard let diary else { throw DiaryError(tr("Önce kişisel günlüğe bağlanın.")) }
        return try await entrance.ask(diary, name: login?.name, password: login?.password, action)
    }

    /// Kayıt aktarma gibi günlük ekranı dışındaki istekler. Oturum kapandıysa giriş istenir ve hata yine fırlatılır.
    public func request<Value: Sendable>(_ action: @Sendable (any Diary) async throws -> Value) async throws -> Value {
        do {
            return try await ask(action)
        } catch let error as DiaryError {
            if !Task.isCancelled { _ = handleSignedOut(error) }
            throw error
        }
    }

    /// Birden çok istekten oluşan iş: arada başka günlük açıldıysa kalanı ona gitmez.
    func request<Value: Sendable>(for who: String?, _ action: @Sendable (any Diary) async throws -> Value) async throws -> Value {
        guard who == self.who else { throw CancellationError() }
        return try await request(action)
    }

    // MARK: Bağlantı

    /// Hata giriş gerektiriyorsa giriş formuna geçer.
    private func handleSignedOut(_ error: DiaryError) -> Bool {
        if error.problem == .other { return false }
        // Yanlış şifre yeniden denenirse sunucu girişi kilitler.
        if error.problem == .wrongPassword { forgetPassword() }
        stopFetching()
        state = .signedOut
        message = error.message
        return true
    }

    private func forgetPassword() {
        guard login?.password != nil else { return }
        login?.password = nil
        guard let login else { return }
        // Üzerine yazılamazsa şifre telefonda kalmasın diye kayıt silinir.
        do { try store.save(login) } catch { try? store.delete() }
    }

    public func openConnect(in place: ConnectPlace = .main) {
        message = nil
        connectPlace = place
    }

    public func closeConnect() {
        guard !busy, connecting else { return }
        connectPlace = nil
        invitation = nil
    }

    /// Bağlanma ekranına yapıştırılan davet, dokunulan bağlantı gibi açılır.
    public func openInvite(_ link: InviteLink) {
        closeConnect()
        invitation = link
    }

    /// `name` boşsa günlük sahibi girer. `invite` varsa kişi davet koduyla katılır ve `password` yeni şifresi olur.
    public func connect(address: String, code: String, name: String = "", password: String, keep: Bool, invite: String? = nil) async {
        await submit {
            let link = invite.flatMap { InviteLink($0) }
            let login = try DiaryLogin(address: link?.address ?? address, code: link?.server ?? code, password: keep ? password : nil)
            try await signIn(login, name, password, link?.invite ?? invite)
        }
    }

    public func signIn(name: String = "", password: String, keep: Bool, invite: String? = nil) async {
        guard var login else { return }
        login.password = keep ? password : nil
        // Bağlantının tamamı yapıştırıldıysa yalnız kodu kullanılır; sunucu değişmez.
        let code = invite.map { InviteLink($0)?.invite ?? $0 }
        await submit { [login] in try await signIn(login, name, password, code) }
    }

    /// Giriş önce sunucuda denenir; yalnız kabul edilirse saklanır.
    private func signIn(_ given: DiaryLogin, _ name: String, _ password: String, _ invite: String?) async throws {
        var newLogin = given
        let candidate = makeDiary(given)
        if let invite {
            if try await candidate.server().many {
                // Bu sunucuda önce kişisel hesap açılır; ayrı ekranı vardır.
                invitation = InviteLink(address: given.address, server: given.code, invite: invite)
                connectPlace = nil
                return
            }
            newLogin.name = try await candidate.join(invite: invite, password: password)
        } else {
            let name = name.trimmingCharacters(in: .whitespacesAndNewlines)
            newLogin.name = name.isEmpty ? nil : name
            try await candidate.signIn(name: newLogin.name, password: password)
        }
        try await enter(candidate, newLogin)
    }

    /// Sunucunun kabul ettiği bağlantıya geçer. Birden çok günlük varsa `wanted`, o yoksa önceki seçim veya tek günlük açılır.
    private func enter(_ candidate: any Diary, _ given: DiaryLogin, wanted: String? = nil) async throws {
        var newLogin = given
        let account = try await candidate.server().many ? try await candidate.account() : nil
        (newLogin.many, newLogin.diary, newLogin.person) = (nil, nil, nil)
        if let account {
            let before = login.flatMap { $0.address == given.address && $0.name == account.login ? $0.diary : nil }
            let choice = account.diaries.first { $0.id == wanted ?? before } ?? (account.diaries.count == 1 ? account.diaries[0] : nil)
            (newLogin.name, newLogin.many, newLogin.diary, newLogin.person) = (account.login, true, choice?.id, choice?.person)
        }
        do { try store.save(newLogin) } catch {
            throw DiaryError(tr("Bağlantı bu telefona kaydedilemedi. Yeniden deneyin."))
        }
        // Başka kişi girdiyse öncekinin yarım formu ve izinleri kalmaz.
        if newLogin.who != login?.who { forgetPerson() }
        login = newLogin
        self.account = account
        diary = account == nil ? candidate : candidate.open(newLogin.diary)
        connectPlace = nil
        // Tek günlüklü sunucuda davet girişle birlikte kullanıldı; ötekinde katılma ayrıca onaylanır.
        if account == nil { invitation = nil }
        retry()
    }

    /// Davetle yeni hesap açar ve günlüğe katılır. Kurtarma kodunu verir; kod yalnız bir kez gösterilir.
    func signUp(_ link: InviteLink, _ info: InviteInfo, _ person: NewPerson, keep: Bool) async throws -> String {
        var login = try DiaryLogin(address: link.address, code: link.server, password: keep ? person.password : nil)
        login.name = person.login
        let candidate = makeDiary(login)
        _ = try await candidate.server()
        let code = try await candidate.signUp(person)
        // Katılma başarısız olursa davet durur ve girişten sonra yeniden sorulur.
        let joined = info.newFamily ? nil : try? await candidate.joinDiary(link.invite)
        if info.newFamily || joined != nil { invitation = nil }
        do { try await enter(candidate, login, wanted: joined?.id) } catch {
            // Hesap açıldı ve kod kaybolmamalı; kişi giriş ekranından girer.
            connectPlace = invitePlace
            message = tr("Hesabınız açıldı ama günlük açılamadı. Kullanıcı adınız ve şifrenizle giriş yapın.")
        }
        return code
    }

    /// Hesabı olan kişi davetin sunucusuna girer; katılmayı girişten sonra onaylar.
    func signIn(for link: InviteLink, name: String, password: String, keep: Bool) async throws {
        try await signIn(DiaryLogin(address: link.address, code: link.server, password: keep ? password : nil), name, password, nil)
    }

    func look(_ link: InviteLink) async throws -> (ServerInfo, InviteInfo?) {
        let candidate = makeDiary(try DiaryLogin(address: link.address, code: link.server, password: nil))
        let server = try await candidate.server()
        return (server, server.many ? try await candidate.lookAtInvite(link.invite) : nil)
    }

    private func forgetPerson() {
        me = nil
        draft = nil
        meal = nil
        frequent = []
        advising = false
    }

    /// Günlük sahibi adını değiştirdi; telefon eski adla giriş denemesin.
    func ownerRenamed() {
        guard var next = login, next.many != true, next.name != nil else { return }
        next.name = nil
        // Saklanamazsa eski ad kalır; sahip sonraki girişte adını yeniden yazar.
        guard (try? store.save(next)) != nil else { return }
        login = next
    }

    public func signOut() {
        guard personal, !busy else { return }
        forgetPassword()
        stopFetching()
        clearNotice()
        message = nil
        state = .signedOut
        endSession()
    }

    /// Sunucuya ulaşılamazsa oturum orada 30 dakikada kapanır; telefon çerezi her durumda unutur.
    private func endSession() { Task { [diary] in try? await diary?.signOut() } }

    /// Adresi, kodu ve şifreyi siler; örnek kipe döner. Silinemezse hata fırlatır ve bağlantı kalır.
    public func disconnect() throws {
        guard !busy else { return }
        try store.delete()
        stopFetching()
        endSession()
        login = nil
        account = nil
        diary = sample
        forgetPerson()
        message = nil
        load("today")
    }

    // MARK: Kayıt

    /// Örnek kipte saat sabittir.
    public var now: Date { personal ? clock() : view.map { date($0.now) } ?? clock() }

    /// Örnek kipte saat sunucudan geldiği için gün yüklenmiş olmalı.
    public var canAdd: Bool { !entryTypes.isEmpty && (personal ? !signedOut : view != nil) }

    /// Bağlı günlük ve örnek sunucu yok; istek gönderilecek yer olmadığı için sekmeler nedenini ve ne yapılacağını yazar.
    public var notConnected: Bool { if case .notConnected = state { true } else { false } }

    /// Kaydın gideceği yer yok: günlük bağlı değil, örnek sunucu da yok veya yanıt vermiyor.
    public var needsConnection: Bool {
        switch state {
        case .notConnected: true
        case .failed: !personal
        default: false
        }
    }

    /// `today` doğruysa ekranda başka gün açık olsa da bugüne eklenir.
    public func add(today: Bool, type: EntryType = .meal) {
        guard canAdd, !busy else { return }
        var draft = EntryDraft(day: today ? turkeyDay(now) : view?.day ?? turkeyDay(now), now: now)
        draft.type = type
        if let first = entryTypes.first, !entryTypes.contains(draft.type) { draft.type = first }
        openDraft(draft)
        Task { await loadFrequent() }
    }

    /// Öneri gelmezse form onsuz da tamdır; hata gösterilmez.
    func loadFrequent() async {
        guard may("meals", "history") else { return }
        let person = who
        if let meals = try? await ask({ try await $0.frequentMeals() }), who == person { frequent = meals }
    }

    /// Söylenen kaydın formu açılamayacaksa nedeni.
    public func problem(adding said: SpokenEntry) -> String? {
        if signedOut { return tr("Günlüğe giriş yapılmamış. Önce giriş yapın.") }
        if needsConnection { return tr("Önce Günlük sekmesinden kişisel günlüğe bağlanın.") }
        guard entryTypes.contains(said.type) else { return tr("Bu kayıt türünü ekleme izniniz yok.") }
        return canAdd && !busy ? nil : tr("Günlük şu an açık değil. Günlük sekmesine bakıp yeniden deneyin.")
    }

    /// Söylenen kaydın formunu doldurup açar; kaydı kişi ekranda onaylar.
    public func add(_ said: SpokenEntry, text: String) {
        guard problem(adding: said) == nil else { return }
        add(today: true, type: said.type)
        fill(said, text)
    }

    /// Açık formu söylenenle doldurur; kayıt oluşturmaz.
    public func dictate(_ text: String) {
        guard !busy, draft != nil else { return }
        heard = nil
        switch understand(text) {
        case .entry(let said) where entryTypes.contains(said.type): fill(said, text)
        case .entry: message = tr("Bu kayıt türünü ekleme izniniz yok.")
        case .refused(let why): message = why.text
        default: message = tr("\"{0}\" kayıt olarak anlaşılamadı.", text)
        }
    }

    private func fill(_ said: SpokenEntry, _ text: String) {
        message = nil
        draft?.fill(said, now: now)
        heard = (text, said.readBack(now: now))
    }

    public func edit(_ event: CareEvent) {
        guard event.editable == true, may("write"), !busy else { return }
        openDraft(EntryDraft(event))
    }

    private func openDraft(_ new: EntryDraft) {
        clearNotice()
        message = nil
        heard = nil
        draft = new
    }

    public func change(_ next: EntryDraft) {
        guard !busy, draft?.id == next.id, draft != next else { return }
        message = nil
        heard = nil
        draft = next
    }

    /// Sonucu doğrulanamayan kayıt sunucuya ulaşmış olabilir; gün yeniden okunur.
    public func closeDraft() {
        guard !busy, draft != nil else { return }
        draft = nil
        meal = nil
        if !signedOut { retry() }
    }

    // MARK: Karbonhidrat tahmini

    public func openMeal() async {
        await submit { meal = MealEstimate(table: try await ask { try await $0.foods() }, picks: draft?.picks ?? []) }
    }

    /// Bugüne yeni bir öğün açar ve yiyeceğin miktarını sordurur; kayıt oluşturmaz.
    public func add(_ pick: FoodPick) async {
        guard canAdd, !busy, entryTypes.contains(.meal) else { return }
        add(today: true)
        await openMeal()
        meal?.asked = pick
    }

    /// Miktarı sorulacak yiyeceği bir kez verir.
    public func takeAsked() -> FoodPick? {
        defer { meal?.asked = nil }
        return meal?.asked
    }

    public func change(picks: [FoodPick]) {
        guard !busy, meal != nil, meal?.picks != picks else { return }
        message = nil
        meal?.picks = picks
    }

    /// Yiyeceği ekler veya öğündeki satırını değiştirir.
    public func put(_ pick: FoodPick) {
        if let meal { change(picks: meal.putting(pick)) }
    }

    public func remove(_ pick: FoodPick) {
        if let meal { change(picks: meal.picks.filter { $0.id != pick.id }) }
    }

    /// Etiket açıkken yalnız etiketi kapatır.
    public func closeMeal() {
        guard !busy else { return }
        message = nil
        if meal?.label != nil { meal?.label = nil } else { meal = nil }
    }

    /// `load` fotoğrafı küçültülmüş JPEG olarak verir; açılamazsa nil. Yeni fotoğraf öncekinin sonucunun yerine geçer.
    public func readPhoto(_ load: @MainActor () async -> Data?) async {
        guard meal != nil else { return }
        await submit {
            guard let jpeg = await load() else { throw DiaryError(tr("Fotoğraf açılamadı. Başka bir fotoğraf deneyin.")) }
            meal?.photo = jpeg
            meal?.picks.removeAll(where: \.seen)
            let result = try await ask { try await $0.readPhoto(jpeg) }
            guard let table = meal?.table else { return }
            meal?.picks += result.items.map { FoodPick($0, table, test: result.test) }
            if result.items.isEmpty { message = tr("Fotoğrafta yiyecek bulunamadı. Listeden seçebilirsiniz.") }
        }
    }

    public func openLabel() {
        guard !busy else { return }
        message = nil
        meal?.label = LabelEntry()
    }

    /// Kişi uyarıyı okuyup düzeltmeye başladı.
    public func clearMessage() {
        if !busy { message = nil }
    }

    public func change(label: LabelEntry) {
        guard !busy, meal?.label != nil, meal?.label != label else { return }
        message = nil
        meal?.label = label
    }

    /// `load` etiketi telefonda okur; açılamazsa nil. Önceki fotoğrafın sayısı yenisinin yanında kalmaz.
    public func readLabel(_ load: @MainActor () async -> LabelPhoto?) async {
        guard let name = meal?.label?.draft.name else { return }
        await submit {
            meal?.label?.draft = LabelDraft()
            meal?.label?.draft.name = name
            meal?.label?.reading = nil
            meal?.label?.strip = nil
            guard let photo = await load() else {
                throw DiaryError(tr("Fotoğraf okunamadı. Başka bir fotoğraf deneyin veya değerleri etikete bakıp yazın."))
            }
            let reading = BakimCore.readLabel(photo.words)
            meal?.label?.reading = reading
            meal?.label?.strip = photo.strip(reading)
            if let reading { meal?.label?.draft.fill(reading) }
            if reading?.carbs.any == nil {
                message = tr("Karbonhidrat sayısı okunamadı. Etikete bakıp yazın veya daha yakından, düz ve aydınlık bir fotoğraf çekin.")
            }
        }
    }

    /// Kişinin etiketle karşılaştırıp onayladığı besini tahmine katar; isterse besinlerine kaydeder.
    public func addLabel() async {
        guard let label = meal?.label else { return }
        await submit {
            let own = try label.draft.food()
            if label.keep { try await ask { try await $0.saveFood(id: label.id, own) } }
            guard let table = meal?.table else { return }
            let food = Food(id: label.id, own, margin: table.labelMargin ?? 0.2, own: label.keep)
            if label.keep { meal?.table.add(food) }
            meal?.picks.append(FoodPick(food))
            meal?.label = nil
        }
    }

    public func delete(food: Food) async {
        await submit {
            try await ask { try await $0.deleteFood(id: food.id) }
            meal?.table.foods.removeAll { $0.id == food.id }
        }
    }

    /// Tahmini forma yazar; kaydı kullanıcı ayrıca onaylar.
    public func useMeal() {
        guard !busy, let meal, let total = meal.total else { return }
        message = nil
        draft?.fill(meal, total)
        self.meal = nil
    }

    // MARK: Kaydetme

    /// Kaydedildiyse doğru döner.
    @discardableResult
    public func save() async -> Bool {
        guard let draft else { return false }
        return await submit {
            let entry = try draft.entry(now: now), today = turkeyDay(now)
            try await ask { try await $0.saveEntry(id: draft.id, entry) }
            self.draft = nil
            savedId = draft.id
            show(draft.date == today ? "today" : draft.date)
        }
    }

    /// Silindiyse doğru döner.
    @discardableResult
    public func delete() async -> Bool {
        guard let draft, draft.editing else { return false }
        return await submit {
            try await ask { try await $0.deleteEntry(id: draft.id) }
            self.draft = nil
            deleted = true
            retry()
        }
    }

    @discardableResult
    private func submit(_ work: () async throws -> Void) async -> Bool {
        guard !busy else { return false }
        busy = true
        message = nil
        defer { busy = false }
        do {
            try await work()
            return true
        } catch let error as InvalidEntry {
            message = error.message
        } catch let error as DiaryError {
            // Bağlanma formundaki yanlış şifre formu kapatmaz.
            if connecting || !handleSignedOut(error) { message = error.message }
        } catch {}
        return false
    }

    private func clearNotice() {
        savedId = nil
        deleted = false
    }

    /// Başarılıysa gün yeniden yüklenir; toplam yalnız arka uçta hesaplanır.
    public func setSeparate(_ id: String, _ choice: SeparateChoice) async -> Bool {
        do {
            try await ask { try await $0.setSeparate(id: id, otherId: choice.otherId, separate: choice.separate) }
        } catch {
            if let error = error as? DiaryError { _ = handleSignedOut(error) }
            return false
        }
        clearNotice()
        retry()
        return true
    }
}
