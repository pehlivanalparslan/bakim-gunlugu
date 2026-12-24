import BakimCore
import SwiftUI

/// Kişiler, izinler, davet ve erişim geçmişi.
struct SharingSheet: View {
    let model: SharingModel
    @State private var ending = false
    @FocusState private var focused: Bool

    var body: some View {
        ZStack {
            if model.day.signedOut {
                DiarySignIn(model: model.day, unsaved: model.page != nil) { model.leave() }
            } else {
                switch model.page {
                case .member(let draft): member(draft)
                case .preview(let draft, let input, let preview): self.preview(draft, input, preview)
                case .invite(let name, let invite): self.invite(name, invite)
                case .ownerName(let name): owner(name)
                case nil: list
                }
            }
        }
        .task(id: model.day.signedOut) {
            if !model.day.signedOut { await model.load() }
        }
        // Yazılanlar ve bir kez gösterilen kod yanlışlıkla aşağı kaydırınca kaybolmasın.
        .interactiveDismissDisabled(model.page != nil || model.busy)
        .onChange(of: model.message) {
            if let message = model.message { AccessibilityNotification.Announcement(message).post() }
        }
    }

    private func hint(_ text: String) -> some View { Text(text).type(.secondary).foregroundStyle(Palette.textMuted) }

    // MARK: Liste

    private var list: some View {
        Page {
            VStack(alignment: .leading, spacing: 12) {
                SheetHeader(title: "Paylaşım", closeLabel: "Kapat") { model.leave() }
                VStack(alignment: .leading, spacing: 12) {
                    if let message = model.message {
                        Notice { WarningText(message) }
                        Button("Yeniden dene") { Task { await model.load() } }.buttonStyle(SecondaryButtonStyle())
                    }
                    if let view = model.view {
                        people(view)
                        Button("Kişi ekle") { model.add() }.buttonStyle(PrimaryButtonStyle())
                        history
                    } else if model.message == nil {
                        ProgressView("Yükleniyor…").frame(maxWidth: .infinity).padding(.top, 60)
                    }
                }
                .padding(.horizontal, 12)
            }
        }
    }

    private func people(_ view: MembersView) -> some View {
        VStack(alignment: .leading, spacing: 0) {
            Text("Kişiler").sectionTitle().padding(.bottom, 8)
            person(view.ownerName, "Günlük sahibi, her şeyi görür", model.day.me?.owner == true ? { model.editName() } : nil)
            ForEach(view.members, id: \.id) { member in
                person(member.name, about(member), member.editable == true ? { model.edit(member) } : nil)
            }
            hint("Her kişi kendi şifresini belirler. İzinler yaşa göre kendiliğinden genişlemez; süre dolunca yeniden değerlendirirsiniz.")
                .padding(.top, 8)
        }
        .card()
    }

    private func about(_ member: Member) -> String {
        let status = memberStatuses[member.status] ?? ""
        return member.status == "withdrawn" ? "\(member.roleName) · \(status)"
            : "\(member.roleName) · \(formatDateTime(member.until)) zamanına kadar\n\(status)"
    }

    @ViewBuilder
    private func person(_ name: String, _ note: String, _ edit: (() -> Void)?) -> some View {
        let row = HStack(spacing: 12) {
            VStack(alignment: .leading, spacing: 1) {
                Text(name).type(.bodyStrong)
                hint(note)
            }
            .multilineTextAlignment(.leading)
            .frame(maxWidth: .infinity, alignment: .leading)
            if edit != nil {
                Image(systemName: "chevron.right").font(.system(size: 13, weight: .semibold)).foregroundStyle(Palette.textMuted)
                    .accessibilityHidden(true)
            }
        }
        .padding(.vertical, 8)
        .frame(minHeight: 56)
        .contentShape(Rectangle())
        .rowLine()
        .accessibilityElement(children: .combine)
        if let edit { Button(action: edit) { row }.buttonStyle(.plain).accessibilityHint("Değiştirir") } else { row }
    }

