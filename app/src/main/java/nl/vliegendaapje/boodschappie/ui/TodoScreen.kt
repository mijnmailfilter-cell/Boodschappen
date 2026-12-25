package nl.vliegendaapje.boodschappie.ui

import android.app.DatePickerDialog
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import nl.vliegendaapje.boodschappie.TodoViewModel
import nl.vliegendaapje.boodschappie.data.ALL
import nl.vliegendaapje.boodschappie.data.Codes
import nl.vliegendaapje.boodschappie.data.Todo
import nl.vliegendaapje.boodschappie.data.TodoDates
import nl.vliegendaapje.boodschappie.data.TodoList
import nl.vliegendaapje.boodschappie.data.TodoImport
import androidx.compose.ui.platform.LocalClipboardManager
import java.time.LocalDate

// ---------------------------------------------------------------- wissel Boodschappen / To-do

const val MODE_SHOP = "shop"
const val MODE_TODO = "todo"

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ModeSwitch(mode: String, onMode: (String) -> Unit) {
    SingleChoiceSegmentedButtonRow {
        SegmentedButton(
            selected = mode == MODE_SHOP,
            onClick = { onMode(MODE_SHOP) },
            shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2),
            icon = {},
        ) { Text("🛒 Boodschappen", maxLines = 1, softWrap = false, style = MaterialTheme.typography.labelLarge) }
        SegmentedButton(
            selected = mode == MODE_TODO,
            onClick = { onMode(MODE_TODO) },
            shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2),
            icon = {},
        ) { Text("✅ To-do", maxLines = 1, softWrap = false, style = MaterialTheme.typography.labelLarge) }
    }
}

private sealed interface TodoDialog {
    data object New : TodoDialog
    data object Join : TodoDialog
    data class Share(val list: TodoList) : TodoDialog
    data object ShareChooser : TodoDialog
    data object Paste : TodoDialog
    data class Rename(val list: TodoList) : TodoDialog
    data class Delete(val list: TodoList) : TodoDialog
    data class Leave(val list: TodoList) : TodoDialog
}

