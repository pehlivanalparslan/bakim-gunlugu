import BakimCore
import CoreImage.CIFilterBuiltins
import SwiftUI

/// Birden çok günlüklü sunucuda, açık olan günlüğün kime ait olduğunu her sekmenin üstünde sürekli yazar. Formlarda SheetHeader yazar.
struct WhoseBar: View {
    let people: PeopleModel
    /// Ekrandaki değer bu günlükten gelmiyorsa uyarı.
    let note: String?
    @Environment(\.dynamicTypeSize) private var typeSize

    var body: some View {
        if let person = people.day.person, !people.day.signedOut {
            let layout = typeSize.isAccessibilitySize ? AnyLayout(VStackLayout(alignment: .leading, spacing: 0)) : AnyLayout(HStackLayout(spacing: 12))
            VStack(alignment: .leading, spacing: 0) {
                layout {
                    Text(tr("Günlük:") + " " + person).type(.section).foregroundStyle(Palette.text)
                        .frame(maxWidth: .infinity, alignment: .leading)
                    Button { Task { await people.show(.account) } } label: {
                        Text((people.day.account?.diaries.count ?? 0) > 1 ? tr("Günlük değiştir") : tr("Hesabım"))
                            .type(.bodyStrong).foregroundStyle(Palette.accent).tall(48).contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                }
                if let note { Text(note).type(.secondary).foregroundStyle(Palette.text).padding(.bottom, 10) }
            }
            .frame(maxWidth: 640)
            .padding(.horizontal, 20)
            .frame(maxWidth: .infinity)
            .background(Palette.accentSoft)
        }
    }
}

/// Davet, kurtarma kodu, günlük seçimi, hesap ve açık rıza ekranları. Sekmelerin yerine açılır.
struct PeoplePages: View {
    let model: PeopleModel

    private struct LookKey: Equatable { let link: InviteLink?; let account, free: Bool }

    var body: some View {
        ZStack {
            Palette.background.ignoresSafeArea()
            page
        }
        // Kapalı olan günlüğün adı davet sayfasında görünmesin.
        .environment(\.whose, nil)
        .task(id: LookKey(link: model.day.invitation, account: model.hasAccount, free: model.recoveryCode == nil)) {
            if model.recoveryCode == nil { await model.look() }
        }
        .onChange(of: model.message) {
            if let message = model.message { AccessibilityNotification.Announcement(message).post() }
        }
    }

    @ViewBuilder
    private var page: some View {
        if let code = model.recoveryCode { RecoveryPage(code: code, done: model.saved) }
        else if let link = model.day.invitation { InvitedPage(model: model, link: link) }
        else if model.page == .create { CreatePage(model: model) }
        else if model.page == .code { CodePage(model: model) }
        else if model.page == .account { AccountPage(model: model) }
        else if case .consent(let info) = model.day.state { ConsentPage(model: model, info: info).id(info.version + (model.day.person ?? "")) }
        else { ChoosePage(model: model) }
    }
}

/// Bu dosyadaki sayfaların ortak düzeni. `close` yoksa sayfa kapatılamaz.
private struct PeoplePage<Content: View>: View {
    let title: String
    var close: (() -> Void)?
    @ViewBuilder let content: Content

    var body: some View {
        Page {
            VStack(alignment: .leading, spacing: 18) {
                if let close { SheetHeader(title: title, closeLabel: tr("Vazgeç"), close: close) } else {
                    Text(title).type(.title).accessibilityAddTraits(.isHeader).padding(.horizontal, 20).padding(.top, 20)
                }
                VStack(alignment: .leading, spacing: 18) { content }.padding(.horizontal, 20)
            }
        }
        .scrollDismissesKeyboard(.interactively)
    }
}

/// Etiketli tek satır; şifre alanı gizlidir.
private struct TextLine: View {
    let label: String
    @Binding var text: String
    var limit = 200
    var secret = false
    /// Gizli alanın yazısı okunur gösterilir.
    var visible = false
    var words = false
    var keyboard = UIKeyboardType.default
    var content: UITextContentType?
    @FocusState private var focused: Bool