    private var history: some View {
        VStack(alignment: .leading, spacing: 10) {
            Text("Erişim geçmişi").sectionTitle()
            if let history = model.history {
                ForEach(Array(history.lines.enumerated()), id: \.offset) { _, line in
                    VStack(alignment: .leading, spacing: 1) {
                        Text("\(line.person) \(line.text)").type(.body)
                        hint(formatDateTime(line.at))
                    }
                    .accessibilityElement(children: .combine)
                }
                hint("Aynı saat içindeki tekrarlar tek satırdır. Satırlar \(history.days) gün saklanır, şeker veya doz değeri içermez.")
            }
            Button(model.history == nil ? "Göster" : "Yenile") { Task { await model.loadHistory() } }
                .buttonStyle(SecondaryButtonStyle()).disabled(model.busy)
                .accessibilityLabel(model.history == nil ? "Erişim geçmişini göster" : "Erişim geçmişini yenile")
        }
        .card()
    }

    // MARK: Sayfalar

    private func form<Content: View>(_ title: String, submit: String, closeLabel: String = "Vazgeç",
                                     action: @escaping @MainActor () async -> Void, @ViewBuilder content: () -> Content) -> some View {
        Page {
            VStack(alignment: .leading, spacing: 20) {
                SheetHeader(title: title, closeLabel: closeLabel) { model.back() }
                VStack(alignment: .leading, spacing: 20) { content() }.padding(.horizontal, 20)
            }
        }
        .scrollDismissesKeyboard(.interactively)
        .safeAreaInset(edge: .bottom, spacing: 0) {
            SubmitBar(title: model.busy ? "Gönderiliyor…" : submit, message: model.message, enabled: true) {
                focused = false
                Task { await action() }
            }
        }
        .disabled(model.busy)
    }

    private func nameField(_ label: String, _ text: String, _ change: @escaping (String) -> Void) -> some View {
        InputField(label: label, focused: focused) {
            TextField(label, text: Binding { text } set: { change(String($0.prefix(40))) }, prompt: Text(verbatim: ""))
                .accessibilityLabel(label)
                .textInputAutocapitalization(.words).autocorrectionDisabled()
                .submitLabel(.done)
                .focused($focused)
        }
    }

    private func edit(_ draft: MemberDraft, _ change: (inout MemberDraft) -> Void) {
        var next = draft
        change(&next)
        model.change(.member(next))
    }

    private func member(_ draft: MemberDraft) -> some View {
        form(draft.saved?.name ?? "Kişi ekle", submit: "Önizle", action: { await model.preview() }) {
            if let view = model.view {
                let role = view.roles.first { $0.code == draft.role }
                VStack(alignment: .leading, spacing: 8) {
                    Text("Rol").sectionTitle()
                    ForEach(view.roles, id: \.code) { option in roleButton(option, on: option.code == draft.role) { edit(draft) { $0.choose(option, view) } } }
                }
                nameField("Ad (girişte kullanacak)", draft.name) { name in edit(draft) { $0.name = name } }
                if let role {
                    permissions("Görebilecekleri", view, draft, action: false)
                    permissions("Yapabilecekleri", view, draft, action: true)
                    VStack(alignment: .leading, spacing: 8) {
                        Text("Erişimin bitişi").sectionTitle()
                        TurkishMoment(date: Binding { draft.date } set: { date in edit(draft) { $0.date = date } },
                                      time: Binding { draft.time } set: { time in edit(draft) { $0.time = time } })
                            .rowCard()
                        hint("\(role.name) erişimi en çok \(role.maxDays) gün olabilir. Süre dolunca erişim kendiliğinden kesilir.")
                    }
                }
            }
            if let saved = draft.saved { savedActions(saved, draft) }
        }
    }

