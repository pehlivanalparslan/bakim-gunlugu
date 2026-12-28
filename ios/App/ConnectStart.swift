import BakimCore
import SwiftUI

/// Bağlanmadan önce kişinin elinde ne olduğunu sorar; davet bağlantısı, adres veya hiçbiri.
struct ConnectStart: View {
    let model: DayModel
    /// Adresi elle yazmak isteyen kişi forma geçer.
    let typeAddress: () -> Void
    @State private var link = ""
    @State private var wrong = false
    @FocusState private var focused: Bool

    var body: some View {
        Page {
            VStack(alignment: .leading, spacing: 18) {
                SheetHeader(title: tr("Kişisel günlüğe bağlan"), closeLabel: tr("Vazgeç")) { model.closeConnect() }
                VStack(alignment: .leading, spacing: 18) {
                    title(tr("Davet bağlantım var"))
                    Text(tr("Size gönderilen bağlantıya dokunun veya kare kodu telefonun kamerasıyla okutun. Uygulama açılmazsa bağlantıyı kopyalayıp buraya yapıştırın.")).type(.body)
                    InputField(label: tr("Davet bağlantısı"), focused: focused) {
                        TextField(tr("Davet bağlantısı"), text: $link, prompt: Text(verbatim: ""))
                            .accessibilityLabel(tr("Davet bağlantısı"))
                            .keyboardType(.URL)
                            .textInputAutocapitalization(.never).autocorrectionDisabled()
                            .submitLabel(.go)
                            .onSubmit(open)
                            .focused($focused)
                    }
                    if wrong {
                        Notice { Text(tr("Bu bir davet bağlantısı değil. Elinizde yalnız adres ve kod varsa \"Adresi kendim yazacağım\"ı seçin.")) }
                    }
                    Button(tr("Daveti aç"), action: open).buttonStyle(SecondaryButtonStyle()).disabled(link.isEmpty)
                    title(tr("Adresim var"))
                    Text(tr("Günlüğe daha önce katıldıysanız veya günlük kendi sunucunuzdaysa.")).type(.body)
                    Button(tr("Adresi kendim yazacağım"), action: typeAddress).buttonStyle(SecondaryButtonStyle())
                    title(tr("Davetim yok"))
                    Text(tr("Hesap yalnız davetle açılır. Davet, bir kez kullanılan bir bağlantıdır.")).type(.body)
                    Text(tr("Bir yakınınızın günlüğüne katılacaksanız günlüğü tutan kişiden isteyin. Kendi uygulamasında Paylaşım bölümünden gönderir.")).type(.body)
                    Text(tr("Kendiniz veya baktığınız kişi için yeni günlük açacaksanız size uygulamayı veren kişiden yeni aile daveti isteyin.")).type(.body)
                    Text(tr("O zamana kadar sensörünüzü bağlayıp Canlı bölümünü kullanabilirsiniz.")).type(.secondary).foregroundStyle(Palette.textMuted)
                }
                .padding(.horizontal, 20)
            }
        }
        .scrollDismissesKeyboard(.interactively)
    }

    private func title(_ text: String) -> some View { Text(text).type(.section).accessibilityAddTraits(.isHeader) }

    private func open() {
        focused = false
        guard let invite = InviteLink(link) else { return wrong = true }
        model.openInvite(invite)
    }
}
