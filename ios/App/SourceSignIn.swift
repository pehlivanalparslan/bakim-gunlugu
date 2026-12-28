import BakimCore
import SwiftUI

/// Sensör veya pompa için kaynak seçimi, giriş, deneme ve bağlantıyı kesme. Bağlıyken aynı ekran, dolu alanlarla düzenleme için açılır.
struct SourceSignIn: View {
    let model: any SourceConnection
    @Environment(\.dismiss) private var dismiss
    @Environment(\.dynamicTypeSize) private var size
    @State private var draft: SourceDraft
    /// Yeni bağlantıda önce kaynak seçilir.
    @State private var choosing: Bool
    /// Takip hesabı birden çok kişiyi takip ediyorsa seçim için gösterilir.
    @State private var people: [SourceLogin] = []
    @State private var busy: Work?
    @State private var result: String?
    @State private var message: String?
    @FocusState private var focus: Field?
    @State private var confirmSignOut = false
    @State private var signOutFailed = false

    private enum Field { case name, account, secret }
    private enum Work { case testing, saving }

    /// `first`: cihaz listesinde seçilen yolun kaynağı; verilirse kaynak ayrıca sorulmaz.
    init(model: any SourceConnection, first: Vendor? = nil) {
        self.model = model
        var draft = SourceDraft(saved: model.login, name: model.name, rejected: model.error?.needsSignIn == true)
        if let first { draft.choose(first) }
        _draft = State(initialValue: draft)
        _choosing = State(initialValue: model.login == nil && first == nil)
    }

    private var vendor: Vendor { draft.vendor }
    private var vendors: [Vendor] { model.forPump ? Vendor.allCases.filter(\.givesInsulin) : Vendor.allCases }

    var body: some View {
        Group { if choosing { chooser } else { form } }
            .disabled(busy != nil)
            .interactiveDismissDisabled(busy != nil)
            // Sonuç, hata ve kişi listesi girilen bilgiye aittir; bilgi değişince geçersizdir. Ad bunları etkilemez.
            .onChange(of: [vendor.rawValue, draft.account, draft.secret, draft.region.rawValue]) {
                people = []
                result = nil
                message = nil
            }
    }

    private var chooser: some View {
        Page {
            VStack(alignment: .leading, spacing: 18) {
                SheetHeader(title: model.forPump ? tr("Pompayı bağlayın") : tr("Kaynak seçin"), closeLabel: tr("Vazgeç")) { if model.login == nil { dismiss() } else { choosing = false } }
                VStack(alignment: .leading, spacing: 18) {
                    Text(model.forPump ? tr("Pompa kayıtları hangi sistemden gelsin?") : tr("Şeker değeri hangi sistemden gelsin?")).type(TypeStyle(size: 17))
                    VStack(spacing: 0) {
                        ForEach(vendors, id: \.self) { option in
                            vendorRow(option, on: model.login != nil && option == vendor)
                        }
                    }
                    .rowCard()
                }
                .padding(.horizontal, 20)
            }
        }
    }

    private func vendorRow(_ option: Vendor, on: Bool) -> some View {
        Button {
            draft.choose(option)
            choosing = false
        } label: {
            HStack(spacing: 14) {
                VStack(alignment: .leading) {
                    Text(option.title).type(.bodyStrong)
                    Text(option.via).type(.secondary).foregroundStyle(Palette.textMuted)
                }
                Spacer(minLength: 0)
                Image(systemName: on ? "checkmark" : "chevron.right")
                    .font(.system(size: on ? 18 : 14, weight: .semibold)).foregroundStyle(on ? Palette.accent : Palette.textMuted)
            }
            .padding(.vertical, 12)
            .padding(.horizontal, 16)
            .frame(minHeight: 72)
            .contentShape(Rectangle())
            .rowLine()
        }
        .buttonStyle(.plain)
        .accessibilityLabel("\(option.title), \(option.via)")
        .accessibilityAddTraits(on ? .isSelected : [])
    }

