@file:OptIn(ExperimentalLayoutApi::class)

package org.bakimgunlugu.app

import android.Manifest
import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import kotlinx.coroutines.delay
import org.bakimgunlugu.core.InviteLink
import org.bakimgunlugu.core.EntryDraft
import org.bakimgunlugu.core.EntryType
import org.bakimgunlugu.core.formatFieldDate
import org.bakimgunlugu.core.formatNumber
import org.bakimgunlugu.core.range
import org.bakimgunlugu.core.shiftTime
import org.bakimgunlugu.core.tr

/** Gerçek saatte açık kalan ekran eski değeri yeni gibi göstermesin; ekran görünürken dakikada bir yenilenir. */
@Composable
internal fun KeepFresh(model: DayViewModel) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle, model.arrivals) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                model.refresh()
                delay(60_000)
            }
        }
    }
}

/** İlk bağlantıda adres, güvenlik kodu ve şifre; oturum kapandığında yalnız şifre ister. */
@Composable
internal fun DiarySignIn(model: DayViewModel, modifier: Modifier) {
    val saved = model.login
    // Davet bağlantısı adresi ve kodları doldurur; kişi yalnız şifresini belirler.
    val link = model.invitation
    var starting by rememberSaveable { mutableStateOf(saved == null && link == null) }
    if (starting) return ConnectStart(model, modifier) { starting = false }
    var filled by rememberSaveable { mutableStateOf(link != null) }
    var address by rememberSaveable { mutableStateOf(link?.address.orEmpty()) }
    var code by rememberSaveable { mutableStateOf(link?.server.orEmpty()) }
    // Şifre, ekranın kaydedilen durumuna yazılmaz; telefon döndürülürse yeniden girilir.
    var password by remember { mutableStateOf("") }
    var again by remember { mutableStateOf("") }
    var name by rememberSaveable { mutableStateOf(saved?.name.orEmpty()) }
    var joining by rememberSaveable { mutableStateOf(link != null) }
    var invite by remember { mutableStateOf(link?.invite.orEmpty()) }
    var different by remember { mutableStateOf(false) }
    var keep by rememberSaveable { mutableStateOf(false) }
    var refused by remember { mutableStateOf(false) }
    var helping by rememberSaveable { mutableStateOf(false) }
    val enabled = !model.busy

    fun send() {
        refused = false
        different = joining && password != again
        if (different) return
        val invitation = invite.trim().takeIf { joining }
        if (saved == null) model.connect(address, code, password, keep, name, invitation) else model.signIn(password, keep, name, invitation)
    }
    // Android 17'den beri ev ağındaki bir cihaza bağlanmak kullanıcının iznini ister.
    val context = LocalContext.current
    var otherWay by rememberSaveable { mutableStateOf(false) }
    fun go() = if (otherWay) model.signIn.look(address, code) else send()
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) go() else refused = true
    }
    fun submit(other: Boolean = false) {
        otherWay = other
        // Kod yoksa sunucu buluttadır.
        val needed = Build.VERSION.SDK_INT >= 37 && (saved?.code ?: code).isNotBlank() &&
            context.checkSelfPermission(Manifest.permission.ACCESS_LOCAL_NETWORK) != PackageManager.PERMISSION_GRANTED
        if (needed) permission.launch(Manifest.permission.ACCESS_LOCAL_NETWORK) else go()
    }

    val complete = password.isNotEmpty() && (!joining || invite.isNotBlank() && again.isNotEmpty()) && (saved != null || address.isNotBlank() || joining && InviteLink.parse(invite) != null)
    if (saved == null) BackHandler(onBack = model::closeConnect)
    FormPage(
        modifier, if (saved == null) tr("Kişisel günlüğe bağlan") else tr("Günlüğe giriş"), enabled,
        if (saved == null) model::closeConnect else null,
        actions = {
            Problem(if (different) tr("İki şifre aynı değil.") else if (refused) tr("Android yerel ağ izni verilmedi; telefon bilgisayara bağlanamaz. İzni telefonun uygulama ayarlarından açabilirsiniz.") else model.message)
            MainButton(if (model.busy) tr("Bağlanılıyor…") else if (joining) tr("Katıl") else if (saved == null) tr("Bağlan") else tr("Giriş yap"), enabled && complete) { submit() }
        },
    ) {
        if (filled) {
            Small(tr("Sunucu: {0}", address))
            Text(tr("Davetiniz hazır. Kendi şifrenizi belirleyin; günlük sahibi göremez."))
        } else if (saved == null) {
            Text(tr("Günlük size ait değilse adresi, güvenlik kodunu ve davet kodunu günlük sahibinden isteyin."))
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SecondButton(if (helping) tr("Açıklamayı gizle") else tr("Adresi ve kodu nereden bulurum?")) { helping = !helping }
                if (helping) {
                    Small(tr("Günlük kendi bilgisayarınızdaysa:"))
                    Small(tr("1. Bilgisayarda günlüğü tarayıcıdan açıp şifresini belirleyin."))
                    Small(tr("2. Sunucuyu telefon bağlantısıyla başlatın; adresi ve güvenlik kodunu ekrana yazar."))
                    Small(tr("3. Telefonu bilgisayarla aynı ağa bağlayın. Telefon yerel ağ izni isterse izin verin."))
                }
            }
            Field(tr("Adres"), address, enabled, KeyboardType.Uri, hint = "192.168.1.20:8443") { address = it }
            Field(tr("Güvenlik kodu"), code, enabled, KeyboardType.Ascii, KeyboardCapitalization.Characters) { code = it }
            Small(tr("Kod, telefonun doğru bilgisayara bağlandığını kanıtlar. Uyuşmazsa şifreniz gönderilmez. Günlük bulut sunucusundaysa kodu boş bırakın."))
        } else {
            Small(tr("Sunucu: {0}", saved.address))
            if (saved.many) {
                LaunchedEffect(saved.address) { model.signIn.findWays(saved) }
                model.signIn.ways?.let { SignInButtons(model.signIn, SignInPlace(saved.address, saved.code), it, tr("Şifremi unuttum")) }
            }
            if (model.draft != null) Text(tr("Yazdığınız kayıt henüz kaydedilmedi. Giriş yapınca form yeniden açılır."))
        }
        if (joining) {
            if (!filled) Text(tr("Günlük sahibinin size verdiği davet kodunu veya bağlantının tamamını yazın ve kendi şifrenizi belirleyin. Şifrenizi günlük sahibi göremez."))
            if (!filled) Field(tr("Davet kodu"), invite, enabled, KeyboardType.Ascii, KeyboardCapitalization.Characters) { invite = it }
            Field(tr("Yeni şifre (en az 12 karakter)"), password, enabled, KeyboardType.Password) { password = it }
            Field(tr("Yeni şifre, tekrar"), again, enabled, KeyboardType.Password) { again = it }
        } else {
            Column {
                Field(tr("Adınız"), name, enabled, KeyboardType.Text, KeyboardCapitalization.Words) { name = it }
                Small(tr("Kendi sunucunuzdaki günlüğün sahibiyseniz boş bırakabilirsiniz. Kendi hesabınız varsa kullanıcı adınızı veya e-postanızı yazın."))
            }
            Field(tr("Günlüğün şifresi"), password, enabled, KeyboardType.Password) { password = it }
        }
        if (filled) SecondButton(tr("Adresi ve kodları düzelt"), enabled) { filled = false }
        else SecondButton(if (joining) tr("Hesabım var") else tr("Davet kodum var"), enabled) { joining = !joining; password = ""; again = "" }
        if (saved == null && !joining) SecondButton(tr("Google, Apple veya e-postayla devam et"), enabled && address.isNotBlank()) { submit(other = true) }
        Column {
            Tick(tr("Şifreyi bu telefonda sakla"), keep, enabled) { keep = it }
            Small(tr("Saklarsanız telefonunuzun kilidini açabilen herkes günlüğü görebilir. Saklamazsanız 30 dakika kullanılmayınca yeniden sorulur."))
        }
        if (saved != null) Disconnect(model)
    }
}

