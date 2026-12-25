package nl.vliegendaapje.boodschappie

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import nl.vliegendaapje.boodschappie.data.ALL
import nl.vliegendaapje.boodschappie.data.TodoDates
import nl.vliegendaapje.boodschappie.ui.BoodschappieTheme
import nl.vliegendaapje.boodschappie.ui.ListeningBar
import nl.vliegendaapje.boodschappie.ui.pickDate
import nl.vliegendaapje.boodschappie.ui.rememberVoiceInput
import nl.vliegendaapje.boodschappie.widget.WidgetRefresher

/** Klein invoervenster voor een to-do (vanaf de to-do-widget). */
class QuickTodoActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val voice = intent.getBooleanExtra(EXTRA_VOICE, false)
        val list = intent.getStringExtra(EXTRA_LIST)?.takeIf { it != ALL }
        setContent {
            BoodschappieTheme { QuickTodoScreen(voice, list, onClose = { finish() }) }
        }
    }

    override fun onPause() {
        super.onPause()
        WidgetRefresher.refreshSoon(this, 800)
        WidgetRefresher.refreshSoon(this, 3500)
    }

    companion object {
        const val EXTRA_VOICE = "voice"
        const val EXTRA_LIST = "list"
    }
}

@Composable
private fun QuickTodoScreen(startVoice: Boolean, listCode: String?, onClose: () -> Unit) {
    val vm: TodoViewModel = viewModel()
    val lists by vm.lists.collectAsStateWithLifecycle()
    @Suppress("UNUSED_VARIABLE") val items by vm.items.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val keyboard = LocalSoftwareKeyboardController.current
    val focus = remember { FocusRequester() }

    var target by rememberSaveable { mutableStateOf(listCode) }
    var text by rememberSaveable { mutableStateOf("") }
    var high by rememberSaveable { mutableStateOf(false) }
    var due by rememberSaveable { mutableStateOf(TodoDates.NONE) }
    var voiceStarted by rememberSaveable { mutableStateOf(false) }
    val added = remember { mutableStateListOf<String>() }
    var typed by remember { mutableStateOf(false) }

    LaunchedEffect(target) { vm.quickTarget = target }
    val shownTarget = target?.takeIf { t -> lists.any { it.code == t } } ?: vm.effectiveTarget()

    fun addNow(t: String) {
        val title = TodoDates.parse(t).title
        scope.launch {
            vm.awaitReady()
            vm.addText(t, high, due)
            added += title
        }
    }

    val (voice, beginVoice) = rememberVoiceInput { spoken ->
        addNow(spoken)
        if (startVoice && !typed) scope.launch { delay(1600); onClose() }
    }

    LaunchedEffect(voice.listening, voice.error) {
        if (startVoice && voiceStarted && !voice.listening) {
            delay(700)
            if (added.isEmpty() && !voice.listening) runCatching { focus.requestFocus(); keyboard?.show() }
        }
    }
    LaunchedEffect(Unit) {
        if (startVoice && !voiceStarted) {
            voiceStarted = true
            beginVoice()
        } else if (!startVoice) {
            delay(150)
            runCatching { focus.requestFocus(); keyboard?.show() }
        }
    }

    fun submit() {
        val t = text.trim()
        if (t.isEmpty()) return
        typed = true
        text = ""
        addNow(t)
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.35f))
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { onClose() },
        contentAlignment = Alignment.BottomCenter,
    ) {
        Surface(
            shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
            color = MaterialTheme.colorScheme.surfaceContainer,
            modifier = Modifier.fillMaxWidth()
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { },
        ) {
            Column(Modifier.navigationBarsPadding().imePadding().padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("✅  Nieuwe taak", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    TextButton(onClick = onClose) { Text("Klaar") }
                }
                if (added.isNotEmpty()) {
                    Text("✓ " + added.joinToString(", "), color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(bottom = 8.dp))
                }
                voice.error?.let {
                    Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(bottom = 6.dp))
                }
                if (lists.size > 1) {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(bottom = 6.dp)) {
                        items(lists, key = { it.code }) { l ->
                            FilterChip(selected = l.code == shownTarget, onClick = { target = l.code }, label = { Text(l.name) })
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    FilterChip(selected = high, onClick = { high = !high }, label = { Text(if (high) "🔥 Hoog" else "Laag") })
                    val today = TodoDates.today()
                    FilterChip(selected = due == today, onClick = { due = if (due == today) TodoDates.NONE else today }, label = { Text("Vandaag") })
                    FilterChip(selected = due == today + 1, onClick = { due = if (due == today + 1) TodoDates.NONE else today + 1 }, label = { Text("Morgen") })
                    FilterChip(
                        selected = due >= 0 && due != today && due != today + 1,
                        onClick = { pickDate(context, due) { due = it } },
                        leadingIcon = { Icon(Icons.Filled.DateRange, null, Modifier.size(16.dp)) },
                        label = { Text(if (due >= 0 && due != today && due != today + 1) TodoDates.label(due) else "Datum") },
                    )
                }
                if (voice.listening) {
                    ListeningBar(voice, Modifier.padding(top = 8.dp))
                } else Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 8.dp)) {
                    TextField(
                        value = text,
                        onValueChange = { text = it },
                        placeholder = { Text("Wat moet er gebeuren?") },
                        singleLine = true,
                        shape = RoundedCornerShape(28.dp),
                        colors = TextFieldDefaults.colors(
                            focusedIndicatorColor = Color.Transparent,
                            unfocusedIndicatorColor = Color.Transparent,
                            focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLowest,
                            unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLowest,
                        ),
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { submit() }),
                        modifier = Modifier.weight(1f).focusRequester(focus),
                    )
                    Spacer(Modifier.width(8.dp))
                    FilledTonalIconButton(onClick = { keyboard?.hide(); beginVoice() }, modifier = Modifier.size(50.dp)) { Text("🎤", fontSize = 20.sp) }
                    Spacer(Modifier.width(6.dp))
                    FilledIconButton(onClick = { submit() }, enabled = text.isNotBlank(), modifier = Modifier.size(50.dp)) { Icon(Icons.Filled.Add, "Toevoegen") }
                }
            }
        }
    }
}