    private var form: some View {
        ScrollViewReader { proxy in
            Page {
                VStack(alignment: .leading, spacing: 18) {
                    SheetHeader(title: vendor.title, closeLabel: tr("Vazgeç")) { dismiss() }
                    VStack(alignment: .leading, spacing: 22) {
                        Text(vendor.intro).type(TypeStyle(size: 17)).foregroundStyle(Palette.textMuted)
                        section(note: model.login == nil ? nil : changeNote) {
                            sourceRow
                        }
                        let warnings = vendor.warnings(forPump: model.forPump)
                        if !warnings.isEmpty { Notice { WarningText(warnings.joined(separator: "\n\n")) } }
                        section(note: vendor.loginNote) { fields }.id("alanlar")
                        if !people.isEmpty { peopleList.id("kisiler") }
                        HStack(alignment: .firstTextBaseline, spacing: 10) {
                            Image(systemName: "lock").accessibilityHidden(true)
                            Text(storageNote)
                        }
                        .type(.secondary).foregroundStyle(Palette.textMuted)
                        tester
                        if let login = model.login { current(login) }
                    }
                    .padding(.horizontal, 20)
                }
            }
            .scrollDismissesKeyboard(.interactively)
            // Küçük telefonda klavye açılınca şifre satırı alttaki düğmenin arkasında kalır; alanlar yukarı alınır.
            // Çok büyük yazıda alanların hepsi sığmaz, yalnız yazılan alanın görünmesi yeter; onu iOS yapar.
            .onReceive(NotificationCenter.default.publisher(for: UIResponder.keyboardDidShowNotification)) { _ in
                guard focus != nil, !size.isAccessibilitySize else { return }
                withAnimation { proxy.scrollTo("alanlar", anchor: .top) }
            }
            .onChange(of: people.isEmpty) {
                if !people.isEmpty { withAnimation { proxy.scrollTo("kisiler", anchor: .center) } }
            }
        }
        .safeAreaInset(edge: .bottom, spacing: 0) {
            SubmitBar(title: busy == .saving ? tr("Bağlanılıyor…") : model.login == nil ? tr("Bağlan") : tr("Kaydet"),
                      message: message, enabled: draft.complete, action: save)
        }
    }

    private var changeNote: String {
        model.forPump ? tr("Başka bir pompaya geçtiyseniz buradan değiştirin. Günlükteki kayıtlarınız silinmez; dozları günlüğe kaydetmeyi yeni bağlantıda yeniden açın.")
            : tr("Başka bir sensöre geçtiyseniz buradan değiştirin. Günlükteki kayıtlarınız silinmez; ölçümleri günlüğe kaydetmeyi yeni kaynakta yeniden açın.")
    }

    private var sourceLabel: String { model.forPump ? tr("Pompa / hesap") : tr("Sensör / hesap") }

