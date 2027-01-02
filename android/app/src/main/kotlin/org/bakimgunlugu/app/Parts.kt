@file:OptIn(ExperimentalLayoutApi::class)

package org.bakimgunlugu.app

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.bakimgunlugu.core.tr

internal val gap = Arrangement.spacedBy(12.dp)

@Composable
internal fun Heading(text: String, modifier: Modifier = Modifier, style: TextStyle = Type.title, color: Color = Color.Unspecified) =
    Text(text, modifier.semantics { heading() }, color, style = style)

@Composable
internal fun Small(text: String, modifier: Modifier = Modifier) =
    Text(text, modifier, color = Tint.muted, style = Type.secondary)

/** Büyük yazıda iki sütun sığmaz. */
@Composable
internal fun largeText() = LocalDensity.current.fontScale >= 1.5f

/** Beyaz (koyu temada koyu gri) kart. */
@Composable
internal fun Panel(modifier: Modifier = Modifier, padding: PaddingValues = PaddingValues(16.dp), content: @Composable ColumnScope.() -> Unit) =
    Column(modifier.fillMaxWidth().clip(CardShape).background(Tint.surface).outlined(CardShape).padding(padding), content = content)

/** Yüksek karşıtlıkta zemin ve kart aynı renktedir; kartı çizgi ayırır. */
@Composable
internal fun Modifier.outlined(shape: Shape) = if (LocalHighContrast.current) border(1.dp, Tint.line, shape) else this

/** Eksik, eski veya olası kopya veri ile hata uyarısı. Ekran okuyucu görününce okur. */
@Composable
internal fun Notice(modifier: Modifier = Modifier, onClick: (() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) = Row(
    modifier.fillMaxWidth().clip(ControlShape).background(Tint.noticeBackground).outlined(ControlShape)
        .then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier.semantics { liveRegion = LiveRegionMode.Polite })
        .padding(horizontal = 16.dp, vertical = 14.dp),
    horizontalArrangement = gap, verticalAlignment = if (onClick != null) Alignment.CenterVertically else Alignment.Top,
) {
    if (onClick == null) Icon(Icons.warning, null, Modifier.size(22.dp), Tint.noticeText)
    Column(Modifier.weight(1f), content = content)
    if (onClick != null) Icon(Icons.forward, null, Modifier.size(18.dp), Tint.noticeText)
}

@Composable
internal fun NoticeText(text: String, strong: Boolean = false) =
    Text(text, color = Tint.noticeText, style = if (strong) Type.label else Type.label.copy(fontWeight = null))

@Composable
internal fun Problem(message: String?, modifier: Modifier = Modifier) {
    message?.let { Notice(modifier) { NoticeText(it) } }
}

@Composable
internal fun SquareButton(icon: ImageVector, label: String, enabled: Boolean = true, onClick: () -> Unit) = IconButton(
    onClick, Modifier.size(tall(48)).padding(2.dp).then(
        if (enabled) Modifier.clip(ControlShape).background(Tint.surface).border(1.dp, Tint.line, ControlShape) else Modifier,
    ), enabled,
) { Icon(icon, label, Modifier.size(if (Ease.now.big) 26.dp else 20.dp), if (enabled) Tint.text else Tint.line) }

@Composable
internal fun MainButton(label: String, enabled: Boolean = true, onClick: () -> Unit) = Button(
    onClick, Modifier.fillMaxWidth().heightIn(min = tall(56)), enabled, ButtonShape,
    ButtonDefaults.buttonColors(disabledContainerColor = Tint.line, disabledContentColor = Tint.muted),
) { Text(label, style = Type.section, textAlign = TextAlign.Center) }

@Composable
internal fun SecondButton(label: String, enabled: Boolean = true, onClick: () -> Unit) = OutlinedButton(
    onClick, Modifier.fillMaxWidth().heightIn(min = tall(52)), enabled, ButtonShape,
    ButtonDefaults.outlinedButtonColors(contentColor = Tint.text, disabledContentColor = Tint.muted),
    border = BorderStroke(1.dp, if (enabled) Tint.muted else Tint.line),
) { Text(label, style = Type.bodyStrong, textAlign = TextAlign.Center) }

/** Hızlı ve uzun etkili insülin hesaplarda ayrı sayılır; kişi her dozda hangisi olduğunu görür. */
@Composable
internal fun InsulinChoice(longActing: Boolean, enabled: Boolean, onSelect: (Boolean) -> Unit) =
    Choice(listOf(false, true), longActing, { if (it) tr("Uzun etkili") else tr("Hızlı etkili") }, enabled = enabled, onSelect = onSelect)

/** Seçeneklerden biri seçilir. [track] varsa bölmeli seçim, yoksa ayrı düğmeler. Büyük yazıda alt satıra kayar. */
@Composable
internal fun <T> Choice(
    options: List<T>, selected: T, title: (T) -> String, track: Boolean = true, enabled: Boolean = true, perRow: Int = Int.MAX_VALUE, onSelect: (T) -> Unit,
) = FlowRow(
    Modifier.fillMaxWidth().then(if (track) Modifier.clip(ButtonShape).background(Tint.segmentTrack).padding(4.dp) else Modifier).selectableGroup(),
    horizontalArrangement = Arrangement.spacedBy(if (track) 4.dp else 8.dp), verticalArrangement = Arrangement.spacedBy(if (track) 4.dp else 8.dp),
    maxItemsInEachRow = perRow,
) {
    options.forEach {
        val on = it == selected
        val (back, front) = when {
            track -> (if (on) Tint.segmentSelected else Color.Transparent) to Tint.text
            on -> Tint.text to Tint.background
            else -> Tint.surface to Tint.text
        }
        Box(
            Modifier.weight(1f).fillMaxRowHeight().clip(ControlShape).background(back).then(if (on || !track) Modifier.outlined(ControlShape) else Modifier)
                .selectable(on, enabled, Role.RadioButton) { onSelect(it) }.heightIn(min = tall(48)).padding(horizontal = 12.dp, vertical = 8.dp),
            Alignment.Center,
        ) { Text(title(it), color = front, style = Type.label.copy(lineHeight = 19.sp), textAlign = TextAlign.Center) }
    }
}

