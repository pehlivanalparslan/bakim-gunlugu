package org.bakimgunlugu.app

import androidx.activity.compose.BackHandler
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import org.bakimgunlugu.core.InviteLink
import org.bakimgunlugu.core.tr

/** Bağlanmadan önce kişinin elinde ne olduğunu sorar: davet bağlantısı, adres veya hiçbiri. [onAddress] elle yazılan forma geçer. */
@Composable
internal fun ConnectStart(model: DayViewModel, modifier: Modifier, onAddress: () -> Unit) {
    var link by remember { mutableStateOf("") }
    var wrong by remember { mutableStateOf(false) }
    BackHandler(onBack = model::closeConnect)
    FormPage(modifier, tr("Kişisel günlüğe bağlan"), true, model::closeConnect, actions = {}) {
        Heading(tr("Davet bağlantım var"), style = Type.section)
        Text(tr("Size gönderilen bağlantıya dokunun veya kare kodu telefonun kamerasıyla okutun. Uygulama açılmazsa bağlantıyı kopyalayıp buraya yapıştırın."))
        Field(tr("Davet bağlantısı"), link, true, KeyboardType.Uri) { link = it }
        if (wrong) Problem(tr("Bu bir davet bağlantısı değil. Elinizde yalnız adres ve kod varsa \"Adresi kendim yazacağım\"ı seçin."))
        SecondButton(tr("Daveti aç"), link.isNotBlank()) { InviteLink.parse(link)?.let(model::openInvite) ?: run { wrong = true } }
        Heading(tr("Adresim var"), style = Type.section)
        Text(tr("Günlüğe daha önce katıldıysanız veya günlük kendi sunucunuzdaysa."))
        SecondButton(tr("Adresi kendim yazacağım"), onClick = onAddress)
        Heading(tr("Davetim yok"), style = Type.section)
        Text(tr("Hesap yalnız davetle açılır. Davet, bir kez kullanılan bir bağlantıdır."))
        Text(tr("Bir yakınınızın günlüğüne katılacaksanız günlüğü tutan kişiden isteyin. Kendi uygulamasında Paylaşım bölümünden gönderir."))
        Text(tr("Kendiniz veya baktığınız kişi için yeni günlük açacaksanız size uygulamayı veren kişiden yeni aile daveti isteyin."))
        Small(tr("O zamana kadar sensörünüzü bağlayıp Canlı bölümünü kullanabilirsiniz."))
    }
}