    private func section(note: String?, @ViewBuilder rows: () -> some View) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            VStack(spacing: 0, content: rows).rowCard()
            if let note { Text(note).type(.secondary).foregroundStyle(Palette.textMuted).padding(.horizontal, 4) }
        }
    }

    private var sourceRow: some View {
        Button { choosing = true } label: {
            FormRow(label: sourceLabel) { chosen(vendor.title, "chevron.right") }
        }
        .buttonStyle(.plain)
        .accessibilityLabel("\(sourceLabel), \(vendor.title)")
    }

    private func chosen(_ title: String, _ symbol: String) -> some View {
        HStack(spacing: 8) {
            Text(title).multilineTextAlignment(.trailing)
            Image(systemName: symbol).font(.system(size: 13, weight: .semibold))
        }
        .foregroundStyle(Palette.textMuted)
        .frame(maxWidth: .infinity, alignment: .trailing)
    }

    @ViewBuilder
    private var fields: some View {
        FormRow(label: tr("İsim"), onTap: { focus = .name }) {
            TextField(tr("İsim"), text: $draft.name, prompt: Text(vendor.asksPerson ? tr("servisten gelsin") : tr("isteğe bağlı")))
                .accessibilityLabel(tr("İsim"))
                .textInputAutocapitalization(.words).autocorrectionDisabled()
                .submitLabel(.next)
                .onSubmit { focus = .account }
                .focused($focus, equals: .name)
        }
        switch vendor {
        case .health: EmptyView()
        case .dexcom:
            accountRow(tr("Kullanıcı adı"), spoken: tr("E-posta veya kullanıcı adı"))
            secretRow(tr("Şifre"), spoken: tr("Dexcom şifresi"))
            regionRow
        case .libre, .eversense, .medtrum, .twiist, .tandem, .glooko:
            accountRow(tr("E-posta"), spoken: tr("{0} e-postası", vendor.app))
            secretRow(tr("Şifre"), spoken: tr("{0} şifresi", vendor.app))
            if !vendor.regions.isEmpty { regionRow }
        case .nightscout:
            FormRow(label: tr("Site adresi"), onTap: { focus = .account }) {
                TextField(tr("Site adresi (https://…)"), text: $draft.account, prompt: Text(verbatim: "https://"))
                    .accessibilityLabel(tr("Site adresi (https://…)"))
                    .textContentType(.URL).keyboardType(.URL)
                    .textInputAutocapitalization(.never).autocorrectionDisabled()
                    .focused($focus, equals: .account)
            }
            secretRow(tr("Erişim anahtarı"), spoken: tr("Erişim anahtarı (gerekiyorsa)"), hint: tr("gerekiyorsa"))
        }
    }

    private var regionRow: some View {
        Menu {
            Picker(tr("Bölge"), selection: $draft.region) {
                ForEach(vendor.regions, id: \.self) { Text($0.title).tag($0) }
            }
        } label: {
            FormRow(label: tr("Bölge")) { chosen(draft.region.title, "chevron.up.chevron.down") }
        }
        .buttonStyle(.plain)
        .accessibilityLabel(tr("Bölge"))
        .accessibilityValue(draft.region.title)
    }

    private func accountRow(_ label: String, spoken: String) -> some View {
        FormRow(label: label, onTap: { focus = .account }) {
            TextField(spoken, text: $draft.account, prompt: Text(verbatim: "ornek@eposta.com"))
                .accessibilityLabel(spoken)
                .textContentType(.username).keyboardType(.emailAddress)
                .textInputAutocapitalization(.never).autocorrectionDisabled()
                .submitLabel(.next)
                .onSubmit { focus = .secret }
                .focused($focus, equals: .account)
        }
    }

    private func secretRow(_ label: String, spoken: String, hint: String = "") -> some View {
        FormRow(label: label, onTap: { focus = .secret }) {
            // Saklanan şifre ekrana getirilmez; boş bırakılırsa onun kullanılacağı yazar.
            SecureField(spoken, text: $draft.secret, prompt: Text(draft.usesSavedSecret ? tr("değişmedi") : hint))
                .accessibilityLabel(spoken)
                .textContentType(vendor == .nightscout ? nil : .password)
                .submitLabel(.go)
                .onSubmit { if draft.complete { save() } }
                .focused($focus, equals: .secret)
        }
    }

    private var storageNote: String {
        if vendor == .health { return tr("Yalnız seçtiğiniz uygulamanın kayıtları okunur. İzni Sağlık uygulamasından istediğiniz an kapatabilirsiniz.") }
        return !model.forPump && RemoteUpdate.shared.isOn && vendor.updatesRemotely
            ? tr("Giriş bilgisi bu telefonun anahtar zincirinde saklanır. \"Uzaktan güncelle\" açık olduğu için seçtiğiniz kaynakla birlikte kişisel günlüğünüzün sunucusuna da gönderilir.")
            : tr("Giriş bilgisi yalnız bu telefonun anahtar zincirinde saklanır ve yalnız seçtiğiniz kaynağa gönderilir.")
    }

    private var tester: some View {
        VStack(alignment: .leading, spacing: 10) {
            Button(busy == .testing ? tr("Deneniyor…") : result == nil ? tr("Bağlantıyı dene") : tr("Tekrar dene"), action: test)
                .buttonStyle(SecondaryButtonStyle())
                .disabled(!draft.complete)
                .opacity(draft.complete ? 1 : 0.5)
            if let result {
                HStack(alignment: .firstTextBaseline, spacing: 10) {
                    Image(systemName: "checkmark.circle.fill").foregroundStyle(Palette.accent).accessibilityHidden(true)
                    Text(result).type(.body)
                }
            }
        }
    }

    private var peopleList: some View {
        VStack(alignment: .leading, spacing: 10) {
            Text(vendor == .health ? tr("Hangi uygulamanın kayıtları okunsun?") : tr("Kimin değeri gösterilsin?")).sectionTitle()
            VStack(spacing: 0) {
                ForEach(people, id: \.personId) { person in
                    Button { run(.saving) { try await connect(person) } } label: {
                        HStack {
                            Text(person.person ?? person.account).type(.bodyStrong)
                            Spacer()
                            Image(systemName: "chevron.right").foregroundStyle(Palette.textMuted).accessibilityHidden(true)
                        }
                        .padding(.horizontal, 16)
                        .frame(minHeight: 56)
                        .contentShape(Rectangle())
                        .rowLine()
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel(person.person ?? person.account)
                }
            }
            .rowCard()
        }
    }

    /// Şu an bağlı olan kaynak ve bağlantıyı kesme.
    private func current(_ login: SourceLogin) -> some View {
        VStack(alignment: .leading, spacing: 12) {
            Text(tr("Şu anki bağlantı")).sectionTitle()
            Text([login.vendor.title, login.account].joined(separator: " · ")).type(.body).foregroundStyle(Palette.textMuted)
            Button(tr("Bağlantıyı kes")) { confirmSignOut = true }
                .buttonStyle(SecondaryButtonStyle())
                .confirmationDialog(tr("Bağlantı kesilsin mi?"), isPresented: $confirmSignOut, titleVisibility: .visible) {
                    Button(tr("Kes ve girişi sil"), role: .destructive) {
                        do {
                            try model.signOut()
                            dismiss()
                        } catch { signOutFailed = true }
                    }
                }
                .alert(tr("Giriş bilgisi silinemedi. Yeniden deneyin."), isPresented: $signOutFailed) {}
        }
        .padding(.top, 10)
    }

    private func save() {
        run(.saving) {
            guard let login = try await requested() else { return }
            try await connect(login)
        }
    }

    private func test() {
        run(.testing) {
            guard let login = try await requested() else { return }
            result = try await model.check(login)
            if let result { AccessibilityNotification.Announcement(result).post() }
        }
    }

    /// nil dönerse kişinin önce adresi düzeltmesi veya listeden birini seçmesi gerekir.
    private func requested() async throws -> SourceLogin? {
        switch draft.request {
        case .login(let login): return login
        case .invalidSite:
            message = tr("Site adresi geçerli değil. Adres https:// ile başlamalı.")
            return nil
        case .apps: return choice(of: try await AppleHealthRecords.choices(forPump: model.forPump))
        case .people(let vendor, let email, let password, let us):
            return choice(of: try await LiveModel.findPeople(vendor, email: email, password: password, us: us))
        }
    }

    private func choice(of found: [SourceLogin]) -> SourceLogin? {
        if found.count == 1 { return found[0] }
        people = found
        return nil
    }

    private func connect(_ login: SourceLogin) async throws {
        let name = draft.chosenName(for: login)
        // Yalnız ad değiştiyse kaynağa yeniden giriş yapılmaz.
        if login == model.login, model.error?.needsSignIn != true {
            try await model.rename(name)
        } else {
            try await model.signIn(login, name: name)
        }
        dismiss()
    }

    private func run(_ work: Work, _ action: @escaping @MainActor () async throws -> Void) {
        // Klavye kapanır; hata iletisi görünür kalır.
        focus = nil
        busy = work
        message = nil
        result = nil
        Task {
            defer { busy = nil }
            do {
                try await action()
            } catch let error as SourceError {
                message = error.text(vendor)
            } catch {
                message = tr("Giriş bu telefona kaydedilemedi. Yeniden deneyin.")
            }
        }
    }
}

