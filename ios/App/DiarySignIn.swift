import BakimCore
import SwiftUI

/// İlk bağlantıda adres, güvenlik kodu, ad ve şifre; oturum kapandığında yalnız ad ve şifre ister. Davet edilen kişi
/// davet koduyla katılıp kendi şifresini belirler.
struct DiarySignIn: View {
    let model: DayModel
    /// Bağlantı kurulup ekran kapanırken değişmez.
    var connecting = false
    /// Günlük dışındaki açık bir formun yerine gösteriliyorsa formu kapatır.
    var closeForm: (() -> Void)?
    /// Kapanacak ekranda gönderilmemiş yazı var.
    var unsaved = true
    @State private var address = ""
    @State private var code = ""
    @State private var name: String
    @State private var password = ""
    @State private var joining = false
    @State private var invite = ""
    @State private var visible = false
    @State private var keep = false
    @State private var settings = false
    @State private var emergency = false
    @State private var starting = false
    /// Adresi ve kodları davet bağlantısı doldurdu.
    @State private var filled = false
    @State private var helping = false
    @FocusState private var focus: Field?

    private enum Field { case address, code, name, invite, password }

    init(model: DayModel, connecting: Bool = false, unsaved: Bool = true, closeForm: (() -> Void)? = nil) {
        self.model = model
        self.connecting = connecting
        self.closeForm = closeForm
        self.unsaved = unsaved
        _name = State(initialValue: model.login?.name ?? "")
        // Davet bağlantısı adresi ve kodları doldurur; kişi yalnız şifresini belirler.
        guard connecting else { return }
        guard let link = model.invitation else {
            _starting = State(initialValue: true)
            return
        }
        _filled = State(initialValue: true)
        _address = State(initialValue: link.address)
        _code = State(initialValue: link.server)
        _invite = State(initialValue: link.invite)
        _joining = State(initialValue: true)
    }

    var body: some View {
        if starting { ConnectStart(model: model) { starting = false } } else { form }
    }

    private var form: some View {
        Page {
            VStack(alignment: .leading, spacing: 18) {
                if connecting {
                    SheetHeader(title: tr("Kişisel günlüğe bağlan"), closeLabel: tr("Vazgeç")) { model.closeConnect() }
                } else if model.draft != nil {
                    SheetHeader(title: tr("Giriş"), closeLabel: tr("Vazgeç")) { model.closeDraft() }
                } else if let closeForm {
                    SheetHeader(title: tr("Giriş"), closeLabel: tr("Vazgeç"), close: closeForm)
                } else {
                    // Yazıyı büyütmek için önce giriş gerekmesin.
                    ViewThatFits(in: .horizontal) {
                        HStack { title; Spacer(minLength: 8); emergencyButton; settingsButton }
                        VStack(alignment: .leading) { title; HStack { emergencyButton; settingsButton } }
                        VStack(alignment: .leading) { title; emergencyButton; settingsButton }
                    }
                    .padding(.horizontal, 20).padding(.top, 20)
                    .sheet(isPresented: $settings) { SettingsSheet(day: model, openDiary: { settings = false }) { settings = false } }
                    .background { Color.clear.sheet(isPresented: $emergency) { HelpSheet(day: nil) { emergency = false } } }
                }
                VStack(alignment: .leading, spacing: 18) {
                    if filled {
                        Text(tr("Sunucu: {0}", address)).type(.secondary).foregroundStyle(Palette.textMuted)
                        Text(tr("Davetiniz hazır. Kendi şifrenizi belirleyin; günlük sahibi göremez.")).type(.body)
                    } else if connecting { connection } else if let login = model.login { saved(login) }
                    if joining { invitation } else { account }
                    if filled {
                        Button(tr("Adresi ve kodları düzelt")) { filled = false }.buttonStyle(SecondaryButtonStyle())
                    } else {
                        Button(joining ? tr("Hesabım var") : tr("Davet kodum var")) {
                            joining.toggle()
                            (password, visible) = ("", false)
                        }
                        .buttonStyle(SecondaryButtonStyle())
                    }
                    Toggle(tr("Şifreyi bu telefonda sakla"), isOn: $keep).type(.body)
                    Text(tr("Saklarsanız telefonunuzun kilidini açabilen herkes günlüğü görebilir. Saklamazsanız 30 dakika kullanılmayınca yeniden sorulur."))
                        .type(.secondary).foregroundStyle(Palette.textMuted)
                    if !connecting { DisconnectButton(model: model) }
                }
                .padding(.horizontal, 20)
            }
        }
        .scrollDismissesKeyboard(.interactively)
        .safeAreaInset(edge: .bottom, spacing: 0) {
            SubmitBar(title: model.busy ? tr("Bağlanılıyor…") : joining ? tr("Katıl") : connecting ? tr("Bağlan") : tr("Giriş yap"),
                      message: model.message, enabled: complete, action: submit)
        }
        .disabled(model.busy)
        .interactiveDismissDisabled(model.busy || model.draft != nil)
    }

