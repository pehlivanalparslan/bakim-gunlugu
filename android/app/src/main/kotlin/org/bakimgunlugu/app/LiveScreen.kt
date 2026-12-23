@file:OptIn(ExperimentalLayoutApi::class)

package org.bakimgunlugu.app

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import java.time.Instant
import kotlinx.coroutines.delay
import org.bakimgunlugu.core.DexcomLogin
import org.bakimgunlugu.core.DexcomRegion
import org.bakimgunlugu.core.SourceLogin
import org.bakimgunlugu.core.Vendor
import org.bakimgunlugu.core.formatAge
import org.bakimgunlugu.core.formatClock

@Composable
fun LiveScreen(model: LiveViewModel) {
    val login = model.login
    Scaffold { insets ->
        Column(
            Modifier.fillMaxSize().padding(insets).imePadding().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = gap,
        ) {
            when {
                model.signingIn -> SourceSignIn(model)
                login != null -> Live(model, login)
                else -> {
                    Heading("Canlı şeker")
                    Text("Sensör bağlı değil", style = MaterialTheme.typography.titleMedium)
                    Text("Şeker değerini burada görmek için verinin geleceği kaynağı seçip bağlanın.")
                    Button(onClick = model::openSignIn) { Text("Kaynak seç") }
                }
            }
        }
    }
}

@Composable
private fun Live(model: LiveViewModel, login: SourceLogin) {
    var now by remember { mutableStateOf(Instant.now()) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle, model.source, model.error?.needsSignIn == true) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { model.poll() }
    }
    // Ölçümün yaşı, yeni veri gelmese de ilerler.
    LaunchedEffect(lifecycle, model.readings) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                now = Instant.now()
                delay(15_000)
            }
        }
    }

    Heading("Canlı şeker")
    model.error?.let { error ->
        Panel {
            Text(error.text(login.vendor), color = MaterialTheme.colorScheme.error)
            if (error.needsSignIn) Button(onClick = model::openSignIn) { Text("Yeniden giriş yap") }
        }
    }
    Latest(model, login, now)
    if (model.readings.isNotEmpty()) Panel {
        Small("Son ${login.vendor.historyHours} saat")
        Small("● Sensör   Birim: mg/dL")
        LiveChart(model.readings, now, login.vendor.historyHours)
    }
    Panel {
        Small("Alarm vermez. Sensörün kendi uygulamasını ve takip uygulamasını açık tutun; tedavi kararı için oradaki değere bakın.")
        Text("Kaynak: ${login.vendor.title}")
        Text("Hesap: ${login.account}")
    }
    FlowRow(horizontalArrangement = gap) {
        OutlinedButton(enabled = !model.refreshing, onClick = model::refreshNow) {
            Text(if (model.refreshing) "Yenileniyor…" else "Yenile")
        }
        OutlinedButton(onClick = model::openSignIn) { Text("Kaynağı değiştir") }
        SignOut(model)
    }
}

@Composable
private fun SignOut(model: LiveViewModel) {
    var asking by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    OutlinedButton(onClick = { asking = true }) { Text("Bağlantıyı kes") }
    if (asking) AlertDialog(
        onDismissRequest = { asking = false },
        title = { Text("Bağlantı kesilsin mi?") },
        confirmButton = {
            TextButton(onClick = {
                asking = false
                failed = !model.signOut()
            }) { Text("Kes ve girişi sil") }
        },
        dismissButton = { TextButton(onClick = { asking = false }) { Text("Vazgeç") } },
    )
    if (failed) Text("Giriş bilgisi silinemedi. Yeniden deneyin.", color = MaterialTheme.colorScheme.error)
}

@Composable
private fun Latest(model: LiveViewModel, login: SourceLogin, now: Instant) {
    val vendor = login.vendor
    val last = model.readings.lastOrNull()
    Panel(Modifier.semantics(mergeDescendants = true) {}) {
        Small("Son ölçüm")
        when {
            last != null -> {
                val stale = last.isStale(now)
                val style = MaterialTheme.typography.headlineMedium
                val color = with(MaterialTheme.colorScheme) { if (stale) onSurfaceVariant.copy(alpha = 0.7f) else onSurface }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(last.valueText, style = style, color = color)
                    // Eski ölçümün yönü bugünkü gidişi göstermez.
                    last.trend?.takeIf { !stale }?.let {
                        Text(it.arrow, Modifier.clearAndSetSemantics { contentDescription = it.spoken }, style = style)
                    }
                }
                Text("${formatClock(last.time)} · ${formatAge(last.ageMinutes(now))}" + if (stale) " · Güncel değil" else "")
                Small(listOfNotNull("Kaynak: ${vendor.title}", login.person).joinToString(" · "))
            }
            model.loaded -> Text("Son ${vendor.historyHours} saatte ölçüm yok. ${vendor.emptyNote}")
            model.error == null -> Text("Yükleniyor…")
            else -> Text("Veri yok")
        }
    }
}