fun pickDate(context: Context, current: Long, onPicked: (Long) -> Unit) {
    val d = if (current >= 0) LocalDate.ofEpochDay(current) else LocalDate.now()
    DatePickerDialog(context, { _, y, m, day -> onPicked(LocalDate.of(y, m + 1, day).toEpochDay()) }, d.year, d.monthValue - 1, d.dayOfMonth).show()
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TodoScreen(vm: TodoViewModel, mode: String, onMode: (String) -> Unit, onOpenSettings: () -> Unit) {
    val lists by vm.lists.collectAsStateWithLifecycle()
    val items by vm.items.collectAsStateWithLifecycle()
    val selectedRaw by vm.selected.collectAsStateWithLifecycle()
    val addTarget by vm.addTarget.collectAsStateWithLifecycle()
    val message by vm.message.collectAsStateWithLifecycle()
    val context = LocalContext.current

    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    var editing by remember { mutableStateOf<Todo?>(null) }
    var dialog by remember { mutableStateOf<TodoDialog?>(null) }
    var menuOpen by remember { mutableStateOf(false) }

    LaunchedEffect(message) {
        message?.let { snackbar.showSnackbar(it); vm.message.value = null }
    }

    val selected = if (selectedRaw == ALL || lists.any { it.code == selectedRaw }) selectedRaw else ALL
    val selectedList = lists.firstOrNull { it.code == selected }
    val names = remember(lists) { lists.associate { it.code to it.name } }
    val target = if (selected != ALL) selected else addTarget?.takeIf { t -> lists.any { it.code == t } } ?: lists.firstOrNull()?.code

    val visible = if (selected == ALL) items else items.filter { it.listCode == selected }
    // tijdelijke volgorde tijdens het slepen (tot de server de nieuwe volgorde terugmeldt)
    val override = remember { mutableStateMapOf<String, Double>() }
    var dragging by remember { mutableStateOf(false) }
    LaunchedEffect(items) { if (!dragging) override.clear() }
    val high = TodoDates.arrange(visible.filter { !it.done && it.high }, override)
    val low = TodoDates.arrange(visible.filter { !it.done && !it.high }, override)
    val highState = rememberUpdatedState(high)
    val lowState = rememberUpdatedState(low)
    val haptic = LocalHapticFeedback.current
    val listState = rememberLazyListState()
    val reorder = rememberReorderableLazyListState(listState) { from, to ->
        val fromId = from.key as? String ?: return@rememberReorderableLazyListState
        val toId = to.key as? String ?: return@rememberReorderableLazyListState
        val section = listOf(highState.value, lowState.value).firstOrNull { sec -> sec.any { it.id == fromId } }
            ?: return@rememberReorderableLazyListState
        val free = section.filter { it.due < 0 }
        val fi = free.indexOfFirst { it.id == fromId }
        val ti = free.indexOfFirst { it.id == toId }
        if (fi < 0 || ti < 0) return@rememberReorderableLazyListState
        val moved = free.toMutableList().apply { add(ti, removeAt(fi)) }
        moved.forEachIndexed { i, t -> override[t.id] = i.toDouble() }
    }
    fun persistOrder(t: Todo) {
        val section = if (t.high) highState.value else lowState.value
        vm.saveOrder(section.filter { it.due < 0 })
    }
    val done = visible.filter { it.done }.sortedByDescending { it.doneAt }
    val showTag = selected == ALL && lists.size > 1

    fun undoable(text: String, undo: () -> Unit) {
        scope.launch {
            snackbar.currentSnackbarData?.dismiss()
            if (snackbar.showSnackbar(text, "Ongedaan maken", duration = SnackbarDuration.Short) == SnackbarResult.ActionPerformed) undo()
        }
    }

    fun deleteWithUndo(t: Todo) {
        vm.delete(t); undoable("\"${t.title}\" verwijderd") { vm.restore(t) }
    }

    fun clearDone() {
        val gone = done
        if (gone.isEmpty()) return
        vm.clearDone(gone)
        undoable("${gone.size} afgeronde ${if (gone.size == 1) "taak" else "taken"} gewist") { vm.restoreAll(gone) }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                title = { ModeSwitch(mode, onMode) },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
                actions = {
                    Box {
                        IconButton(onClick = { menuOpen = true }) { Icon(Icons.Filled.MoreVert, "Menu") }
                        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                            DropdownMenuItem(text = { Text("Nieuwe to-do-lijst") }, onClick = { menuOpen = false; dialog = TodoDialog.New })
                            DropdownMenuItem(text = { Text("Meedoen met een code") }, onClick = { menuOpen = false; dialog = TodoDialog.Join })
                            DropdownMenuItem(text = { Text("Lijst plakken…") }, onClick = { menuOpen = false; dialog = TodoDialog.Paste })
                            if (selectedList == null && lists.isNotEmpty()) {
                                DropdownMenuItem(text = { Text("Lijst delen…") }, onClick = {
                                    menuOpen = false
                                    dialog = if (lists.size == 1) TodoDialog.Share(lists[0]) else TodoDialog.ShareChooser
                                })
                            }
                            if (selectedList != null) {
                                HorizontalDivider()
                                DropdownMenuItem(text = { Text("\"${selectedList.name}\" delen") }, onClick = { menuOpen = false; dialog = TodoDialog.Share(selectedList) })
                                DropdownMenuItem(text = { Text("Hernoemen") }, onClick = { menuOpen = false; dialog = TodoDialog.Rename(selectedList) })
                                DropdownMenuItem(text = { Text("Lijst verlaten") }, onClick = { menuOpen = false; dialog = TodoDialog.Leave(selectedList) })
                                DropdownMenuItem(text = { Text("Lijst verwijderen") }, onClick = { menuOpen = false; dialog = TodoDialog.Delete(selectedList) })
                            }
                            HorizontalDivider()
                            DropdownMenuItem(text = { Text("Afgeronde taken wissen") }, enabled = done.isNotEmpty(), onClick = { menuOpen = false; clearDone() })
                        }
                    }
                    IconButton(onClick = onOpenSettings) { Icon(Icons.Filled.Settings, "Instellingen") }
                },
            )
        },
        bottomBar = {
            if (lists.isNotEmpty()) {
                TodoAddBar(
                    lists = lists,
                    selected = selected,
                    target = target,
                    onAdd = { text, h, d -> vm.addText(text, h, d) },
                    onTarget = vm::setTarget,
                )
            }
        },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            if (lists.isEmpty()) {
                TodoWelcome(onNew = { dialog = TodoDialog.New }, onJoin = { dialog = TodoDialog.Join })
                return@Column
            }
            LazyRow(
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                item(key = ALL) {
                    val n = items.count { !it.done }
                    FilterChip(selected = selected == ALL, onClick = { vm.select(ALL) }, label = { Text(if (n > 0) "Alles · $n" else "Alles") })
                }
                items(lists, key = { it.code }) { l ->
                    val n = items.count { it.listCode == l.code && !it.done }
                    val shared = if (l.members.size > 1) " 👥" else ""
                    FilterChip(
                        selected = selected == l.code,
                        onClick = { vm.select(l.code) },
                        label = { Text((if (n > 0) "${l.name} · $n" else l.name) + shared) },
                    )
                }
                item(key = "__new__") {
                    AssistChip(onClick = { dialog = TodoDialog.New }, label = { Text("Lijst") }, leadingIcon = { Icon(Icons.Filled.Add, null, Modifier.size(18.dp)) })
                }
            }

            if (visible.isEmpty()) {
                Column(
                    Modifier.weight(1f).fillMaxWidth().padding(32.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Text("🎉", fontSize = 60.sp)
                    Spacer(Modifier.height(10.dp))
                    Text("Niks te doen", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "Typ hieronder een taak. Tip: begin met ! voor hoge prioriteit, of zet er \"morgen\" of \"vrijdag\" achter voor een deadline.",
                        textAlign = TextAlign.Center,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                return@Column
            }

            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = 20.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                fun section(key: String, title: String, list: List<Todo>, accent: Boolean) {
                    if (list.isEmpty()) return
                    item(key = key) {
                        SectionHeader(title, list.size, accent, Modifier.animateItem())
                    }
                    itemsIndexed(list, key = { _, t -> t.id }) { i, t ->
                        ReorderableItem(reorder, key = t.id, enabled = t.due < 0) { isDragging ->
                            val elevation by animateDpAsState(if (isDragging) 10.dp else 0.dp, label = "drag")
                            val shape = groupShape(i, list.size)
                            val handle = if (t.due < 0) Modifier.draggableHandle(
                                onDragStarted = {
                                    dragging = true
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                },
                                onDragStopped = {
                                    dragging = false
                                    persistOrder(t)
                                },
                            ) else null
                            TodoSwipeRow(
                                todo = t,
                                listName = if (showTag) names[t.listCode] else null,
                                shape = shape,
                                onToggle = { vm.toggle(t) },
                                onEdit = { editing = t },
                                onDelete = { deleteWithUndo(t) },
                                handle = handle,
                                modifier = Modifier.shadow(elevation, shape),
                            )
                        }
                    }
                }
                section("h_high", "🔥  Hoge prioriteit", high, true)
                section("h_low", "📋  Lage prioriteit", low, false)
                if (done.isNotEmpty()) {
                    item(key = "h_done") {
                        Row(
                            Modifier.animateItem().fillMaxWidth().padding(start = 6.dp, top = 20.dp, bottom = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                "✓  Gedaan (${done.size})",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.weight(1f),
                            )
                            IconButton(onClick = { clearDone() }) {
                                Icon(Icons.Filled.Delete, "Afgeronde taken wissen", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                    itemsIndexed(done, key = { _, t -> t.id }) { i, t ->
                        TodoSwipeRow(
                            todo = t,
                            listName = if (showTag) names[t.listCode] else null,
                            shape = groupShape(i, done.size),
                            onToggle = { vm.toggle(t) },
                            onEdit = { editing = t },
                            onDelete = { deleteWithUndo(t) },
                            modifier = Modifier.animateItem(),
                        )
                    }
                }
            }
        }
    }

    editing?.let { t ->
        TodoEditSheet(
            todo = t,
            lists = lists,
            onDismiss = { editing = null },
            onSave = { title, h, d, code -> vm.save(t, title, h, d, code); editing = null },
            onDelete = { editing = null; deleteWithUndo(t) },
        )
    }

    when (val d = dialog) {
        TodoDialog.New -> NameDialog(
            title = "Nieuwe to-do-lijst",
            initial = "",
            confirm = "Maken",
            placeholder = "Bijv. Huis of Verhuizing",
            message = "Elke to-do-lijst krijgt een eigen code. Zo kun je hem met andere mensen delen dan je boodschappen.",
            onConfirm = { vm.createList(it); dialog = null },
            onDismiss = { dialog = null },
        )
        TodoDialog.Join -> JoinDialog(onJoin = { vm.join(it); dialog = null }, onDismiss = { dialog = null })
        is TodoDialog.Share -> ShareDialog(d.list, context, onDismiss = { dialog = null })
        TodoDialog.Paste -> PasteDialog(
            lists = lists,
            initialTarget = target,
            onAdd = { lines, code -> vm.addMany(lines, code); dialog = null },
            onDismiss = { dialog = null },
        )
        TodoDialog.ShareChooser -> AlertDialog(
            onDismissRequest = { dialog = null },
            title = { Text("Welke lijst wil je delen?") },
            text = {
                Column {
                    lists.forEach { l ->
                        ListItem(
                            headlineContent = { Text(l.name) },
                            supportingContent = { Text("Code " + Codes.pretty(l.code)) },
                            modifier = Modifier.combinedClickableCompat { dialog = TodoDialog.Share(l) },
                        )
                    }
                }
            },
            confirmButton = { TextButton(onClick = { dialog = null }) { Text("Sluiten") } },
        )
        is TodoDialog.Rename -> NameDialog(
            title = "Lijst hernoemen", initial = d.list.name, confirm = "Opslaan",
            onConfirm = { vm.rename(d.list.code, it); dialog = null }, onDismiss = { dialog = null },
        )
        is TodoDialog.Leave -> ConfirmDialog(
            title = "\"${d.list.name}\" verlaten?",
            text = "De lijst verdwijnt van jouw telefoon; de anderen houden hem. Met de code (${Codes.pretty(d.list.code)}) kun je later weer meedoen.",
            confirm = "Verlaten",
            onConfirm = { vm.leave(d.list.code); dialog = null },
            onDismiss = { dialog = null },
        )
        is TodoDialog.Delete -> ConfirmDialog(
            title = "\"${d.list.name}\" verwijderen?",
            text = "De lijst en alle taken erop worden voor iedereen verwijderd. Wil je hem alleen bij jezelf weghalen, kies dan \"Lijst verlaten\".",
            confirm = "Verwijderen",
            onConfirm = { vm.deleteList(d.list.code); dialog = null },
            onDismiss = { dialog = null },
        )
        null -> Unit
    }
}

@Composable
private fun TodoWelcome(onNew: () -> Unit, onJoin: () -> Unit) {
    Column(
        Modifier.fillMaxSize().padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text("✅", fontSize = 64.sp)
        Spacer(Modifier.height(12.dp))
        Text("To-do-lijsten", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(8.dp))
        Text(
            "Maak een lijst en deel hem met wie je wilt. Elke lijst heeft een eigen code, dus je kunt bijvoorbeeld een klussenlijst met iemand anders delen dan je boodschappen.",
            textAlign = TextAlign.Center,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(28.dp))
        Button(onClick = onNew, modifier = Modifier.fillMaxWidth().height(54.dp)) { Text("Nieuwe to-do-lijst") }
        Spacer(Modifier.height(10.dp))
        OutlinedButton(onClick = onJoin, modifier = Modifier.fillMaxWidth().height(54.dp)) { Text("Ik heb een code") }
    }
}

@Composable
private fun SectionHeader(title: String, count: Int, accent: Boolean, modifier: Modifier = Modifier) {
    Row(
        modifier.fillMaxWidth().padding(start = 6.dp, end = 10.dp, top = 16.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            title,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = if (accent) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.primary,
            modifier = Modifier.weight(1f),
        )
        Text("$count", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

// ---------------------------------------------------------------- rij

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TodoSwipeRow(
    todo: Todo,
    listName: String?,
    shape: Shape,
    onToggle: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
    handle: Modifier? = null,
) {
    val currentDelete by rememberUpdatedState(onDelete)
    val state = rememberSwipeToDismissBoxState(
        confirmValueChange = { v -> if (v == SwipeToDismissBoxValue.EndToStart) { currentDelete(); true } else false },
    )
    SwipeToDismissBox(
        state = state,
        modifier = modifier,
        enableDismissFromStartToEnd = false,
        backgroundContent = {
            Box(
                Modifier.fillMaxSize().clip(shape).background(MaterialTheme.colorScheme.errorContainer).padding(horizontal = 22.dp),
                contentAlignment = Alignment.CenterEnd,
            ) { Icon(Icons.Filled.Delete, "Verwijderen", tint = MaterialTheme.colorScheme.onErrorContainer) }
        },
    ) { TodoRow(todo, listName, shape, onToggle, onEdit, handle) }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun TodoRow(todo: Todo, listName: String?, shape: Shape, onToggle: () -> Unit, onEdit: () -> Unit, handle: Modifier? = null) {
    val cs = MaterialTheme.colorScheme
    val overdue = TodoDates.overdue(todo)
    val today = TodoDates.dueToday(todo)
    Surface(shape = shape, color = cs.surfaceContainerLowest, modifier = Modifier.fillMaxWidth()) {
        Row(
            Modifier
                .combinedClickable(onClick = onToggle, onLongClick = onEdit)
                .heightIn(min = 58.dp)
                .padding(start = 14.dp, end = 12.dp, top = 9.dp, bottom = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CheckDot(todo.done)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    todo.title,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = if (todo.done) FontWeight.Normal else FontWeight.Medium,
                    textDecoration = if (todo.done) TextDecoration.LineThrough else null,
                    color = if (todo.done) cs.onSurface.copy(alpha = 0.45f) else cs.onSurface,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
                if (todo.due >= 0 || listName != null) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 3.dp)) {
                        if (todo.due >= 0) {
                            val bg = when {
                                todo.done -> cs.surfaceVariant.copy(alpha = 0.5f)
                                overdue -> cs.errorContainer
                                today -> cs.tertiaryContainer
                                else -> cs.secondaryContainer
                            }
                            Surface(color = bg, shape = RoundedCornerShape(8.dp)) {
                                Text(
                                    (if (overdue) "⚠ " else "📅 ") + TodoDates.label(todo.due),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (overdue) cs.onErrorContainer else cs.onSurface.copy(alpha = if (todo.done) 0.5f else 0.85f),
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                )
                            }
                            Spacer(Modifier.width(8.dp))
                        }
                        if (listName != null) {
                            Text(listName, style = MaterialTheme.typography.labelSmall, color = cs.primary)
                        }
                    }
                }
            }
            if (todo.initial.isNotEmpty()) {
                Spacer(Modifier.width(8.dp))
                InitialBubble(todo.initial, todo.byName, faded = todo.done)
            }
            if (handle != null) {
                Spacer(Modifier.width(4.dp))
                Icon(
                    Icons.Filled.Menu,
                    contentDescription = "Verschuiven",
                    tint = cs.onSurfaceVariant.copy(alpha = 0.7f),
                    modifier = handle.size(40.dp).padding(8.dp),
                )
            }
        }
    }
}

// ---------------------------------------------------------------- invoerbalk

@Composable
private fun TodoAddBar(
    lists: List<TodoList>,
    selected: String,
    target: String?,
    onAdd: (String, Boolean, Long) -> Unit,
    onTarget: (String) -> Unit,
) {
    val context = LocalContext.current
    var text by rememberSaveable { mutableStateOf("") }
    var high by rememberSaveable { mutableStateOf(false) }
    var due by rememberSaveable { mutableStateOf(TodoDates.NONE) }
    val (voice, startVoice) = rememberVoiceInput { spoken -> onAdd(spoken, high, due) }

    fun submit() {
        if (text.isBlank()) return
        onAdd(text, high, due)
        text = ""; due = TodoDates.NONE; high = false
    }

    Surface(color = MaterialTheme.colorScheme.surfaceContainer, shadowElevation = 12.dp) {
        Column(Modifier.navigationBarsPadding().imePadding()) {
            voice.error?.let { msg ->
                LaunchedEffect(msg) { kotlinx.coroutines.delay(3000); voice.error = null }
                Text(msg, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(start = 20.dp, top = 8.dp))
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.padding(start = 12.dp, end = 12.dp, top = 8.dp),
            ) {
                FilterChip(
                    selected = high,
                    onClick = { high = !high },
                    label = { Text(if (high) "🔥 Hoog" else "Laag") },
                )
                FilterChip(
                    selected = due >= 0,
                    onClick = { pickDate(context, due) { due = it } },
                    leadingIcon = { Icon(Icons.Filled.DateRange, null, Modifier.size(16.dp)) },
                    label = { Text(if (due >= 0) TodoDates.label(due) else "Deadline") },
                )
                if (due >= 0) {
                    TextButton(onClick = { due = TodoDates.NONE }, contentPadding = PaddingValues(horizontal = 6.dp)) { Text("Geen") }
                }
            }
            if (selected == ALL && lists.size > 1) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 16.dp, top = 4.dp)) {
                    Text("Naar:", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    LazyRow(contentPadding = PaddingValues(horizontal = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(lists, key = { it.code }) { l ->
                            FilterChip(
                                selected = l.code == target,
                                onClick = { onTarget(l.code) },
                                label = { Text(l.name, style = MaterialTheme.typography.labelMedium) },
                                modifier = Modifier.height(30.dp),
                            )
                        }
                    }
                }
            }
            if (voice.listening) {
                ListeningBar(voice, Modifier.padding(horizontal = 12.dp, vertical = 10.dp))
            } else Row(Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                TextField(
                    value = text,
                    onValueChange = { text = it },
                    placeholder = { Text("Nieuwe taak…  (bv. ! huur betalen vrijdag)", maxLines = 1, overflow = TextOverflow.Ellipsis) },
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
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(8.dp))
                if (text.isBlank()) {
                    FilledTonalIconButton(onClick = startVoice, modifier = Modifier.size(54.dp)) { Text("🎤", fontSize = 22.sp) }
                } else {
                    FilledIconButton(onClick = { submit() }, modifier = Modifier.size(54.dp)) { Icon(Icons.Filled.Add, "Toevoegen") }
                }
            }
        }
    }
}

// ---------------------------------------------------------------- bewerken

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun TodoEditSheet(
    todo: Todo,
    lists: List<TodoList>,
    onDismiss: () -> Unit,
    onSave: (String, Boolean, Long, String) -> Unit,
    onDelete: () -> Unit,
) {
    val context = LocalContext.current
    var title by remember(todo.id) { mutableStateOf(todo.title) }
    var high by remember(todo.id) { mutableStateOf(todo.high) }
    var due by remember(todo.id) { mutableStateOf(todo.due) }
    var code by remember(todo.id) { mutableStateOf(todo.listCode) }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val today = TodoDates.today()

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 28.dp)) {
            OutlinedTextField(
                value = title,
                onValueChange = { title = it },
                label = { Text("Taak") },
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                modifier = Modifier.fillMaxWidth(),
            )
            EditTitle("Prioriteit")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = high, onClick = { high = true }, label = { Text("🔥 Hoog") })
                FilterChip(selected = !high, onClick = { high = false }, label = { Text("Laag") })
            }
            EditTitle("Deadline")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = due < 0, onClick = { due = TodoDates.NONE }, label = { Text("Geen") })
                FilterChip(selected = due == today, onClick = { due = today }, label = { Text("Vandaag") })
                FilterChip(selected = due == today + 1, onClick = { due = today + 1 }, label = { Text("Morgen") })
                FilterChip(selected = due == today + 7, onClick = { due = today + 7 }, label = { Text("Over een week") })
                FilterChip(
                    selected = due >= 0 && due != today && due != today + 1 && due != today + 7,
                    onClick = { pickDate(context, due) { due = it } },
                    leadingIcon = { Icon(Icons.Filled.DateRange, null, Modifier.size(16.dp)) },
                    label = { Text(if (due >= 0 && due != today && due != today + 1 && due != today + 7) TodoDates.label(due) else "Kies datum") },
                )
            }
            if (lists.size > 1) {
                EditTitle("Lijst")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    lists.forEach { l -> FilterChip(selected = code == l.code, onClick = { code = l.code }, label = { Text(l.name) }) }
                }
            }
            if (todo.byName.isNotBlank()) {
                Text(
                    "Toegevoegd door ${todo.byName}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 16.dp),
                )
            }
            Spacer(Modifier.height(24.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onDelete, colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)) {
                    Icon(Icons.Filled.Delete, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Verwijderen")
                }
                Spacer(Modifier.weight(1f))
                Button(onClick = { onSave(title, high, due, code) }, modifier = Modifier.height(48.dp)) { Text("Opslaan") }
            }
        }
    }
}