    private var title: some View { Text(tr("Giriş")).type(.title).accessibilityAddTraits(.isHeader) }
    private var emergencyButton: some View { ToolButton(symbol: "phone", title: tr("Acil yardım")) { emergency = true } }
    private var settingsButton: some View { ToolButton(symbol: "slider.horizontal.3", title: tr("Ayarlar")) { settings = true } }

    @ViewBuilder
    private func saved(_ login: DiaryLogin) -> some View {
        Text(tr("Sunucu: {0}", login.address)).type(.secondary).foregroundStyle(Palette.textMuted)
        if model.draft != nil || closeForm != nil && unsaved {
            Text(tr("Yazdığınız kayıt henüz kaydedilmedi. Giriş yapınca form yeniden açılır.")).type(.body)
        }
    }

    @ViewBuilder
    private var account: some View {
        VStack(alignment: .leading, spacing: 6) {
            InputField(label: tr("Adınız"), focused: focus == .name) {
                TextField(tr("Adınız"), text: $name, prompt: Text(verbatim: ""))
                    .accessibilityLabel(tr("Adınız"))
                    .textContentType(.username)
                    .textInputAutocapitalization(.words).autocorrectionDisabled()
                    .submitLabel(.next)
                    .onSubmit { focus = .password }
                    .focused($focus, equals: .name)
            }
            Text(tr("Kendi sunucunuzdaki günlüğün sahibiyseniz boş bırakabilirsiniz. Hesabınızı davetle açtıysanız kullanıcı adınızı yazın.")).type(.secondary).foregroundStyle(Palette.textMuted)
        }
        secret(tr("Günlüğün şifresi"))
    }

    @ViewBuilder
    private var invitation: some View {
        if !filled {
            Text(tr("Günlük sahibinin size verdiği davet kodunu veya bağlantının tamamını yazın ve kendi şifrenizi belirleyin. Şifrenizi günlük sahibi göremez.")).type(.body)
            InputField(label: tr("Davet kodu"), focused: focus == .invite) {
                TextField(tr("Davet kodu"), text: $invite, prompt: Text(verbatim: ""))
                    .accessibilityLabel(tr("Davet kodu"))
                    .keyboardType(.asciiCapable)
                    .textInputAutocapitalization(.characters).autocorrectionDisabled()
                    .submitLabel(.next)
                    .onSubmit { focus = .password }
                    .focused($focus, equals: .invite)
            }
        }
        // iOS'un güçlü şifre önerisi, ikinci gizli alana geçilince ilkini silebiliyor; tekrar yerine yazılan gösterilir.
        secret(tr("Yeni şifre (en az 12 karakter)"))
        Toggle(tr("Şifreyi göster"), isOn: $visible).type(.body)
    }

    private func secret(_ label: String) -> some View {
        InputField(label: label, focused: focus == .password) {
            Group {
                if visible {
                    TextField(label, text: $password, prompt: Text(verbatim: "")).textInputAutocapitalization(.never).autocorrectionDisabled()
                } else {
                    SecureField(label, text: $password, prompt: Text(verbatim: ""))
                }
            }
            .accessibilityLabel(label)
            .textContentType(.password)
            .submitLabel(.go)
            .onSubmit { if complete { submit() } }
            .focused($focus, equals: .password)
        }
    }