/** Alanı tek dokunuşla dolduran öneriler. */
@Composable
internal fun <T> Chips(options: List<T>, chosen: (T) -> Boolean, title: (T) -> String, enabled: Boolean, onPick: (T) -> Unit) =
    FlowRow(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Arrangement.spacedBy(8.dp)) {
        options.forEach {
            val on = chosen(it)
            Box(
                Modifier.clip(ControlShape).background(if (on) Tint.text else Tint.surface).outlined(ControlShape).selectable(on, enabled, Role.Button) { onPick(it) }
                    .heightIn(min = tall(48)).padding(horizontal = 14.dp, vertical = 8.dp),
                Alignment.Center,
            ) { Text(title(it), color = if (on) Tint.background else Tint.text, style = Type.label) }
        }
    }

@Composable
internal fun Field(
    label: String, value: String, enabled: Boolean, keyboard: KeyboardType,
    capitals: KeyboardCapitalization = KeyboardCapitalization.None, hint: String? = null, onChange: (String) -> Unit,
) = Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
    // Etiketi giriş alanının kendisi okur; iki kez okunmasın.
    Text(label, Modifier.semantics { hideFromAccessibility() }, style = Type.label)
    OutlinedTextField(
        value, onChange, Modifier.fillMaxWidth().heightIn(min = tall(56)).semantics { contentDescription = label }, enabled,
        textStyle = Type.section.copy(fontWeight = null), singleLine = true, shape = ControlShape,
        placeholder = hint?.let { { Text(it, color = Tint.muted, style = Type.section.copy(fontWeight = null)) } },
        colors = OutlinedTextFieldDefaults.colors(focusedContainerColor = Tint.surface, unfocusedContainerColor = Tint.surface, disabledContainerColor = Tint.surface),
        keyboardOptions = KeyboardOptions(capitals, autoCorrectEnabled = keyboard == KeyboardType.Text && capitals == KeyboardCapitalization.Sentences, keyboardType = keyboard),
        visualTransformation = if (keyboard == KeyboardType.Password) PasswordVisualTransformation() else VisualTransformation.None,
    )
}

@Composable
internal fun IconBox(icon: ImageVector, color: Color, background: Color) =
    Box(Modifier.size(36.dp).clip(IconShape).background(background), Alignment.Center) { Icon(icon, null, Modifier.size(19.dp), color) }

/** Ayrı satırlardan oluşan listeyi tek kart gibi gösterir. */
internal fun rowShape(index: Int, count: Int): Shape = when {
    count == 1 -> CardShape
    index == 0 -> CardShape.copy(bottomStart = Square, bottomEnd = Square)
    index == count - 1 -> CardShape.copy(topStart = Square, topEnd = Square)
    else -> RectangleShape
}
private val Square = CornerSize(0.dp)

/** Bağlı kaynak veya günlük; dokununca ayarına gider. */
@Composable
internal fun LinkCard(title: String, note: String, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().clip(ButtonShape).background(Tint.surface).outlined(ButtonShape).clickable(role = Role.Button, onClick = onClick)
        .heightIn(min = 68.dp).padding(horizontal = 16.dp, vertical = 12.dp),
    Arrangement.spacedBy(14.dp), Alignment.CenterVertically,
) {
    Icon(Icons.link, null, Modifier.size(22.dp), Tint.accent)
    Column(Modifier.weight(1f)) {
        Text(title, style = Type.bodyStrong)
        Small(note)
    }
    Icon(Icons.forward, null, Modifier.size(18.dp), Tint.muted)
}

/** Üstte kapatma düğmesi ve başlık. [onClose] yoksa yalnız başlık görünür. */
@Composable
internal fun TopBar(title: String, icon: ImageVector = Icons.back, label: String = tr("Geri"), enabled: Boolean = true, onClose: (() -> Unit)? = null) = Row(
    Modifier.fillMaxWidth().padding(start = 18.dp, end = 20.dp, top = 12.dp, bottom = 8.dp).heightIn(min = 48.dp),
    gap, Alignment.CenterVertically,
) {
    onClose?.let { SquareButton(icon, label, enabled, it) }
    Heading(title)
}

/** Tam ekran form; ana düğme klavyenin üstünde kalır. */
@Composable
internal fun FormPage(
    modifier: Modifier, title: String, enabled: Boolean, onClose: (() -> Unit)?,
    actions: @Composable ColumnScope.() -> Unit, scroll: ScrollState = rememberScrollState(), pinned: @Composable () -> Unit = {}, content: @Composable ColumnScope.() -> Unit,
) = Column(modifier.fillMaxSize().imePadding()) {
    TopBar(title, Icons.close, tr("Vazgeç"), enabled, onClose)
    pinned()
    Column(
        Modifier.weight(1f).verticalScroll(scroll).padding(horizontal = 20.dp, vertical = 10.dp),
        Arrangement.spacedBy(18.dp), content = content,
    )
    Column(Modifier.padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 16.dp), gap, content = actions)
}

/** Yan yana sığmazsa ikinci metin alt satıra geçer. */
@Composable
internal fun TitleRow(modifier: Modifier = Modifier, content: @Composable () -> Unit) = FlowRow(
    modifier.fillMaxWidth(), Arrangement.SpaceBetween, itemVerticalAlignment = Alignment.CenterVertically,
) { content() }