    var body: some View {
        InputField(label: label, focused: focused) {
            Group {
                let value = Binding { text } set: { text = String($0.prefix(limit)) }
                if secret && !visible { SecureField(label, text: value, prompt: Text(verbatim: "")) } else { TextField(label, text: value, prompt: Text(verbatim: "")) }
            }
            .accessibilityLabel(label)
            .keyboardType(keyboard)
            .textContentType(content)
            .textInputAutocapitalization(words ? .words : .never).autocorrectionDisabled()
            .submitLabel(.done)
            .focused($focused)
        }
    }
}

// MARK: Davet

private struct InvitedPage: View {
    let model: PeopleModel
    let link: InviteLink

    var body: some View {
        if let invited = model.invited {
            if model.hasAccount { accept(invited.info) } else { NewAccount(model: model, invited: invited, link: link) }
        } else {
            PeoplePage(title: tr("Davet"), close: model.drop) {
                muted(tr("Sunucu: {0}", link.address))
                if let refused = model.refused {
                    Notice { WarningText(refused) }
                    Button(tr("Yeniden dene")) { Task { await model.look() } }.buttonStyle(PrimaryButtonStyle())
                    Button(tr("Vazgeç")) { model.drop() }.buttonStyle(SecondaryButtonStyle())
                } else { ProgressView(tr("Davet açılıyor…")) }
            }
        }
    }

    /// Bu telefonda açık olan hesapla katılma.
    private func accept(_ info: InviteInfo) -> some View {
        let login = model.day.login?.name ?? ""
        return PeoplePage(title: tr("Davetlisiniz"), close: model.drop) {
            Text(info.text).type(.body)
            Text(info.newFamily ? tr("Bu davet yeni hesap içindir ve siz {0} hesabıyla giriş yaptınız. Kullanmak için önce çıkış yapın.", login)
                : tr("{0} hesabıyla katılacaksınız. Bu hesap sizin değilse önce çıkış yapın.", login)).type(.body)
            muted(tr("Sunucu: {0}", link.address))
            if let message = model.message { Notice { WarningText(message) } }
            if !info.newFamily { Button(tr("Katıl")) { Task { await model.join() } }.buttonStyle(PrimaryButtonStyle()) }
            Button(tr("Vazgeç")) { model.drop() }.buttonStyle(SecondaryButtonStyle())
        }
        .disabled(model.busy)
    }
}

private struct NewAccount: View {
    let model: PeopleModel
    let invited: PeopleModel.Invited
    let link: InviteLink
    /// Var olan hesapla girilecek.
    @State private var mine = false
    @State private var name: String
    @State private var login = ""
    @State private var password = ""
    @State private var visible = false
    @State private var keep = false
    @State private var read = false
    @State private var problem: String?

    init(model: PeopleModel, invited: PeopleModel.Invited, link: InviteLink) {
        self.model = model
        self.invited = invited
        self.link = link
        _name = State(initialValue: invited.info.name ?? "")
    }

    private var complete: Bool {
        !login.isEmpty && !password.isEmpty && (mine || !name.isEmpty && (invited.consent == nil || read))
    }

