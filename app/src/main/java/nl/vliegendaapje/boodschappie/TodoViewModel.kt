package nl.vliegendaapje.boodschappie

import android.app.Application
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import nl.vliegendaapje.boodschappie.data.ALL
import nl.vliegendaapje.boodschappie.data.Codes
import nl.vliegendaapje.boodschappie.data.JoinResult
import nl.vliegendaapje.boodschappie.data.Todo
import nl.vliegendaapje.boodschappie.data.TodoDates
import nl.vliegendaapje.boodschappie.data.TodoImport
import nl.vliegendaapje.boodschappie.data.TodoList
import nl.vliegendaapje.boodschappie.data.TodoRepo
import nl.vliegendaapje.boodschappie.widget.WidgetRefresher

@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
class TodoViewModel(app: Application) : AndroidViewModel(app) {

    private val prefs = app.getSharedPreferences("boodschappie", Context.MODE_PRIVATE)
    private val repo = TodoRepo()

    val selected = MutableStateFlow(prefs.getString(KEY_SEL, ALL) ?: ALL)
    val addTarget = MutableStateFlow(prefs.getString(KEY_TARGET, null))
    val message = MutableStateFlow<String?>(null)
    val busy = MutableStateFlow(false)

    /** Doellijst voor het snelle venster vanaf de widget. */
    var quickTarget: String? = null

    private fun friendly(e: Throwable): String =
        if (e is FirebaseFirestoreException && e.code == FirebaseFirestoreException.Code.PERMISSION_DENIED)
            "Geen toegang tot de to-do-lijst. Staan de nieuwe Firestore-regels er goed in? (Firestore → Rules → Publish)"
        else "Opslaan lukte niet: ${e.message ?: "onbekende fout"}"

    init {
        repo.onError = { e -> message.value = friendly(e) }
    }

    private val myName: String get() = prefs.getString(MainViewModel.KEY_NAME, "") ?: ""

    val lists: StateFlow<List<TodoList>> =
        flow {
            val uid = repo.ensureSignedIn()
            emitAll(repo.listsFlow(uid))
        }
            .catch { e -> message.value = friendly(e); emit(emptyList()) }
            .map { l -> l.sortedBy { it.createdAt } }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val items: StateFlow<List<Todo>> =
        lists.map { l -> l.map { it.code } }
            .distinctUntilChanged()
            .flatMapLatest { codes ->
                if (codes.isEmpty()) flowOf(emptyList<Todo>())
                else combine(codes.map { c -> repo.itemsFlow(c).catch { e -> message.value = friendly(e); emit(emptyList()) } }) { arr ->
                    arr.toList().flatten()
                }
            }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    init {
        viewModelScope.launch {
            items.drop(1).debounce(1200).collect { WidgetRefresher.refreshAll(getApplication()) }
        }
    }

    // ---------- selectie ----------

    fun select(id: String) {
        selected.value = id
        prefs.edit().putString(KEY_SEL, id).apply()
    }

    fun setTarget(id: String) {
        addTarget.value = id
        prefs.edit().putString(KEY_TARGET, id).apply()
    }

    fun effectiveTarget(): String? {
        val all = lists.value
        quickTarget?.let { q -> if (all.any { it.code == q }) return q }
        val sel = selected.value
        if (sel != ALL && all.any { it.code == sel }) return sel
        return addTarget.value?.takeIf { t -> all.any { it.code == t } } ?: all.firstOrNull()?.code
    }

    suspend fun awaitReady() {
        withTimeoutOrNull(5000) { lists.first { it.isNotEmpty() } }
    }

    // ---------- lijsten ----------

    fun createList(name: String) = viewModelScope.launch {
        busy.value = true
        try {
            val code = repo.createList(name.trim().ifEmpty { "To-do" })
            select(code)
        } catch (e: Exception) {
            message.value = if (e is FirebaseFirestoreException) friendly(e) else "Lijst maken lukte niet. Heb je internet?"
        } finally {
            busy.value = false
        }
    }

