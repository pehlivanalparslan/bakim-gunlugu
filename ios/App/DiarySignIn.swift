import BakimCore
import SwiftUI

/// İlk bağlantıda adres, güvenlik kodu ve şifre; oturum kapandığında yalnız şifre ister.
struct DiarySignIn: View {
    let model: DayModel
    /// Bağlantı kurulup ekran kapanırken değişmez.
    var connecting = false
    /// Günlük dışındaki açık bir formun yerine gösteriliyorsa formu kapatır.
    var closeForm: (() -> Void)?
    @State private var address = ""
    @State private var code = ""
    @State private var password = ""
    @State private var keep = false
    @FocusState private var focus: Field?

    private enum Field { case address, code, password }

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
                    Text("Giriş").type(.title).accessibilityAddTraits(.isHeader).padding(.horizontal, 20).padding(.top, 20)
                }
                VStack(alignment: .leading, spacing: 18) {
                    if connecting { connection } else if let login = model.login { saved(login) }
                    InputField(label: "Günlüğün şifresi", focused: focus == .password) {
                        SecureField("Günlüğün şifresi", text: $password, prompt: Text(verbatim: ""))
                            .accessibilityLabel("Günlüğün şifresi")
                            .textContentType(.password)
                            .submitLabel(.go)
                            .onSubmit { if complete { submit() } }
                            .focused($focus, equals: .password)
                    }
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
            SubmitBar(title: model.busy ? "Bağlanılıyor…" : connecting ? "Bağlan" : "Giriş yap",
                      message: model.message, enabled: complete, action: submit)
        }
        .disabled(model.busy)
        .interactiveDismissDisabled(model.busy || model.draft != nil)
    }

    @ViewBuilder
    private func saved(_ login: DiaryLogin) -> some View {
        Text("Sunucu: \(login.address)").type(.secondary).foregroundStyle(Palette.textMuted)
        if model.draft != nil || closeForm != nil {
            Text("Yazdığınız kayıt henüz kaydedilmedi. Giriş yapınca form yeniden açılır.").type(.body)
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
                    .onSubmit { focus = .password }
                    .focused($focus, equals: .code)
            }
            Text("Kod, telefonun doğru bilgisayara bağlandığını kanıtlar. Uyuşmazsa şifreniz gönderilmez. Günlük bulut sunucusundaysa kodu boş bırakın.")
                .type(.secondary).foregroundStyle(Palette.textMuted)
        }
    }

    private var complete: Bool {
        !password.isEmpty && (!connecting || !address.isEmpty)
    }

    private func submit() {
        // Klavye kapanır; hata iletisi görünür kalır.
        focus = nil
        Task {
            if connecting {
                await model.connect(address: address, code: code, password: password, keep: keep)
            } else {
                await model.signIn(password: password, keep: keep)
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