    var body: some View {
        PeoplePage(title: tr("Davetlisiniz"), close: model.drop) {
            Text(invited.info.text).type(.body)
            muted(tr("Davet {0} zamanına kadar geçerli.", formatDateTime(invited.info.validUntil)))
            muted(tr("Sunucu: {0}", link.address))
            if mine { Text(tr("Giriş yapın, sonra daveti kabul edin.")).type(.body) } else {
                TextLine(label: tr("Adınız"), text: $name, limit: 40, words: true, content: .name)
            }
            VStack(alignment: .leading, spacing: 6) {
                TextLine(label: tr("Kullanıcı adı"), text: $login, limit: 60, keyboard: .emailAddress, content: .username)
                if !mine { muted(tr("Girişte yazarsınız. Örneğin ayse.kaya; harf, rakam, nokta ve tire olabilir.")) }
            }
            TextLine(label: mine ? tr("Şifre") : tr("Yeni şifre (en az 12 karakter)"), text: $password, secret: true, visible: visible, content: .password)
            // iOS'un güçlü şifre önerisi, ikinci gizli alana geçilince ilkini silebiliyor; tekrar yerine yazılan gösterilir.
            Toggle(tr("Şifreyi göster"), isOn: $visible).type(.body)
            Toggle(tr("Şifreyi bu telefonda sakla"), isOn: $keep).type(.body)
            muted(tr("Saklarsanız telefonunuzun kilidini açabilen herkes günlüğü görebilir. Saklamazsanız 30 dakika kullanılmayınca yeniden sorulur."))
            if !mine, let consent = invited.consent {
                PrivacyCard(info: consent)
                Toggle(tr("Aydınlatma metnini okudum."), isOn: $read).type(.body)
            }
            if !invited.info.newFamily {
                Button(mine ? tr("Yeni hesap aç") : tr("Zaten hesabım var")) {
                    mine.toggle()
                    (password, visible, problem) = ("", false, nil)
                }
                .buttonStyle(SecondaryButtonStyle())
            }
        }
        .safeAreaInset(edge: .bottom, spacing: 0) {
            SubmitBar(title: model.busy ? tr("Bağlanılıyor…") : mine ? tr("Giriş yap") : tr("Hesap aç"), message: problem ?? model.message, enabled: complete, action: send)
        }
        .disabled(model.busy)
    }

    private func send() {
        problem = mine ? nil : password.count < 12 ? tr("Şifre en az 12 karakter olmalı.") : nil
        guard problem == nil else { return }
        Task {
            if mine { await model.signIn(login: login, password: password, keep: keep) }
            else { await model.signUp(name: name, login: login, password: password, keep: keep) }
        }
    }
}

private struct PrivacyCard: View {
    let info: ConsentInfo

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            Text(tr("Aydınlatma metni")).sectionTitle()
            Text(tr("Taslak metin. Hukukçu incelemedi.")).type(.bodyStrong)
            ForEach(Array(privacyLines(info).enumerated()), id: \.offset) { _, line in
                VStack(alignment: .leading, spacing: 1) {
                    if let title = line.title { Text(title).type(.bodyStrong) }
                    muted(line.text)
                }
                .accessibilityElement(children: .combine)
            }
        }
        .card()
    }
}

/// Kod yalnız bir kez gösterildiği için kişi kaydettiğini söylemeden geçilmez.
private struct RecoveryPage: View {
    let code: String
    let done: () -> Void

    var body: some View {
        PeoplePage(title: tr("Kurtarma kodunuzu saklayın")) {
            Text(tr("Şifrenizi unutursanız hesabınıza yalnız bu kodla dönersiniz. Bir daha gösterilmez. Şifre yöneticinize kaydedin veya kağıda yazın; kimseye vermeyin.")).type(.body)
            Text(code).type(.question).textSelection(.enabled).accessibilityIdentifier("kurtarma-kodu")
            Button(tr("Kaydettim, devam et"), action: done).buttonStyle(PrimaryButtonStyle())
        }
    }
}

// MARK: Hesap ve günlükler

private struct DiaryList: View {
    let diaries: [DiaryChoice]
    let opened: String?
    let open: (DiaryChoice) -> Void

    var body: some View {
        VStack(spacing: 0) {
            ForEach(diaries) { diary in
                Button { open(diary) } label: {
                    HStack(spacing: 12) {
                        VStack(alignment: .leading, spacing: 1) {
                            Text(diary.person).type(.section)
                            muted(diary.id == opened ? "\(diary.role) · \(tr("Açık"))" : diary.role)
                        }
                        .multilineTextAlignment(.leading)
                        .frame(maxWidth: .infinity, alignment: .leading)
                        Image(systemName: diary.id == opened ? "checkmark" : "chevron.right").font(.system(size: 13, weight: .semibold))
                            .foregroundStyle(Palette.textMuted).accessibilityHidden(true)
                    }
                    .padding(.vertical, 10)
                    .padding(.horizontal, 16)
                    .frame(minHeight: 60)
                    .contentShape(Rectangle())
                    .rowLine()
                }
                .buttonStyle(.plain)
                .accessibilityAddTraits(diary.id == opened ? .isSelected : [])
            }
        }
        .rowCard()
    }
}

