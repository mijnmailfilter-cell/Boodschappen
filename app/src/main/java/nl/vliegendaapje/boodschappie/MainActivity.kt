package nl.vliegendaapje.boodschappie

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import nl.vliegendaapje.boodschappie.ui.MODE_SHOP
import nl.vliegendaapje.boodschappie.ui.MODE_TODO
import nl.vliegendaapje.boodschappie.ui.TodoScreen
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import nl.vliegendaapje.boodschappie.ui.BoodschappieTheme
import nl.vliegendaapje.boodschappie.ui.MainScreen
import nl.vliegendaapje.boodschappie.ui.OnboardingScreen
import nl.vliegendaapje.boodschappie.ui.SettingsScreen
import nl.vliegendaapje.boodschappie.widget.Notifier
import nl.vliegendaapje.boodschappie.widget.SyncWorker
import nl.vliegendaapje.boodschappie.widget.WidgetRefresher

/** Door de widgets gevraagde modus ("shop" of "todo"). */
val requestedMode = mutableStateOf<String?>(null)
const val KEY_MODE = "mode"
const val EXTRA_MODE = "mode"

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        intent?.getStringExtra(EXTRA_MODE)?.let { requestedMode.value = it }
        enableEdgeToEdge()
        Notifier.ensureChannel(this)
        SyncWorker.schedule(this)
        setContent { BoodschappieTheme { App() } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        intent.getStringExtra(EXTRA_MODE)?.let { requestedMode.value = it }
    }

    override fun onResume() {
        super.onResume()
        SyncWorker.markSeen(this)
    }

    override fun onPause() {
        super.onPause()
        SyncWorker.markSeen(this)
        WidgetRefresher.refreshSoon(this)
    }
}

@Composable
fun App(vm: MainViewModel = viewModel(), todoVm: TodoViewModel = viewModel()) {
    val household by vm.household.collectAsStateWithLifecycle()
    var showSettings by rememberSaveable { mutableStateOf(false) }
    val code = household
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("boodschappie", Context.MODE_PRIVATE) }
    var mode by remember { mutableStateOf(prefs.getString(KEY_MODE, MODE_SHOP) ?: MODE_SHOP) }
    val requested by requestedMode
    LaunchedEffect(requested) {
        requested?.let { mode = it; prefs.edit().putString(KEY_MODE, it).apply(); requestedMode.value = null }
    }
    val setMode: (String) -> Unit = { m -> mode = m; prefs.edit().putString(KEY_MODE, m).apply() }

    when {
        code == null -> OnboardingScreen(vm)
        showSettings -> {
            BackHandler { showSettings = false }
            SettingsScreen(
                vm = vm,
                todoVm = todoVm,
                code = code,
                onBack = { showSettings = false },
                onLeave = { showSettings = false; vm.leave() },
            )
        }
        mode == MODE_TODO -> TodoScreen(todoVm, mode, setMode, onOpenSettings = { showSettings = true })
        else -> MainScreen(vm, mode, setMode, onOpenSettings = { showSettings = true })
    }
}