@Composable
private fun EditTitle(text: String) {
    Text(text, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 20.dp, bottom = 8.dp))
}

// ---------------------------------------------------------------- delen / meedoen

fun shareTodoList(context: Context, list: TodoList) {
    val pretty = Codes.pretty(list.code)
    val send = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_TEXT, "Doe mee met mijn to-do-lijst \"${list.name}\" in de app Lijstjes! Kies bij To-do \"Meedoen met een code\" en vul in: $pretty")
    }
    context.startActivity(Intent.createChooser(send, "Code delen"))
}

private fun Modifier.combinedClickableCompat(onClick: () -> Unit): Modifier =
    this.then(Modifier.clickable(onClick = onClick))

@Composable
private fun ShareDialog(list: TodoList, context: Context, onDismiss: () -> Unit) {
    val pretty = Codes.pretty(list.code)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("\"${list.name}\" delen") },
        text = {
            Column {
                Text("Wie mee wil doen, kiest in Lijstjes bij To-do \"Meedoen met een code\" en vult in:")
                Spacer(Modifier.height(12.dp))
                Text(pretty, fontFamily = FontFamily.Monospace, fontSize = 30.sp, fontWeight = FontWeight.Bold, letterSpacing = 3.sp)
                Spacer(Modifier.height(8.dp))
                Text(
                    if (list.members.size > 1) "Deze lijst wordt nu gedeeld door ${list.members.size} personen." else "Je bent nu nog de enige op deze lijst.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { shareTodoList(context, list); onDismiss() }) { Icon(Icons.Filled.Share, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Delen") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Sluiten") } },
    )
}