@Composable
private fun SourceSignIn(model: LiveViewModel) {
    var vendor by rememberSaveable { mutableStateOf(model.login?.vendor ?: Vendor.DEXCOM) }
    var username by rememberSaveable { mutableStateOf("") }
    var region by rememberSaveable { mutableStateOf(DexcomRegion.OUTSIDE_US) }
    var site by rememberSaveable { mutableStateOf("") }
    // Şifre, ekranın kaydedilen durumuna yazılmaz; telefon döndürülürse yeniden girilir.
    var secret by remember { mutableStateOf("") }
    val enabled = !model.busy
    val account = username.trim()

    @Composable
    fun Field(label: String, value: String, keyboard: KeyboardType, onChange: (String) -> Unit) = OutlinedTextField(
        value, { onChange(it); model.formChanged() }, Modifier.fillMaxWidth(), enabled = enabled,
        label = { Text(label) }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = keyboard, autoCorrectEnabled = false),
        visualTransformation = if (keyboard == KeyboardType.Password) PasswordVisualTransformation() else VisualTransformation.None,
    )

    @Composable
    fun <T> Choice(options: List<T>, selected: T, title: (T) -> String, onSelect: (T) -> Unit) =
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            options.forEach {
                FilterChip(selected = it == selected, enabled = enabled, onClick = { onSelect(it) },
                    label = { Text((if (it == selected) "✓ " else "") + title(it)) })
            }
        }

    BackHandler(onBack = model::closeSignIn)
    OutlinedButton(enabled = enabled, onClick = model::closeSignIn) { Text("Vazgeç") }
    Heading("Kaynağa bağlan")
    Choice(Vendor.entries, vendor, { it.title }) {
        vendor = it
        // Bir kaynağın şifresi yanlışlıkla ötekine gönderilmesin.
        secret = ""
        model.formChanged()
    }
    when (vendor) {
        Vendor.DEXCOM -> {
            Field("E-posta veya kullanıcı adı", username, KeyboardType.Email) { username = it }
            Field("Dexcom şifresi", secret, KeyboardType.Password) { secret = it }
            Small("Bölge")
            Choice(DexcomRegion.entries, region, { it.title }) { region = it; model.formChanged() }
        }
        Vendor.LIBRE -> {
            Field("LibreLinkUp e-postası", username, KeyboardType.Email) { username = it }
            Field("LibreLinkUp şifresi", secret, KeyboardType.Password) { secret = it }
        }
        Vendor.NIGHTSCOUT -> {
            Field("Site adresi (https://…)", site, KeyboardType.Uri) { site = it }
            Field("Erişim anahtarı (gerekiyorsa)", secret, KeyboardType.Password) { secret = it }
        }
    }
    Small(vendor.loginNote)
    model.message?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    if (model.people.isNotEmpty()) {
        Text("Kimin değeri gösterilsin?", style = MaterialTheme.typography.titleMedium)
        model.people.forEach { person ->
            OutlinedButton(enabled = enabled, onClick = { model.connect(person) }) { Text(person.person) }
        }
    }
    val complete = if (vendor == Vendor.NIGHTSCOUT) site.isNotBlank() else account.isNotEmpty() && secret.isNotEmpty()
    Button(enabled = enabled && complete, onClick = {
        when (vendor) {
            Vendor.DEXCOM -> model.connect(DexcomLogin(account, secret, region))
            Vendor.LIBRE -> model.connectLibre(account, secret)
            Vendor.NIGHTSCOUT -> model.connectNightscout(site, secret)
        }
    }) { Text(if (model.busy) "Bağlanılıyor…" else "Bağlan") }
    Small("Giriş bilgisi yalnız bu telefonda, şifrelenmiş olarak saklanır ve yalnız seçtiğiniz kaynağa gönderilir.")
}