@Composable
internal fun Tick(label: String, on: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) = Row(
    Modifier.fillMaxWidth().toggleable(on, enabled = enabled, role = Role.Checkbox, onValueChange = onChange).heightIn(min = tall(48)),
    gap, Alignment.CenterVertically,
) {
    Checkbox(on, onCheckedChange = null, enabled = enabled)
    Text(label)
}

@Composable
internal fun Disconnect(model: DayViewModel, onDone: () -> Unit = {}) {
    var asking by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    SecondButton(tr("Bağlantıyı kaldır"), enabled = !model.busy) { asking = true }
    if (asking) AlertDialog(
        onDismissRequest = { asking = false },
        title = { Text(tr("Bağlantı kaldırılsın mı?")) },
        text = { Text(tr("Adres, kod ve şifre bu telefondan silinir. Bilgisayardaki kayıtlar kalır.")) },
        confirmButton = {
            TextButton(onClick = {
                asking = false
                failed = !model.disconnect()
                if (!failed) onDone()
            }) { Text(tr("Kaldır")) }
        },
        dismissButton = { TextButton(onClick = { asking = false }) { Text(tr("Vazgeç")) } },
    )
    if (failed) Problem(tr("Bağlantı bilgisi silinemedi. Yeniden deneyin."))
}