@Composable
private fun PasteDialog(
    lists: List<TodoList>,
    initialTarget: String?,
    onAdd: (List<TodoImport.Line>, String?) -> Unit,
    onDismiss: () -> Unit,
) {
    val clipboard = LocalClipboardManager.current
    var text by remember {
        val clip = clipboard.getText()?.text.orEmpty()
        mutableStateOf(if (clip.lines().count { it.isNotBlank() } >= 2) clip else "")
    }
    var target by remember { mutableStateOf(initialTarget) }
    val lines = remember(text) { TodoImport.parse(text) }
    val highCount = lines.count { it.high }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Lijst plakken") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    "Plak een lijstje: elke regel wordt een taak. Een kopje als \"Prioriteit:\" maakt wat eronder staat hoog, \"Niet prioriteit:\" maakt het laag.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    placeholder = { Text("Prioriteit:\n- …\n\nNiet prioriteit:\n- …") },
                    minLines = 6,
                    maxLines = 12,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (lines.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "🔥 $highCount hoog  ·  📋 ${lines.size - highCount} laag",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                if (lists.size > 1) {
                    Spacer(Modifier.height(10.dp))
                    Text("Naar lijst:", style = MaterialTheme.typography.labelMedium)
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(lists, key = { it.code }) { l ->
                            FilterChip(selected = target == l.code, onClick = { target = l.code }, label = { Text(l.name) })
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onAdd(lines, target) }, enabled = lines.isNotEmpty()) {
                Text(if (lines.isEmpty()) "Toevoegen" else "${lines.size} toevoegen")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Annuleren") } },
    )
}

@Composable
private fun JoinDialog(onJoin: (String) -> Unit, onDismiss: () -> Unit) {
    var code by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Meedoen met een to-do-lijst") },
        text = {
            Column {
                Text("Vul de code in die je hebt gekregen.")
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = code,
                    onValueChange = { code = Codes.typing(it) },
                    placeholder = { Text("ABCD-EFGH") },
                    singleLine = true,
                    textStyle = MaterialTheme.typography.titleLarge.copy(fontFamily = FontFamily.Monospace, letterSpacing = 2.sp),
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { if (Codes.clean(code).length == 8) onJoin(code) }),
                )
            }
        },
        confirmButton = { TextButton(onClick = { onJoin(code) }, enabled = Codes.clean(code).length == 8) { Text("Meedoen") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Annuleren") } },
    )
}