    private func roleButton(_ role: RoleInfo, on: Bool, _ choose: @escaping () -> Void) -> some View {
        Button(action: choose) {
            HStack(spacing: 12) {
                Image(systemName: on ? "largecircle.fill.circle" : "circle").font(.system(size: 20))
                    .foregroundStyle(on ? Palette.accent : Palette.textMuted).accessibilityHidden(true)
                Text(role.name).type(.bodyStrong).frame(maxWidth: .infinity, alignment: .leading)
            }
            .padding(.horizontal, 16)
            .frame(minHeight: 52)
            .background(Palette.surface, in: RoundedRectangle(cornerRadius: 14, style: .continuous))
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityLabel(role.name)
        .accessibilityAddTraits(on ? .isSelected : [])
    }

    @ViewBuilder
    private func permissions(_ title: String, _ view: MembersView, _ draft: MemberDraft, action: Bool) -> some View {
        let shown = view.permissions.filter { $0.action == action }
        if !shown.isEmpty {
            VStack(alignment: .leading, spacing: 0) {
                Text(title).sectionTitle().padding(.bottom, 8)
                ForEach(shown, id: \.code) { permission in
                    Toggle(isOn: Binding { draft.permissions.contains(permission.code) } set: { on in
                        edit(draft) { $0.set(permission, on, view.permissions) }
                    }) {
                        VStack(alignment: .leading, spacing: 1) {
                            Text(permission.name).type(.bodyStrong)
                            hint(permission.description)
                        }
                    }
                    .padding(.vertical, 10)
                    .rowLine()
                }
            }
            .card()
        }
    }

    @ViewBuilder
    private func savedActions(_ saved: Member, _ draft: MemberDraft) -> some View {
        Button(draft.fresh ? "Davet kodu al" : "Yeni davet kodu al") { Task { await model.invite() } }.buttonStyle(SecondaryButtonStyle())
        if !draft.fresh { hint("Yeni kod, kişinin eski şifresini ve açık oturumlarını geçersiz kılar.") }
        if saved.status != "withdrawn" {
            Button("Erişimi bitir") { ending = true }
                .buttonStyle(SecondaryButtonStyle())
                .confirmationDialog("Erişim bitirilsin mi?", isPresented: $ending, titleVisibility: .visible) {
                    Button("Evet, bitir", role: .destructive) { Task { await model.withdraw() } }
                } message: {
                    Text("\(saved.name) ilk isteğinde günlükten çıkar. Daha önce gördükleri geri alınamaz.")
                }
        }
    }

    private func preview(_ draft: MemberDraft, _ input: MemberInput, _ preview: AccessPreview) -> some View {
        form("\(input.name) ne görecek?", submit: draft.fresh ? "Kaydet ve davet kodu al" : "Kaydet", closeLabel: "Geri dön",
             action: { await model.save() }) {
            Text(preview.text).type(.body)
            ForEach(preview.lines, id: \.title) { line in
                StateMark(state: line.shared ? "done" : "off", title: "\(line.title): \(line.answer)", text: line.shared ? line.text : nil)
            }
            Button("Geri dön, değiştir") { model.back() }.buttonStyle(SecondaryButtonStyle())
        }
    }

    private func invite(_ name: String, _ invite: Invite) -> some View {
        form("\(name) için davet kodu", submit: "Tamam", closeLabel: "Kapat", action: { model.back() }) {
            Text(invite.code).type(.question).textSelection(.enabled).accessibilityIdentifier("davet-kodu")
            Text("Bu kodu yalnız \(name) ile paylaşın. \(formatDateTime(invite.validUntil)) zamanına kadar, bir kez kullanılır ve bir daha gösterilmez.").type(.body)
            Text("Giriş ekranında “Davet kodum var”ı seçip kodu ve kendi belirleyeceği şifreyi yazacak. Sonraki girişlerde adını (\(name)) ve şifresini kullanacak.")
                .type(.body)
            hint("Telefondan bağlanacaksa sunucunun adresini ve güvenlik kodunu da verin. Sunucu evdeki bilgisayardaysa kişi yalnız aynı ağdayken bağlanabilir.")
        }
    }

    private func owner(_ name: String) -> some View {
        form("Görünen adınız", submit: "Kaydet", action: { await model.saveName() }) {
            nameField("Ad", name) { model.change(.ownerName($0)) }
            hint("Bakım görevlerinde ve erişim geçmişinde bu ad görünür.")
        }
    }
}