    @ViewBuilder
    private var connection: some View {
        Text(tr("Günlük size ait değilse adresi, güvenlik kodunu ve davet kodunu günlük sahibinden isteyin.")).type(.body)
        DisclosureGroup(tr("Adresi ve kodu nereden bulurum?"), isExpanded: $helping) {
            VStack(alignment: .leading, spacing: 8) {
                Text(tr("Günlük kendi bilgisayarınızdaysa:"))
                Text(tr("1. Bilgisayarda günlüğü tarayıcıdan açıp şifresini belirleyin."))
                Text(tr("2. Sunucuyu telefon bağlantısıyla başlatın; adresi ve güvenlik kodunu ekrana yazar."))
                Text(tr("3. Telefonu bilgisayarla aynı ağa bağlayın. Telefon yerel ağ izni isterse izin verin."))
            }
            .type(.secondary).foregroundStyle(Palette.textMuted)
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(.top, 8)
        }
        .type(.bodyStrong).tint(Palette.accent)
        InputField(label: tr("Adres"), focused: focus == .address) {
            TextField(tr("Adres"), text: $address, prompt: Text(verbatim: "192.168.1.20:8443"))
                .accessibilityLabel(tr("Adres"))
                .keyboardType(.URL)
                .textInputAutocapitalization(.never).autocorrectionDisabled()
                .submitLabel(.next)
                .onSubmit { focus = .code }
                .focused($focus, equals: .address)
        }
        VStack(alignment: .leading, spacing: 6) {
            InputField(label: tr("Güvenlik kodu"), focused: focus == .code) {
                TextField(tr("Güvenlik kodu"), text: $code, prompt: Text(verbatim: "ABCD-EFGH-JKLM-NP23"))
                    .accessibilityLabel(tr("Güvenlik kodu"))
                    .keyboardType(.asciiCapable)
                    .textInputAutocapitalization(.characters).autocorrectionDisabled()
                    .submitLabel(.next)
                    .onSubmit { focus = joining ? .invite : .name }
                    .focused($focus, equals: .code)
            }
            Text(tr("Kod, telefonun doğru bilgisayara bağlandığını kanıtlar. Uyuşmazsa şifreniz gönderilmez. Günlük bulut sunucusundaysa kodu boş bırakın."))
                .type(.secondary).foregroundStyle(Palette.textMuted)
        }
    }

    private var complete: Bool {
        !password.isEmpty && (!joining || !invite.isEmpty) && (!connecting || !address.isEmpty || joining && InviteLink(invite) != nil)
    }

    private func submit() {
        // Klavye kapanır; hata iletisi görünür kalır.
        focus = nil
        let invite = joining ? self.invite.trimmingCharacters(in: .whitespacesAndNewlines) : nil
        Task {
            if connecting {
                await model.connect(address: address, code: code, name: name, password: password, keep: keep, invite: invite)
            } else {
                await model.signIn(name: name, password: password, keep: keep, invite: invite)
            }
        }
    }
}

struct DisconnectButton: View {
    let model: DayModel
    var done: () -> Void = {}
    @State private var asking = false
    @State private var failed = false

    var body: some View {
        Button(tr("Bağlantıyı kaldır")) { asking = true }
            .buttonStyle(SecondaryButtonStyle())
            .confirmationDialog(tr("Bağlantı kaldırılsın mı?"), isPresented: $asking, titleVisibility: .visible) {
                Button(tr("Kaldır"), role: .destructive) {
                    do {
                        try model.disconnect()
                        done()
                    } catch { failed = true }
                }
            } message: {
                Text(tr("Adres, kod ve şifre bu telefondan silinir. Bilgisayardaki kayıtlar kalır."))
            }
            .alert(tr("Bağlantı bilgisi silinemedi. Yeniden deneyin."), isPresented: $failed) {}
    }
}