/// Girişten sonra, günlük seçilmeden önce.
private struct ChoosePage: View {
    let model: PeopleModel

    var body: some View {
        if let account = model.day.account {
            let empty = account.diaries.isEmpty
            PeoplePage(title: empty ? tr("Merhaba {0}", account.name) : tr("Kimin günlüğünü açacaksınız?")) {
                if empty {
                    Text(account.mayCreate ? tr("Günlük, diyabeti olan bir kişinindir. Kendiniz için veya bakım verdiğiniz kişi için kurun; sonra bakım verenleri davet edersiniz.")
                        : tr("Şu anda erişebildiğiniz bir günlük yok. Günlüğün sahibinden yeni bir davet isteyin.")).type(.body)
                    if account.mayCreate { Button(tr("Yeni günlük kur")) { Task { await model.show(.create) } }.buttonStyle(PrimaryButtonStyle()) }
                } else { DiaryList(diaries: account.diaries, opened: nil, open: model.open) }
                Button(tr("Hesabım")) { Task { await model.show(.account) } }.buttonStyle(SecondaryButtonStyle())
            }
        }
    }
}

private struct AccountPage: View {
    let model: PeopleModel
    @Environment(\.openURL) private var openURL
    @State private var plans = false

    var body: some View {
        if let login = model.day.login {
            PeoplePage(title: tr("Hesabım"), close: { Task { await model.show(nil) } }) {
                muted(tr("{0} olarak girdiniz. Sunucu: {1}", login.name ?? "", login.address))
                if let message = model.message { Notice { WarningText(message) } }
                if let account = model.day.account, !account.diaries.isEmpty {
                    Text(tr("Günlükler")).sectionTitle()
                    DiaryList(diaries: account.diaries, opened: login.diary, open: model.open)
                }
                if let mine = model.day.plans.mine {
                    LinkCard(title: tr("Paketim"), note: mine.summary) { plans = true }
                        .sheet(isPresented: $plans) { PlanScreen(plans: model.day.plans) }
                }
                if model.day.account?.mayCreate == true {
                    Button(tr("Yeni günlük kur")) { Task { await model.show(.create) } }.buttonStyle(SecondaryButtonStyle())
                }
                Button(tr("Davet kodum var")) { Task { await model.show(.code) } }.buttonStyle(SecondaryButtonStyle())
                VStack(alignment: .leading, spacing: 8) {
                    Button(tr("Hesap işlemlerini web'de aç")) { if let url = URL(string: "https://\(login.address)/") { openURL(url) } }
                        .buttonStyle(SecondaryButtonStyle())
                    muted(tr("Şifre değiştirme, onayı geri alma, kayıtları indirme, günlüğü veya hesabı silme ve yeni aile davet etme web sayfasındadır."))
                }
                Button(tr("Çıkış yap")) { model.signOut() }.buttonStyle(SecondaryButtonStyle())
                DisconnectButton(model: model.day) { Task { await model.show(nil) } }
            }
        }
    }
}

private struct CreatePage: View {
    let model: PeopleModel
    @State private var person = ""

    var body: some View {
        PeoplePage(title: tr("Yeni günlük"), close: { Task { await model.show(nil) } }) {
            TextLine(label: tr("Günlük kimin için?"), text: $person, limit: 40, words: true)
            muted(tr("Örneğin Ece. Davet ettiğiniz kişiler ve kayıt ekranları bu adı gösterir."))
        }
        .safeAreaInset(edge: .bottom, spacing: 0) {
            SubmitBar(title: model.busy ? tr("Gönderiliyor…") : tr("Günlüğü kur"), message: model.message,
                      enabled: !person.trimmingCharacters(in: .whitespaces).isEmpty) { Task { await model.create(person) } }
        }
        .disabled(model.busy)
    }
}

private struct CodePage: View {
    let model: PeopleModel
    @State private var code = ""