/** Miktarın büyük yazıldığı kart; alt çizginin rengi kaydın türünü gösterir. */
@Composable
internal fun BigField(label: String, value: String, unit: String, color: Color, enabled: Boolean, keyboard: KeyboardType, note: String, onChange: (String) -> Unit) =
    Panel(padding = PaddingValues(20.dp)) {
        Text(label, Modifier.semantics { hideFromAccessibility() }, style = Type.label)
        Row(Modifier.padding(top = 6.dp).heightIn(min = 76.dp), Arrangement.spacedBy(10.dp)) {
            BasicTextField(
                value, onChange, Modifier.weight(1f).alignByBaseline().semantics { contentDescription = "$label ($unit)" }, enabled,
                textStyle = Type.entry.copy(color = Tint.text), singleLine = true, cursorBrush = SolidColor(Tint.accent),
                keyboardOptions = KeyboardOptions(keyboardType = keyboard),
            )
            Text(unit, Modifier.alignByBaseline().semantics { hideFromAccessibility() }, color = Tint.muted, style = Type.section.copy(fontWeight = null))
        }
        HorizontalDivider(thickness = 3.dp, color = color)
        Small(note, Modifier.padding(top = 12.dp))
    }

/** Giriş alanı gibi görünen, dokununca seçici açan düğme. */
@Composable
internal fun PickField(label: String, value: String, enabled: Boolean, modifier: Modifier, onClick: () -> Unit) =
    Column(modifier.clickable(enabled, role = Role.Button, onClick = onClick), Arrangement.spacedBy(6.dp)) {
        Text(label, style = Type.label)
        Box(
            Modifier.fillMaxWidth().clip(ControlShape).background(Tint.surface).border(1.dp, Tint.muted, ControlShape).heightIn(min = tall(56)).padding(horizontal = 16.dp),
            Alignment.CenterStart,
        ) { Text(value, style = Type.section.copy(fontWeight = null)) }
    }

internal fun pickDate(context: Context, day: String, onPick: (String) -> Unit) {
    val date = LocalDate.parse(day)
    DatePickerDialog(context, { _, year, month, dayOfMonth -> onPick(LocalDate.of(year, month + 1, dayOfMonth).toString()) },
        date.year, date.monthValue - 1, date.dayOfMonth).show()
}

internal fun pickTime(context: Context, time: String, onPick: (String) -> Unit) {
    val start = LocalTime.parse(time)
    TimePickerDialog(context, { _, hour, minute -> onPick(LocalTime.of(hour, minute).toString()) }, start.hour, start.minute, true).show()
}

@Composable
internal fun WhenFields(
    date: String, time: String?, enabled: Boolean, onDate: (String) -> Unit,
    /** Verilirse saatin yanında beşer dakika kaydıran düğmeler çıkar; [now] sonrası seçilemez. */
    now: Instant? = null, onShift: ((String, String) -> Unit)? = null, onTime: (String) -> Unit,
) {
    val context = LocalContext.current
    if (now != null && onShift != null) {
        PickField(tr("Tarih"), formatFieldDate(date), enabled, Modifier.fillMaxWidth()) { pickDate(context, date, onDate) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Bottom) {
            PickField(tr("Saat"), time ?: tr("Saat seçin"), enabled, Modifier.weight(1f)) { pickTime(context, time ?: "12:00", onTime) }
            listOf(-5L to tr("5 dakika geri"), 5L to tr("5 dakika ileri")).forEach { (minutes, label) ->
                val next = time?.let { shiftTime(date, it, minutes, now) }
                OutlinedButton(
                    { next?.let { onShift(it.first, it.second) } }, Modifier.size(tall(56)).semantics { contentDescription = label }, enabled && next != null, ControlShape,
                    ButtonDefaults.outlinedButtonColors(Tint.surface, Tint.text, Tint.surface, Tint.muted),
                    border = BorderStroke(1.dp, Tint.line), contentPadding = PaddingValues(0.dp),
                ) { Text(if (minutes < 0) "−5" else "+5", Modifier.semantics { hideFromAccessibility() }, style = Type.bodyStrong) }
            }
        }
        return
    }
    FlowRow(horizontalArrangement = gap, verticalArrangement = gap) {
        PickField(tr("Tarih"), formatFieldDate(date), enabled, Modifier.weight(1f)) { pickDate(context, date, onDate) }
        PickField(tr("Saat"), time ?: tr("Saat seçin"), enabled, Modifier.weight(1f)) {
            pickTime(context, time ?: "12:00", onTime)
        }
    }
}

private val mealTimes get() = listOf(tr("Kahvaltı"), tr("Öğle yemeği"), tr("Akşam yemeği"), tr("Ara öğün"))

