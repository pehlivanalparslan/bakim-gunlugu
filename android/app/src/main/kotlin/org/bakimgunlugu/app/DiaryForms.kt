@file:OptIn(ExperimentalLayoutApi::class)

package org.bakimgunlugu.app

import android.Manifest
import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import java.time.LocalDate
import java.time.LocalTime
import kotlinx.coroutines.delay
import org.bakimgunlugu.core.EntryDraft
import org.bakimgunlugu.core.EntryType
import org.bakimgunlugu.core.formatDay

/** Gerçek saatte açık kalan ekran eski değeri yeni gibi göstermesin; ekran görünürken dakikada bir yenilenir. */
@Composable
internal fun KeepFresh(model: DayViewModel) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                model.refresh()
                delay(60_000)
            }
        }
    }
}

@Composable
internal fun DiaryForm(modifier: Modifier, content: @Composable () -> Unit) =
    Column(modifier.imePadding().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = gap) { content() }

@Composable
private fun Field(
    label: String, value: String, enabled: Boolean, keyboard: KeyboardType,
    capitals: KeyboardCapitalization = KeyboardCapitalization.None, onChange: (String) -> Unit,
) = OutlinedTextField(
    value, onChange, Modifier.fillMaxWidth(), enabled = enabled, label = { Text(label) }, singleLine = true,
    keyboardOptions = KeyboardOptions(capitals, autoCorrectEnabled = keyboard == KeyboardType.Text && capitals == KeyboardCapitalization.Sentences, keyboardType = keyboard),
    visualTransformation = if (keyboard == KeyboardType.Password) PasswordVisualTransformation() else VisualTransformation.None,
)

@Composable
private fun Problem(message: String?) {
    message?.let { Text(it, color = MaterialTheme.colorScheme.error) }
}

/** İlk bağlantıda adres, güvenlik kodu ve şifre; oturum kapandığında yalnız şifre ister. */
@Composable
internal fun DiarySignIn(model: DayViewModel) {
    val saved = model.login
    var address by rememberSaveable { mutableStateOf("") }
    var code by rememberSaveable { mutableStateOf("") }
    // Şifre, ekranın kaydedilen durumuna yazılmaz; telefon döndürülürse yeniden girilir.
    var password by remember { mutableStateOf("") }
    var keep by rememberSaveable { mutableStateOf(false) }
    var refused by remember { mutableStateOf(false) }
    val enabled = !model.busy

    fun send() {
        refused = false
        if (saved == null) model.connect(address, code, password, keep) else model.signIn(password, keep)
    }
    // Android 17'den beri ev ağındaki bir cihaza bağlanmak kullanıcının iznini ister.
    val context = LocalContext.current
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) send() else refused = true
    }
    fun submit() {
        val needed = Build.VERSION.SDK_INT >= 37 &&
            context.checkSelfPermission(Manifest.permission.ACCESS_LOCAL_NETWORK) != PackageManager.PERMISSION_GRANTED
        if (needed) permission.launch(Manifest.permission.ACCESS_LOCAL_NETWORK) else send()
    }

    if (saved == null) {
        BackHandler(onBack = model::closeConnect)
        OutlinedButton(enabled = enabled, onClick = model::closeConnect) { Text("Vazgeç") }
        Heading("Kişisel günlüğe bağlan")
        Text("Günlük kendi bilgisayarınızda durur. Sunucuyu telefon bağlantısıyla başlatınca adresi ve güvenlik kodunu yazar. Telefon bilgisayarla aynı ağda olmalı.")
        Field("Adres (ör. 192.168.1.20:8443)", address, enabled, KeyboardType.Uri) { address = it }
        Field("Güvenlik kodu", code, enabled, KeyboardType.Ascii, KeyboardCapitalization.Characters) { code = it }
        Small("Kod, telefonun doğru bilgisayara bağlandığını kanıtlar. Uyuşmazsa şifreniz gönderilmez.")
    } else {
        Heading("Giriş")
        Small("Sunucu: ${saved.address}")
        if (model.draft != null) Text("Yazdığınız kayıt henüz kaydedilmedi. Giriş yapınca form yeniden açılır.")
    }
    Field("Günlüğün şifresi", password, enabled, KeyboardType.Password) { password = it }
    Row(
        Modifier.fillMaxWidth().toggleable(keep, enabled = enabled, role = Role.Checkbox) { keep = it },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(keep, onCheckedChange = null, Modifier.padding(12.dp), enabled = enabled)
        Text("Şifreyi bu telefonda sakla")
    }
    Small("Saklarsanız telefonunuzun kilidini açabilen herkes günlüğü görebilir. Saklamazsanız 30 dakika kullanılmayınca yeniden sorulur.")
    Problem(if (refused) "Android yerel ağ izni verilmedi; telefon bilgisayara bağlanamaz. İzni telefonun uygulama ayarlarından açabilirsiniz." else model.message)
    val complete = password.isNotEmpty() && (saved != null || address.isNotBlank() && code.isNotBlank())
    Button(enabled = enabled && complete, onClick = ::submit) {
        Text(if (model.busy) "Bağlanılıyor…" else if (saved == null) "Bağlan" else "Giriş yap")
    }
    if (saved != null) Disconnect(model)
}

