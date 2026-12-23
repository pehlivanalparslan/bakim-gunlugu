package org.bakimgunlugu.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Text
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.lifecycle.viewmodel.compose.viewModel
import java.io.File
import org.bakimgunlugu.core.DiaryLogin
import org.bakimgunlugu.core.SavedSource

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MaterialTheme(colorScheme = lightColorScheme()) {
                val folder = applicationContext.noBackupFilesDir
                val diary = viewModel { DayViewModel(CredentialStore(File(folder, "diary"), DiaryLogin.serializer())) }
                MainScreen(
                    viewModel { LiveViewModel(CredentialStore(File(folder, "source"), SavedSource.serializer())) },
                    diaryForm = diary.formOpen,
                ) { DailyScreen(diary) }
            }
        }
    }
}

private enum class Tab(val label: String, val icon: Int) {
    LIVE("Canlı", R.drawable.ic_live),
    DAILY("Günlük", R.drawable.ic_daily),
}

/** Canlı sensör verisi ile günlük ayrı sekmelerdedir; birbirine karışmaz. */
@Composable
fun MainScreen(live: LiveViewModel, diaryForm: Boolean = false, daily: @Composable () -> Unit) {
    var tab by rememberSaveable { mutableStateOf(if (live.login != null) Tab.LIVE else Tab.DAILY) }
    val states = rememberSaveableStateHolder()
    // Form açıkken sekmeler gizlenir; klavyeye yer kalır.
    val showTabs = if (tab == Tab.LIVE) !live.signingIn else !diaryForm
    Column {
        Box(Modifier.weight(1f).then(if (showTabs) Modifier.consumeWindowInsets(WindowInsets.navigationBars) else Modifier)) {
            states.SaveableStateProvider(tab) { if (tab == Tab.LIVE) LiveScreen(live) else daily() }
        }
        if (showTabs) NavigationBar {
            Tab.entries.forEach {
                NavigationBarItem(
                    selected = tab == it, onClick = { tab = it },
                    icon = { Icon(painterResource(it.icon), contentDescription = null) }, label = { Text(it.label) },
                )
            }
        }
    }
}
