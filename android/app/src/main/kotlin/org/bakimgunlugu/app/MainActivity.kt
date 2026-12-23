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

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MaterialTheme(colorScheme = lightColorScheme()) {
                MainScreen(viewModel { LiveViewModel(CredentialStore(File(applicationContext.noBackupFilesDir, "source"))) }) {
                    DailyScreen(viewModel())
                }
            }
        }
    }
}

private enum class Tab(val label: String, val icon: Int) {
    LIVE("Canlı", R.drawable.ic_live),
    DAILY("Günlük", R.drawable.ic_daily),
}

/** Gerçek sensör verisi ile sentetik günlük ayrı sekmelerdedir; birbirine karışmaz. */
@Composable
fun MainScreen(live: LiveViewModel, daily: @Composable () -> Unit) {
    var tab by rememberSaveable { mutableStateOf(if (live.login != null) Tab.LIVE else Tab.DAILY) }
    val states = rememberSaveableStateHolder()
    // Giriş formu açıkken sekmeler gizlenir; klavyeye yer kalır.
    val showTabs = tab != Tab.LIVE || !live.signingIn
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