    fun join(input: String) = viewModelScope.launch {
        val code = Codes.clean(input)
        if (code.length != 8) {
            message.value = "Een code bestaat uit 8 tekens."; return@launch
        }
        busy.value = true
        try {
            when (repo.join(code)) {
                JoinResult.OK -> { select(code); message.value = "Je doet nu mee met deze lijst." }
                JoinResult.NOT_FOUND -> message.value = "Deze code bestaat niet. Controleer hem even."
                JoinResult.OFFLINE -> message.value = "Geen verbinding. Probeer het zo nog eens."
            }
        } finally {
            busy.value = false
        }
    }

    fun leave(code: String) = viewModelScope.launch {
        repo.leave(code)
        if (selected.value == code) select(ALL)
    }

    fun rename(code: String, name: String) {
        if (name.isNotBlank()) repo.rename(code, name.trim())
    }

    fun deleteList(code: String) {
        repo.deleteList(code, items.value.filter { it.listCode == code }.map { it.id })
        if (selected.value == code) select(ALL)
    }

    // ---------- taken ----------

    /** Tekst met snelkoppelingen ("! huur betalen vrijdag"). */
    fun addText(text: String, high: Boolean, due: Long) = viewModelScope.launch {
        val p = TodoDates.parse(text)
        if (p.title.isBlank()) return@launch
        var code = effectiveTarget()
        if (code == null) {
            code = runCatching { repo.createList("To-do") }.getOrNull() ?: run {
                message.value = "Lijst maken lukte niet. Heb je internet?"; return@launch
            }
            select(code)
        }
        repo.add(code, p.title, p.high ?: high, p.due ?: due, myName)
    }

    /** Geplakte lijst in één keer toevoegen; slaat taken over die al open op de lijst staan. */
    fun addMany(lines: List<TodoImport.Line>, listCode: String?) = viewModelScope.launch {
        if (lines.isEmpty()) return@launch
        var code = listCode?.takeIf { c -> lists.value.any { it.code == c } } ?: effectiveTarget()
        if (code == null) {
            code = runCatching { repo.createList("To-do") }.getOrNull() ?: run {
                message.value = "Lijst maken lukte niet. Heb je internet?"; return@launch
            }
            select(code)
        }
        val existing = items.value.filter { it.listCode == code && !it.done }.map { it.title.trim().lowercase() }.toHashSet()
        var added = 0
        var skipped = 0
        for (l in lines) {
            if (!existing.add(l.title.trim().lowercase())) { skipped++; continue }
            repo.add(code, l.title, l.high, l.due, myName)
            added++
        }
        message.value = "$added ${if (added == 1) "taak" else "taken"} toegevoegd" +
            if (skipped > 0) " ($skipped stond${if (skipped == 1) "" else "en"} er al op)" else ""
    }

    /** Na het schuiven: de nieuwe volgorde van een blok opslaan. */
    fun saveOrder(ordered: List<Todo>) {
        if (ordered.isEmpty()) return
        repo.setPositions(ordered, ordered.mapIndexed { i, t -> t.id to i.toDouble() }.toMap())
    }

    fun toggle(t: Todo) {
        repo.update(t.listCode, t.id, mapOf("done" to !t.done, "doneAt" to System.currentTimeMillis()))
    }

    fun save(t: Todo, title: String, high: Boolean, due: Long, listCode: String) {
        val clean = title.trim().ifEmpty { t.title }
        if (listCode == t.listCode) {
            repo.update(t.listCode, t.id, mapOf("title" to clean, "high" to high, "due" to due))
        } else {
            // verhuizen naar een andere lijst = daar opnieuw aanmaken
            repo.restore(t.copy(id = t.id, listCode = listCode, title = clean, high = high, due = due))
            repo.delete(listOf(t))
        }
    }

    fun delete(t: Todo) = repo.delete(listOf(t))
    fun restore(t: Todo) = repo.restore(t)
    fun clearDone(list: List<Todo>) = repo.delete(list)
    fun restoreAll(list: List<Todo>) = repo.restoreAll(list)

    companion object {
        private const val KEY_SEL = "todoSelected"
        private const val KEY_TARGET = "todoTarget"
    }
}