/** Yeni kayıt ekleme veya kullanıcının kendi girdiği kaydı düzeltme ve silme. */
@Composable
internal fun EntryForm(model: DayViewModel, draft: EntryDraft, modifier: Modifier) {
    var asking by remember { mutableStateOf(false) }
    val enabled = !model.busy

    model.meal?.let {
        MealScreen(model, it, modifier)
        return
    }
    BackHandler(onBack = model::closeDraft)
    FormPage(modifier, if (draft.editing) tr("Kaydı düzelt") else tr("Kayıt ekle"), enabled, model::closeDraft, actions = {
        Problem(model.message)
        MainButton(if (model.busy) tr("Gönderiliyor…") else model.person?.let { tr("{0} için kaydet", it) } ?: tr("Kaydet"), enabled, model::save)
    }) {
        if (!model.personal) Small(tr("Örnek kip: giriş koruması yok. Gerçek sağlık verisi girmeyin."))
        model.heard?.let {
            Notice {
                NoticeText(tr("Söylenen: \"{0}\"", it.text))
                NoticeText(it.read, strong = true)
            }
        }
        if (!draft.editing) {
            Dictate(tr("Sesle doldur"), enabled, model::dictate)
            Choice(model.entryTypes, draft.type, { it.label }, enabled = enabled) { model.change(draft.copy(type = it)) }
        }
        when (draft.type) {
            EntryType.MEAL -> {
                BigField(tr("Karbonhidrat"), draft.carbs, tr("gram"), Tint.meal, enabled, KeyboardType.Decimal,
                    tr("Bilmiyorsanız boş bırakın. Sıfır değil, “bilinmiyor” yazılır.")) {
                    model.change(draft.copy(carbs = it, estimate = draft.estimate.takeIf { draft.testEstimate }))
                }
                draft.estimate?.let {
                    Notice {
                        if (draft.testEstimate) NoticeText(tr("Test verisi, gerçek öğün değil."), strong = true)
                        NoticeText(tr("Tahmin yazıldı: {0} g arası olabilir. Kaydetmeden önce kontrol edip düzeltin.", it.range))
                    }
                }
                SecondButton(if (draft.picks.isEmpty()) tr("Yiyecek seç, karbonhidratı hesapla") else tr("Seçilen yiyecekleri düzelt"), enabled, onClick = model::openMeal)
                Field(tr("Ne yendi?"), draft.mealName, enabled, KeyboardType.Text, KeyboardCapitalization.Sentences) { model.change(draft.copy(mealName = it.take(100))) }
                if (!draft.editing) {
                    Chips(mealTimes, { it == draft.mealName }, { it }, enabled) { model.change(draft.copy(mealName = it)) }
                    if (model.frequent.isNotEmpty()) {
                        Text(tr("Sık yenenler"), style = Type.bodyStrong)
                        Small(tr("Dokununca adı ve en son yazdığınız karbonhidrat dolar. Bugünkü miktar farklıysa düzeltin."))
                        Chips(model.frequent, { it.name == draft.mealName }, { "${it.name}, ${it.carbsG?.let { g -> "${formatNumber(g)} g" } ?: tr("miktar yok")}" }, enabled) { model.change(draft.with(it)) }
                    }
                }
            }
            EntryType.FINGERSTICK -> BigField(tr("Parmak ucu şekeri"), draft.glucose, "mg/dL", Tint.glucose, enabled, KeyboardType.Number,
                tr("Ölçüm cihazında gördüğünüz değeri yazın.")) { model.change(draft.copy(glucose = it)) }
            EntryType.INSULIN -> {
                InsulinChoice(draft.longActing, enabled) { model.change(draft.copy(longActing = it)) }
                BigField(tr("Verilen doz"), draft.units, tr("ünite"), if (draft.longActing) Tint.insulinBasal else Tint.insulin, enabled, KeyboardType.Decimal,
                    if (draft.longActing) tr("Günde bir veya iki kez yapılan bazal insülin. Günün toplamına girer; doz hesabında etkisi süren insülin sayılmaz.")
                    else tr("Öğün veya düzeltme için kalemle ya da enjektörle verilen doz. Pompanın verdiği dozu yazmayın.")) { model.change(draft.copy(units = it)) }
            }
        }
        WhenFields(draft.date, draft.time, enabled, { model.change(draft.copy(date = it)) }, model.now(), { date, time -> model.change(draft.copy(date = date, time = time)) }) { model.change(draft.copy(time = it)) }
        if (draft.editing) SecondButton(tr("Kaydı sil"), enabled) { asking = true }
    }
    if (asking) AlertDialog(
        onDismissRequest = { asking = false },
        title = { Text(tr("Kayıt silinsin mi?")) },
        text = { Text(tr("Bu kayıt kalıcı olarak silinir ve geri alınamaz.")) },
        confirmButton = {
            TextButton(onClick = {
                asking = false
                model.delete()
            }) { Text(tr("Evet, sil")) }
        },
        dismissButton = { TextButton(onClick = { asking = false }) { Text(tr("Hayır, kalsın")) } },
    )
}
