@file:OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)

package org.bakimgunlugu.app

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import org.bakimgunlugu.core.CareKind
import org.bakimgunlugu.core.EntryType
import org.bakimgunlugu.core.tr
import org.bakimgunlugu.core.trKey
import org.bakimgunlugu.core.trOf

/** "+" menüsündeki kayıt türleri. İlk üçü günlüğün formunda, ötekiler Bakım bölümünün formlarında açılır. */
internal enum class Adding(
    private val titleKey: String, val icon: ImageVector, val permission: String,
    val entry: EntryType? = null, val care: CareKind? = null, val measure: String? = null, val ownerOnly: Boolean = false,
) {
    MEAL(trKey("Öğün"), Icons.meal, "meals", EntryType.MEAL),
    FINGERSTICK(trKey("Şeker"), Icons.diamond, "glucose", EntryType.FINGERSTICK),
    INSULIN(trKey("İnsülin"), Icons.drop, "insulin", EntryType.INSULIN),
    EXERCISE(trKey("Egzersiz"), Icons.exercise, "care", care = CareKind.EXERCISE),
    HYPO(trKey("Düşük şeker belirtisi"), Icons.hypo, "care", care = CareKind.HYPO),
    KETONE(trKey("Keton"), Icons.ketone, "care", care = CareKind.KETONE),
    MEDICINE(trKey("İlaç"), Icons.medicine, "care", care = CareKind.MEDICINE),
    CHANGE(trKey("Set veya sensör"), Icons.change, "care", care = CareKind.CHANGE),
    SLEEP(trKey("Uyku"), Icons.sleep, "care", care = CareKind.SLEEP, ownerOnly = true),
    WEIGHT(trKey("Kilo"), Icons.weight, "health", measure = "weight"),
    PRESSURE(trKey("Tansiyon"), Icons.pressure, "health", measure = "bloodPressure"),
    HBA1C("HbA1c", Icons.lab, "care", care = CareKind.CHECKUP),
    NOTE(trKey("Not"), Icons.note, "care", care = CareKind.NOTE, ownerOnly = true);

    val title get() = trOf(titleKey)
}

/** Kişinin ekleyebileceği türler; yetkiyi sunucu ayrıca denetler. */
internal fun addings(day: DayViewModel) = Adding.entries.filter { day.may("write", it.permission) && (!it.ownerOnly || day.owner) }

@Composable
internal fun AddMenu(choices: List<Adding>, onClose: () -> Unit, onPick: (Adding) -> Unit) =
    ModalBottomSheet(onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = Tint.background, contentColor = Tint.text) {
        AddChoices(choices, onPick)
    }

@Composable
internal fun AddChoices(choices: List<Adding>, onPick: (Adding) -> Unit) {
    val (main, other) = choices.partition { it.entry != null }
    Column(Modifier.verticalScroll(rememberScrollState()).padding(start = 20.dp, end = 20.dp, bottom = 24.dp), Arrangement.spacedBy(16.dp)) {
        Heading(tr("Ne eklenecek?"))
        if (main.isNotEmpty()) FlowRow(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Arrangement.spacedBy(8.dp)) {
            main.forEach {
                Column(
                    Modifier.weight(1f).clip(CardShape).background(Tint.surface).outlined(CardShape).clickable(role = Role.Button) { onPick(it) }.heightIn(min = 96.dp).padding(12.dp),
                    Arrangement.spacedBy(8.dp, Alignment.CenterVertically), Alignment.CenterHorizontally,
                ) {
                    KindIcon(it)
                    Text(it.title, style = Type.bodyStrong, maxLines = 1)
                }
            }
        }
        if (other.isNotEmpty()) FlowRow(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Arrangement.spacedBy(8.dp), maxItemsInEachRow = if (largeText()) 1 else 2) {
            other.forEach {
                Row(
                    Modifier.weight(1f).clip(ControlShape).background(Tint.surface).outlined(ControlShape).clickable(role = Role.Button) { onPick(it) }.fillMaxRowHeight().heightIn(min = 60.dp).padding(horizontal = 12.dp, vertical = 8.dp),
                    Arrangement.spacedBy(10.dp), Alignment.CenterVertically,
                ) {
                    KindIcon(it)
                    Text(it.title, style = Type.label, textAlign = TextAlign.Start)
                }
            }
        }
    }
    }

@Composable
private fun KindIcon(kind: Adding) = when (kind) {
    Adding.MEAL -> IconBox(kind.icon, Tint.meal, Tint.mealSoft)
    Adding.INSULIN -> IconBox(kind.icon, Tint.insulin, Tint.insulinSoft)
    else -> IconBox(kind.icon, Tint.glucose, Tint.accentSoft)
}