@Composable
internal fun Disconnect(model: DayViewModel) {
    var asking by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    OutlinedButton(enabled = !model.busy, onClick = { asking = true }) { Text("Bağlantıyı kaldır") }
    if (asking) AlertDialog(
        onDismissRequest = { asking = false },
        title = { Text("Bağlantı kaldırılsın mı?") },
        text = { Text("Adres, kod ve şifre bu telefondan silinir. Bilgisayardaki kayıtlar kalır.") },
        confirmButton = {
            TextButton(onClick = {
                asking = false
                failed = !model.disconnect()
            }) { Text("Kaldır") }
        },
        dismissButton = { TextButton(onClick = { asking = false }) { Text("Vazgeç") } },
    )
    if (failed) Problem("Bağlantı bilgisi silinemedi. Yeniden deneyin.")
}

/** Yeni kayıt ekleme veya kullanıcının kendi girdiği kaydı düzeltme ve silme. */
@Composable
internal fun EntryForm(model: DayViewModel, draft: EntryDraft) {
    var asking by remember { mutableStateOf(false) }
    val enabled = !model.busy
    val context = LocalContext.current

    BackHandler(onBack = model::closeDraft)
    OutlinedButton(enabled = enabled, onClick = model::closeDraft) { Text("Vazgeç") }
    Heading(if (draft.editing) "Kaydı düzelt" else "Kayıt ekle")
    if (!model.personal) Text("Örnek kip: giriş koruması yok. Gerçek sağlık verisi girmeyin.")
    if (!draft.editing) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        EntryType.entries.forEach {
            FilterChip(selected = it == draft.type, enabled = enabled, onClick = { model.change(draft.copy(type = it)) },
                label = { Text((if (it == draft.type) "✓ " else "") + it.label) })
        }
    }
    when (draft.type) {
        EntryType.MEAL -> {
            Field("Ne yendi?", draft.mealName, enabled, KeyboardType.Text, KeyboardCapitalization.Sentences) { model.change(draft.copy(mealName = it.take(100))) }
            Field("Karbonhidrat (g)", draft.carbs, enabled, KeyboardType.Decimal) { model.change(draft.copy(carbs = it)) }
            Small("Bilmiyorsanız boş bırakın; sıfır değil \"bilinmiyor\" yazılır.")
        }
        EntryType.FINGERSTICK ->
            Field("Parmak ucu şekeri (mg/dL)", draft.glucose, enabled, KeyboardType.Number) { model.change(draft.copy(glucose = it)) }
        EntryType.INSULIN -> {
            Field("Verilen doz (ünite)", draft.units, enabled, KeyboardType.Decimal) { model.change(draft.copy(units = it)) }
            Small("Yalnız kalem veya enjektörle verilmiş hızlı etkili dozu yazın. Pompanın verdiği dozu yazmayın. Uzun etkili (bazal) insülin bu sürümde girilemez.")
        }
    }
    FlowRow(horizontalArrangement = gap) {
        OutlinedButton(enabled = enabled, onClick = {
            val date = LocalDate.parse(draft.date)
            DatePickerDialog(context, { _, year, month, day ->
                model.change(draft.copy(date = LocalDate.of(year, month + 1, day).toString()))
            }, date.year, date.monthValue - 1, date.dayOfMonth).show()
        }) { Text("Tarih: ${formatDay(draft.date)}") }
        OutlinedButton(enabled = enabled, onClick = {
            val time = draft.time?.let(LocalTime::parse) ?: LocalTime.NOON
            TimePickerDialog(context, { _, hour, minute ->
                model.change(draft.copy(time = LocalTime.of(hour, minute).toString()))
            }, time.hour, time.minute, true).show()
        }) { Text(draft.time?.let { "Saat: $it" } ?: "Saat seçin") }
    }
    Problem(model.message)
    Button(enabled = enabled, onClick = model::save) { Text(if (model.busy) "Gönderiliyor…" else "Kaydet") }
    if (draft.editing) OutlinedButton(enabled = enabled, onClick = { asking = true }) { Text("Kaydı sil") }
    if (asking) AlertDialog(
        onDismissRequest = { asking = false },
        title = { Text("Kayıt silinsin mi?") },
        text = { Text("Bu kayıt kalıcı olarak silinir ve geri alınamaz.") },
        confirmButton = {
            TextButton(onClick = {
                asking = false
                model.delete()
            }) { Text("Evet, sil") }
        },
        dismissButton = { TextButton(onClick = { asking = false }) { Text("Hayır, kalsın") } },
    )
}
