import BakimCore
import SwiftUI

/// Kaynak seçimi, giriş ve bağlantıyı kesme.
struct SourceSignIn: View {
    let model: LiveModel
    @Environment(\.dismiss) private var dismiss
    @State private var vendor = Vendor.dexcom
    @State private var username = ""
    @State private var region = DexcomRegion.outsideUS
    @State private var site = ""
    @State private var secret = ""
    /// Libre hesabı birden çok kişiyi takip ediyorsa seçim için gösterilir.
    @State private var people: [LibreLogin] = []
    @State private var busy = false
    @State private var message: String?
    @FocusState private var focus: Field?
    @State private var confirmSignOut = false
    @State private var signOutFailed = false

    private enum Field { case account, secret }

    var body: some View {
        ScrollViewReader { proxy in
            Page {
                VStack(alignment: .leading, spacing: 18) {
                    SheetHeader(title: "Kaynağa bağlan", closeLabel: "Vazgeç") { dismiss() }
                    VStack(alignment: .leading, spacing: 18) {
                        Text("Şeker değeri hangi sistemden gelsin?").type(TypeStyle(size: 17))
                        vendors
                        fields
                        Text(vendor.loginNote).type(.secondary).foregroundStyle(Palette.textMuted)
                        if !people.isEmpty { peopleList.id("kisiler") }
                        HStack(alignment: .firstTextBaseline, spacing: 10) {
                            Image(systemName: "lock").accessibilityHidden(true)
                            Text("Giriş bilgisi yalnız bu telefonun anahtar zincirinde saklanır ve yalnız seçtiğiniz kaynağa gönderilir.")
                        }
                        .type(.secondary).foregroundStyle(Palette.textMuted)
                        if let login = model.login { current(login) }
                    }
                    .padding(.horizontal, 20)
                }
            }
            .scrollDismissesKeyboard(.interactively)
            .onChange(of: people.isEmpty) {
                if !people.isEmpty { withAnimation { proxy.scrollTo("kisiler", anchor: .center) } }
            }
        }
        .safeAreaInset(edge: .bottom, spacing: 0) { connectBar }
        .disabled(busy)
        .interactiveDismissDisabled(busy)
        .onChange(of: vendor) {
            // Bir kaynağın şifresi yanlışlıkla ötekine gönderilmesin.
            secret = ""
            message = nil
        }
        // Liste, girilen hesaba aittir; bilgi değişince geçersizdir.
        .onChange(of: [vendor.rawValue, username, secret]) { people = [] }
        .onAppear { if let current = model.login { vendor = current.vendor } }
    }

    private var vendors: some View {
        VStack(spacing: 0) {
            ForEach(Vendor.allCases, id: \.self) { option in
                let on = option == vendor
                Button { vendor = option } label: {
                    HStack(spacing: 14) {
                        Image(systemName: on ? "checkmark.circle.fill" : "circle")
                            .font(.system(size: 24)).foregroundStyle(on ? Palette.accent : Palette.textMuted)
                        VStack(alignment: .leading) {
                            Text(option.title).type(.bodyStrong)
                            Text(option.via).type(.secondary).foregroundStyle(Palette.textMuted)
                        }
                        Spacer(minLength: 0)
                    }
                    .padding(.vertical, 12)
                    .padding(.horizontal, 16)
                    .frame(minHeight: 72)
                    .background(on ? Palette.accentSoft : Palette.surface)
                    .contentShape(Rectangle())
                    .rowLine()
                }
                .buttonStyle(.plain)
                .accessibilityLabel("\(option.title), \(option.via)")
                .accessibilityAddTraits(on ? .isSelected : [])
            }
        }
        .rowCard()
    }

    /// Düğme klavyenin üstünde de görünür kalır.
    private var connectBar: some View {
        VStack(spacing: 12) {
            if let message { Notice { WarningText(message) } }
            Button(busy ? "Bağlanılıyor…" : "Bağlan") { signIn() }
                .buttonStyle(PrimaryButtonStyle())
                .disabled(!complete)
        }
        .frame(maxWidth: 600)
        .padding(.horizontal, 20)
        .padding(.vertical, 12)
        .frame(maxWidth: .infinity)
        .background(Palette.background)
    }