/// Kart içindeki satır: solda etiket, sağda alan. Çok büyük yazıda alan etiketin altına iner.
private struct FormRow<Content: View>: View {
    let label: String
    /// Yazı alanı satırın yalnız bir parçasıdır; etikete veya boşluğa dokunmak da alanı açar.
    var onTap: (() -> Void)?
    @ViewBuilder let content: Content
    @Environment(\.dynamicTypeSize) private var size

    var body: some View {
        let layout = size.isAccessibilitySize ? AnyLayout(VStackLayout(alignment: .leading, spacing: 4)) : AnyLayout(HStackLayout(spacing: 12))
        layout {
            // Etiketi alanın kendisi okur; iki kez okunmasın.
            Text(label).type(TypeStyle(size: 17)).foregroundStyle(Palette.text).accessibilityHidden(true)
                .frame(width: size.isAccessibilitySize ? nil : 126, alignment: .leading)
            content.type(TypeStyle(size: 17))
        }
        .padding(.vertical, 8)
        .padding(.horizontal, 16)
        .frame(maxWidth: .infinity, alignment: .leading)
        .tall(58)
        .contentShape(Rectangle())
        .gesture(TapGesture().onEnded { onTap?() }, including: onTap == nil ? .subviews : .all)
        .rowLine()
    }
}
