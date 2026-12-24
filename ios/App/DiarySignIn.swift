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
    @FocusState private var focus: Field?

    private enum Field { case address, code, name, invite, password }

    init(model: DayModel, connecting: Bool = false, unsaved: Bool = true, closeForm: (() -> Void)? = nil) {
        self.model = model
        self.connecting = connecting
        self.closeForm = closeForm
        self.unsaved = unsaved
        _name = State(initialValue: model.login?.name ?? "")
    }

    var body: some View {
        Page {
            VStack(alignment: .leading, spacing: 18) {
                if connecting {
                    SheetHeader(title: "Kişisel günlüğe bağlan", closeLabel: "Vazgeç") { model.closeConnect() }
                } else if model.draft != nil {
                    SheetHeader(title: "Giriş", closeLabel: "Vazgeç") { model.closeDraft() }
                } else if let closeForm {
                    SheetHeader(title: "Giriş", closeLabel: "Vazgeç", close: closeForm)
                } else {
                    // Yazıyı büyütmek için önce giriş gerekmesin.
                    ViewThatFits(in: .horizontal) {
                        HStack { title; Spacer(minLength: 8); settingsButton }
                        VStack(alignment: .leading) { title; settingsButton }
                    }
                    .padding(.horizontal, 20).padding(.top, 20)
                    .sheet(isPresented: $settings) { SettingsSheet { settings = false } }
                }
                VStack(alignment: .leading, spacing: 18) {
                    if connecting { connection } else if let login = model.login { saved(login) }
                    if joining { invitation } else { account }
                    Button(joining ? "Hesabım var" : "Davet kodum var") {
                        joining.toggle()
                        (password, visible) = ("", false)
                    }
                    .buttonStyle(SecondaryButtonStyle())
                    Toggle("Şifreyi bu telefonda sakla", isOn: $keep).type(.body)
                    Text("Saklarsanız telefonunuzun kilidini açabilen herkes günlüğü görebilir. Saklamazsanız 30 dakika kullanılmayınca yeniden sorulur.")
                        .type(.secondary).foregroundStyle(Palette.textMuted)
                    if !connecting { DisconnectButton(model: model) }
                }
                .padding(.horizontal, 20)
            }
        }
        .scrollDismissesKeyboard(.interactively)
        .safeAreaInset(edge: .bottom, spacing: 0) {
            SubmitBar(title: model.busy ? "Bağlanılıyor…" : joining ? "Katıl" : connecting ? "Bağlan" : "Giriş yap",
                      message: model.message, enabled: complete, action: submit)
        }
        .disabled(model.busy)
        .interactiveDismissDisabled(model.busy || model.draft != nil)
    }

    private var title: some View { Text("Giriş").type(.title).accessibilityAddTraits(.isHeader) }
    private var settingsButton: some View { ToolButton(symbol: "slider.horizontal.3", title: tr("Ayarlar")) { settings = true } }

    @ViewBuilder
    private func saved(_ login: DiaryLogin) -> some View {
        Text("Sunucu: \(login.address)").type(.secondary).foregroundStyle(Palette.textMuted)
        if model.draft != nil || closeForm != nil && unsaved {
            Text("Yazdığınız kayıt henüz kaydedilmedi. Giriş yapınca form yeniden açılır.").type(.body)
        }
    }

    @ViewBuilder
    private var account: some View {
        VStack(alignment: .leading, spacing: 6) {
            InputField(label: "Adınız", focused: focus == .name) {
                TextField("Adınız", text: $name, prompt: Text(verbatim: ""))
                    .accessibilityLabel("Adınız")
                    .textContentType(.username)
                    .textInputAutocapitalization(.words).autocorrectionDisabled()
                    .submitLabel(.next)
                    .onSubmit { focus = .password }
                    .focused($focus, equals: .name)
            }
            Text("Günlük sahibiyseniz boş bırakabilirsiniz.").type(.secondary).foregroundStyle(Palette.textMuted)
        }
        secret("Günlüğün şifresi")
    }

    @ViewBuilder
    private var invitation: some View {
        Text("Günlük sahibinin size verdiği davet kodunu yazın ve kendi şifrenizi belirleyin. Şifrenizi günlük sahibi göremez.").type(.body)
        InputField(label: "Davet kodu", focused: focus == .invite) {
            TextField("Davet kodu", text: $invite, prompt: Text(verbatim: ""))
                .accessibilityLabel("Davet kodu")
                .keyboardType(.asciiCapable)
                .textInputAutocapitalization(.characters).autocorrectionDisabled()
                .submitLabel(.next)
                .onSubmit { focus = .password }
                .focused($focus, equals: .invite)
        }
        // iOS'un güçlü şifre önerisi, ikinci gizli alana geçilince ilkini silebiliyor; tekrar yerine yazılan gösterilir.
        secret("Yeni şifre (en az 12 karakter)")
        Toggle("Şifreyi göster", isOn: $visible).type(.body)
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
        Text("Günlük evdeki bilgisayarınızdaysa sunucuyu telefon bağlantısıyla başlatın; adresi ve güvenlik kodunu yazar. Telefon bilgisayarla aynı ağda olmalı. iPhone yerel ağ izni isterse izin verin.")
            .type(.body)
        InputField(label: "Adres", focused: focus == .address) {
            TextField("Adres", text: $address, prompt: Text(verbatim: "192.168.1.20:8443"))
                .accessibilityLabel("Adres")
                .keyboardType(.URL)
                .textInputAutocapitalization(.never).autocorrectionDisabled()
                .submitLabel(.next)
                .onSubmit { focus = .code }
                .focused($focus, equals: .address)
        }
        VStack(alignment: .leading, spacing: 6) {
            InputField(label: "Güvenlik kodu", focused: focus == .code) {
                TextField("Güvenlik kodu", text: $code, prompt: Text(verbatim: "ABCD-EFGH-JKLM-NP23"))
                    .accessibilityLabel("Güvenlik kodu")
                    .keyboardType(.asciiCapable)
                    .textInputAutocapitalization(.characters).autocorrectionDisabled()
                    .submitLabel(.next)
                    .onSubmit { focus = joining ? .invite : .name }
                    .focused($focus, equals: .code)
            }
            Text("Kod, telefonun doğru bilgisayara bağlandığını kanıtlar. Uyuşmazsa şifreniz gönderilmez. Günlük bulut sunucusundaysa kodu boş bırakın.")
                .type(.secondary).foregroundStyle(Palette.textMuted)
        }
    }

    private var complete: Bool {
        !password.isEmpty && (!joining || !invite.isEmpty) && (!connecting || !address.isEmpty)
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
    @State private var asking = false
    @State private var failed = false

    var body: some View {
        Button("Bağlantıyı kaldır") { asking = true }
            .buttonStyle(SecondaryButtonStyle())
            .confirmationDialog("Bağlantı kaldırılsın mı?", isPresented: $asking, titleVisibility: .visible) {
                Button("Kaldır", role: .destructive) {
                    do { try model.disconnect() } catch { failed = true }
                }
            } message: {
                Text("Adres, kod ve şifre bu telefondan silinir. Bilgisayardaki kayıtlar kalır.")
            }
            .alert("Bağlantı bilgisi silinemedi. Yeniden deneyin.", isPresented: $failed) {}
    }
}