    private var peopleList: some View {
        VStack(alignment: .leading, spacing: 10) {
            Text("Kimin değeri gösterilsin?").sectionTitle()
            VStack(spacing: 0) {
                ForEach(people) { person in
                    Button { connect { .libre(person) } } label: {
                        HStack {
                            Text(person.person).type(.bodyStrong)
                            Spacer()
                            Image(systemName: "chevron.right").foregroundStyle(Palette.textMuted).accessibilityHidden(true)
                        }
                        .padding(.horizontal, 16)
                        .frame(minHeight: 56)
                        .contentShape(Rectangle())
                        .rowLine()
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel(person.person)
                }
            }
            .rowCard()
        }
    }

    /// Şu an bağlı olan kaynak ve bağlantıyı kesme.
    private func current(_ login: SourceLogin) -> some View {
        VStack(alignment: .leading, spacing: 12) {
            Text("Şu anki bağlantı").sectionTitle()
            Text([login.vendor.title, login.account].joined(separator: " · ")).type(.body).foregroundStyle(Palette.textMuted)
            Button("Bağlantıyı kes") { confirmSignOut = true }
                .buttonStyle(SecondaryButtonStyle())
                .confirmationDialog("Bağlantı kesilsin mi?", isPresented: $confirmSignOut, titleVisibility: .visible) {
                    Button("Kes ve girişi sil", role: .destructive) {
                        do {
                            try model.signOut()
                            dismiss()
                        } catch { signOutFailed = true }
                    }
                }
                .alert("Giriş bilgisi silinemedi. Yeniden deneyin.", isPresented: $signOutFailed) {}
        }
        .padding(.top, 10)
    }

    @ViewBuilder
    private var fields: some View {
        switch vendor {
        case .dexcom:
            accountField("E-posta veya kullanıcı adı")
            secretField("Dexcom şifresi").textContentType(.password)
            VStack(alignment: .leading, spacing: 6) {
                Text("Bölge").type(TypeStyle(size: 15, weight: .semibold))
                Segments(label: "Bölge", options: DexcomRegion.allCases.map { ($0, $0.title) }, selection: $region)
            }
        case .libre:
            accountField("LibreLinkUp e-postası")
            secretField("LibreLinkUp şifresi").textContentType(.password)
        case .nightscout:
            InputField(label: "Site adresi (https://…)", focused: focus == .account) {
                TextField("Site adresi (https://…)", text: $site, prompt: Text(verbatim: "https://"))
                    .accessibilityLabel("Site adresi (https://…)")
                    .textContentType(.URL).keyboardType(.URL)
                    .textInputAutocapitalization(.never).autocorrectionDisabled()
                    .focused($focus, equals: .account)
            }
            secretField("Erişim anahtarı (gerekiyorsa)")
        }
    }

    private func accountField(_ label: String) -> some View {
        InputField(label: label, focused: focus == .account) {
            TextField(label, text: $username, prompt: Text(verbatim: "ornek@eposta.com"))
                .accessibilityLabel(label)
                .textContentType(.username).keyboardType(.emailAddress)
                .textInputAutocapitalization(.never).autocorrectionDisabled()
                .submitLabel(.next)
                .onSubmit { focus = .secret }
                .focused($focus, equals: .account)
        }
    }

    private func secretField(_ label: String) -> some View {
        InputField(label: label, focused: focus == .secret) {
            SecureField(label, text: $secret, prompt: Text(verbatim: ""))
                .accessibilityLabel(label)
                .submitLabel(.go)
                .onSubmit { if complete { signIn() } }
                .focused($focus, equals: .secret)
        }
    }

    private var complete: Bool {
        switch vendor {
        case .dexcom, .libre: !username.isEmpty && !secret.isEmpty
        case .nightscout: !site.isEmpty
        }
    }

    private func signIn() {
        // Klavye kapanır; hata iletisi görünür kalır.
        focus = nil
        let account = username.trimmingCharacters(in: .whitespacesAndNewlines)
        switch vendor {
        case .dexcom:
            connect { .dexcom(DexcomCredentials(username: account, password: secret, region: region)) }
        case .libre:
            connect {
                let found = try await LiveModel.librePeople(email: account, password: secret)
                if found.count == 1 { return .libre(found[0]) }
                people = found
                return nil
            }
        case .nightscout:
            guard let login = NightscoutLogin(site: site, token: secret) else {
                message = "Site adresi geçerli değil. Adres https:// ile başlamalı."
                return
            }
            connect { .nightscout(login) }
        }
    }

    /// `login` nil dönerse kişinin önce bir seçim yapması gerekir.
    private func connect(_ login: @escaping @MainActor () async throws -> SourceLogin?) {
        busy = true
        message = nil
        Task {
            defer { busy = false }
            do {
                guard let login = try await login() else { return }
                try await model.signIn(login)
                dismiss()
            } catch let error as SourceError {
                message = error.text(vendor)
            } catch {
                message = "Giriş bu telefona kaydedilemedi. Yeniden deneyin."
            }
        }
    }
}

/// Etiketi her zaman görünen giriş alanı.
private struct InputField<Field: View>: View {
    let label: String
    let focused: Bool
    @ViewBuilder let field: Field

    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            Text(label).type(TypeStyle(size: 15, weight: .semibold)).accessibilityHidden(true)
            field
                .type(TypeStyle(size: 17))
                .padding(.horizontal, 14)
                .frame(minHeight: 52)
                .background(Palette.surface, in: RoundedRectangle(cornerRadius: 14, style: .continuous))
                .overlay {
                    RoundedRectangle(cornerRadius: 14, style: .continuous)
                        .strokeBorder(focused ? Palette.accent : Palette.textMuted, lineWidth: focused ? 2 : 1)
                        .allowsHitTesting(false)
                }
        }
    }
}
