package org.bakimgunlugu.app

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import org.bakimgunlugu.core.Basis
import org.bakimgunlugu.core.FoodUnit
import org.bakimgunlugu.core.formatNumber
import org.bakimgunlugu.core.tr

/** Etiketten okunanı gösterir; kişi karşılaştırıp onaylamadan hiçbir sayı kullanılmaz. */
@Composable
internal fun LabelScreen(model: DayViewModel, label: LabelEntry, modifier: Modifier) {
    val enabled = !model.busy
    val draft = label.draft
    val unit = draft.measure.wireName
    BackHandler(onBack = model::closeMeal)
    FormPage(modifier, tr("Besin etiketi"), enabled, model::closeMeal, actions = {
        Problem(model.message)
        MainButton(if (enabled) tr("Etiketle karşılaştırdım, ekle") else tr("Lütfen bekleyin…"), enabled, model::addLabel)
    }) {
        PhotoSource(tr("Etiketin fotoğrafını çek"), enabled, LabelPhoto::read, model::readLabel)
        Small(tr("Fotoğraf telefonda okunur; hiçbir yere gönderilmez ve saklanmaz. Besin değerleri tablosunu düz ve yakından çekin. İsterseniz fotoğraf çekmeden yazabilirsiniz."))
        label.strip?.let { strip ->
            Image(remember(strip) { strip.asImageBitmap() }, if (label.reading != null) tr("Etiketin karbonhidrat satırı") else tr("Çekilen etiket"),
                Modifier.fillMaxWidth().heightIn(max = 320.dp).clip(ControlShape), contentScale = ContentScale.Fit)
        }
        label.reading?.let { Small(tr("Okunan satır: \"{0}\"", it.line)) }
        Field(tr("Besinin adı"), draft.name, enabled, KeyboardType.Text, KeyboardCapitalization.Sentences) { model.changeLabel(label.copy(draft = draft.copy(name = it.take(100)))) }
        Field(tr("Etiketteki karbonhidrat (g)"), draft.carbs, enabled, KeyboardType.Decimal) { model.changeLabel(label.copy(draft = draft.copy(carbs = it))) }
        Text(tr("Bu sayı ne kadarı için?"), style = Type.label)
        Choice(Basis.entries, draft.basis, { if (it == Basis.PORTION) tr("Bir porsiyon için") else tr("100 {0} için", unit) }, enabled = enabled) {
            if (it != null) model.changeLabel(label.copy(draft = draft.with(it, label.reading)))
        }
        Field(if (draft.basis == Basis.PORTION) tr("Bir porsiyon ({0})", unit) else tr("Bir porsiyon ({0}), varsa", unit), draft.portion, enabled, KeyboardType.Decimal) {
            model.changeLabel(label.copy(draft = draft.copy(portion = it)))
        }
        Text(tr("Ölçü"), style = Type.label)
        Choice(FoodUnit.entries, draft.measure, { if (it == FoodUnit.ML) tr("mililitre") else tr("gram") }, enabled = enabled) { model.changeLabel(label.copy(draft = draft.copy(measure = it))) }
        draft.doubts(label.reading).forEach { Notice { NoticeText(it.text) } }
        draft.per100?.takeIf { draft.basis == Basis.PORTION }?.let { Small(tr("100 {0} içinde {1} g karbonhidrat eder.", unit, formatNumber(Math.round(it * 10) / 10.0))) }
        Tick(tr("Besinlerime kaydet; bir daha fotoğraf çekmeden listeden seçeyim"), label.keep, enabled) { model.changeLabel(label.copy(keep = it)) }
        Small(tr("Okuma yanlış olabilir. Sayıyı, sütununu ve porsiyonu etiketle karşılaştırın."))
    }
}