    var body: some View {
        PeoplePage(title: tr("Davetle katıl"), close: { Task { await model.show(nil) } }) {
            Text(tr("Sizi davet eden kişinin gönderdiği kodu veya bağlantının tamamını yazın.")).type(.body)
            TextLine(label: tr("Davet kodu"), text: $code, limit: 500, keyboard: .asciiCapable)
        }
        .safeAreaInset(edge: .bottom, spacing: 0) {
            SubmitBar(title: tr("Devam"), message: nil, enabled: !code.trimmingCharacters(in: .whitespaces).isEmpty) {
                guard let login = model.day.login else { return }
                model.receive(InviteLink(code) ?? InviteLink(address: login.address, server: login.code, invite: code.trimmingCharacters(in: .whitespacesAndNewlines)))
            }
        }
    }
}

/// Onaydan önce hiçbir kayıt ekranı açılmaz; sunucu da kabul etmez. Onayı yalnız günlük sahibi verir.
private struct ConsentPage: View {
    let model: PeopleModel
    let info: ConsentInfo
    @State private var health = false
    @State private var abroad = false
    @State private var entitled = false

    var body: some View {
        let owner = model.day.me?.owner == true
        PeoplePage(title: tr("Aydınlatma ve açık rıza")) {
            if let person = model.day.person { Text(tr("Günlük:") + " " + person).type(.section) }
            PrivacyCard(info: info)
            if owner {
                Text(tr("Onaylamak zorunda değilsiniz; onaylamazsanız hiçbir sağlık kaydı alınmaz.")).type(.body)
                Toggle(tr("Sağlık verilerimin yukarıdaki amaçlarla saklanmasına ve işlenmesine açık rıza veriyorum."), isOn: $health).type(.body)
                Toggle(tr("Bu verilerin yukarıda yazan yerde, Türkiye dışında saklanmasına açık rıza veriyorum."), isOn: $abroad).type(.body)
                Toggle(tr("Kayıtlar bana veya velisi ya da vasisi olduğum kişiye ait."), isOn: $entitled).type(.body)
                if let message = model.message { Notice { WarningText(message) } }
                Button(tr("Onayla")) { Task { await model.consent(info.version) } }
                    .buttonStyle(PrimaryButtonStyle()).disabled(!health || !abroad || !entitled)
            } else { Text(tr("Günlük sahibi bu metni onaylayınca sizinle paylaşılan bölümler açılır.")).type(.body) }
            if model.day.person != nil { Button(tr("Hesabım")) { Task { await model.show(.account) } }.buttonStyle(SecondaryButtonStyle()) }
            else { Button(tr("Çıkış yap")) { model.signOut() }.buttonStyle(SecondaryButtonStyle()) }
        }
        .disabled(model.busy)
    }
}

// MARK: Davet gönderme

/// Davet bağlantısı: gönderme düğmesi ve kare kod.
struct InviteShare: View {
    let link: InviteLink

    var body: some View {
        if let url = URL(string: link.web) {
            ShareLink(item: url, subject: Text(tr("Bakım Günlüğü daveti"))) { Text(tr("Bağlantıyı gönder")) }.buttonStyle(PrimaryButtonStyle())
        }
        if let code = Self.qrCode(link.web) {
            // Koyu temada da beyaz zeminde siyahtır; kameralar tersini okuyamayabilir.
            Image(decorative: code, scale: 1).interpolation(.none).resizable().scaledToFit()
                .padding(20)
                .background(.white)
                .frame(maxWidth: 280)
                .frame(maxWidth: .infinity)
                .accessibilityElement()
                .accessibilityLabel(tr("Davet bağlantısının kare kodu"))
                .accessibilityAddTraits(.isImage)
        }
        muted(tr("Kişi yanınızdaysa telefonunun kamerasını kare koda tutması yeterlidir."))
    }

    private static func qrCode(_ text: String) -> CGImage? {
        let filter = CIFilter.qrCodeGenerator()
        filter.message = Data(text.utf8)
        filter.correctionLevel = "M"
        return filter.outputImage.flatMap { CIContext().createCGImage($0, from: $0.extent) }
    }
}
