package nl.vliegendaapje.boodschappie.data

import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.Source
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeoutOrNull
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Een to-do-lijst. Elke lijst heeft een eigen deelcode (= documentnaam). */
data class TodoList(val code: String, val name: String, val members: List<String>, val createdAt: Long)

data class Todo(
    val id: String,
    val listCode: String,
    val title: String,
    val high: Boolean,
    /** Deadline als dagnummer (LocalDate.toEpochDay), of -1 als er geen deadline is. */
    val due: Long,
    val done: Boolean,
    val doneAt: Long,
    val createdAt: Long,
    val byUid: String = "",
    val byName: String = "",
    val addedAt: Long = createdAt,
    /** Eigen volgorde (alleen gebruikt voor taken zonder deadline). */
    val pos: Double = createdAt.toDouble(),
) {
    val initial: String get() = byName.trim().take(1).uppercase()
}

object TodoDates {
    const val NONE = -1L
    private val nl: Locale = Locale.forLanguageTag("nl-NL")
    private val shortFmt = DateTimeFormatter.ofPattern("EEE d MMM", nl)
    private val longFmt = DateTimeFormatter.ofPattern("d MMM yyyy", nl)

    fun today(): Long = LocalDate.now().toEpochDay()

    fun label(day: Long): String {
        if (day < 0) return ""
        return when (day - today()) {
            0L -> "Vandaag"
            1L -> "Morgen"
            2L -> "Overmorgen"
            -1L -> "Gisteren"
            in 3L..300L, in -300L..-2L -> LocalDate.ofEpochDay(day).format(shortFmt)
            else -> LocalDate.ofEpochDay(day).format(longFmt)
        }
    }

    fun overdue(t: Todo): Boolean = !t.done && t.due >= 0 && t.due < today()
    fun dueToday(t: Todo): Boolean = !t.done && t.due == today()

    /** Volgorde binnen een prioriteit: te laat eerst, dan op deadline, zonder deadline achteraan. */
    val order: Comparator<Todo> = compareBy<Todo>({ if (it.due < 0) Long.MAX_VALUE else it.due }, { it.createdAt })

    /**
     * Volgorde binnen een blok (hoog/laag): eerst taken met een deadline (op datum),
     * daarna de taken zonder deadline in de volgorde die je zelf hebt geschoven.
     */
    fun arrange(list: List<Todo>, override: Map<String, Double> = emptyMap()): List<Todo> {
        val withDue = list.filter { it.due >= 0 }.sortedWith(compareBy<Todo>({ it.due }, { it.createdAt }))
        val free = list.filter { it.due < 0 }.sortedWith(compareBy<Todo>({ override[it.id] ?: it.pos }, { it.createdAt }))
        return withDue + free
    }

    data class Parsed(val title: String, val high: Boolean?, val due: Long?)

    private val weekdays = mapOf(
        "maandag" to DayOfWeek.MONDAY, "dinsdag" to DayOfWeek.TUESDAY, "woensdag" to DayOfWeek.WEDNESDAY,
        "donderdag" to DayOfWeek.THURSDAY, "vrijdag" to DayOfWeek.FRIDAY, "zaterdag" to DayOfWeek.SATURDAY,
        "zondag" to DayOfWeek.SUNDAY,
    )

    /**
     * Leest snelkoppelingen in de tekst:
     *  "! belastingaangifte"          -> hoge prioriteit
     *  "vuilnis buiten zetten morgen" -> deadline morgen
     *  "huur betalen vrijdag", "voor 31/12", "volgende week", "vandaag", "overmorgen"
     */
    fun parse(raw: String): Parsed {
        var s = " " + raw.trim() + " "
        var high: Boolean? = null
        if (Regex("""(^|\s)!+(\s|$)""").containsMatchIn(s) || s.trim().startsWith("!") || s.trim().endsWith("!")) {
            high = true
            s = s.replace("!", " ")
        }
        if (Regex("""\b(belangrijk|dringend|urgent)\b""", RegexOption.IGNORE_CASE).containsMatchIn(s)) {
            high = true
            s = s.replace(Regex("""\b(belangrijk|dringend|urgent)\b""", RegexOption.IGNORE_CASE), " ")
        }

        var due: Long? = null
        val today = LocalDate.now()
        val prefix = """(?:(?:op|voor|uiterlijk|vóór|deze)\s+)?"""
        fun take(regex: Regex, day: (MatchResult) -> LocalDate?) {
            if (due != null) return
            val m = regex.find(s) ?: return
            val d = day(m) ?: return
            due = d.toEpochDay()
            s = s.removeRange(m.range).let { " $it " }
        }
        take(Regex("""\s$prefix(overmorgen)\b""", RegexOption.IGNORE_CASE)) { today.plusDays(2) }
        take(Regex("""\s$prefix(morgen)\b""", RegexOption.IGNORE_CASE)) { today.plusDays(1) }
        take(Regex("""\s$prefix(vandaag)\b""", RegexOption.IGNORE_CASE)) { today }
        take(Regex("""\s$prefix(volgende week)\b""", RegexOption.IGNORE_CASE)) { today.plusWeeks(1) }
        take(Regex("""\s$prefix(${weekdays.keys.joinToString("|")})\b""", RegexOption.IGNORE_CASE)) { m ->
            val dow = weekdays.getValue(m.groupValues[1].lowercase())
            var d = today.plusDays(1)
            while (d.dayOfWeek != dow) d = d.plusDays(1)
            d
        }
        take(Regex("""\s$prefix(\d{1,2})[/-](\d{1,2})(?:[/-](\d{2,4}))?\b""", RegexOption.IGNORE_CASE)) { m ->
            val dd = m.groupValues[1].toIntOrNull() ?: return@take null
            val mm = m.groupValues[2].toIntOrNull() ?: return@take null
            val yy = m.groupValues[3].toIntOrNull()?.let { if (it < 100) 2000 + it else it }
            runCatching {
                var d = LocalDate.of(yy ?: today.year, mm, dd)
                if (yy == null && d.isBefore(today)) d = d.plusYears(1)
                d
            }.getOrNull()
        }

        val title = s.replace(Regex("\\s+"), " ").trim().trim(',', '-', ':').trim()
            .replaceFirstChar { it.uppercase() }
        return Parsed(title, high, due)
    }
}

class TodoRepo {
    /** Wordt aangeroepen als de server een schrijfactie weigert (anders gaat dat stil mis). */
    var onError: ((Exception) -> Unit)? = null
    private fun <T> com.google.android.gms.tasks.Task<T>.report(): com.google.android.gms.tasks.Task<T> =
        addOnFailureListener { e -> onError?.invoke(e) }

    private val db = FirebaseFirestore.getInstance()
    private val auth = FirebaseAuth.getInstance()

    private fun lists() = db.collection("todolists")
    private fun list(code: String) = lists().document(code)
    private fun items(code: String) = list(code).collection("items")

    fun uid(): String? = auth.currentUser?.uid

    suspend fun ensureSignedIn(): String =
        auth.currentUser?.uid ?: auth.signInAnonymously().await().user!!.uid

    // ---------- inlezen ----------

    private fun toList(d: DocumentSnapshot): TodoList {
        @Suppress("UNCHECKED_CAST")
        val members = (d.get("members") as? List<String>) ?: emptyList()
        return TodoList(d.id, d.getString("name") ?: "To-do", members, d.getLong("createdAt") ?: 0)
    }

    private fun toTodo(code: String, d: DocumentSnapshot): Todo {
        val created = d.getLong("createdAt") ?: 0
        return Todo(
            id = d.id,
            listCode = code,
            title = d.getString("title") ?: "",
            high = d.getBoolean("high") ?: false,
            due = d.getLong("due") ?: TodoDates.NONE,
            done = d.getBoolean("done") ?: false,
            doneAt = d.getLong("doneAt") ?: 0,
            createdAt = created,
            byUid = d.getString("byUid") ?: "",
            byName = d.getString("byName") ?: "",
            addedAt = d.getLong("addedAt") ?: created,
            pos = d.getDouble("pos") ?: created.toDouble(),
        )
    }

    private fun <T> live(query: Query, map: (DocumentSnapshot) -> T): Flow<List<T>> = callbackFlow {
        val reg = query.addSnapshotListener { snap, err ->
            if (err != null) {
                close(err); return@addSnapshotListener
            }
            if (snap != null) trySend(snap.documents.map(map))
        }
        awaitClose { reg.remove() }
    }

    fun listsFlow(uid: String): Flow<List<TodoList>> = live(lists().whereArrayContains("members", uid), ::toList)
    fun itemsFlow(code: String): Flow<List<Todo>> = live(items(code)) { toTodo(code, it) }

    private suspend fun <T> fetch(q: Query, map: (DocumentSnapshot) -> T): List<T> {
        val snap = withTimeoutOrNull(8000) { runCatching { q.get().await() }.getOrNull() }
            ?: runCatching { q.get(Source.CACHE).await() }.getOrNull()
        return snap?.documents?.map(map) ?: emptyList()
    }

    suspend fun fetchLists(uid: String): List<TodoList> = fetch(lists().whereArrayContains("members", uid), ::toList)
    suspend fun fetchItems(code: String): List<Todo> = fetch(items(code)) { toTodo(code, it) }

    // ---------- lijsten ----------

    suspend fun createList(name: String): String {
        val uid = ensureSignedIn()
        repeat(5) {
            val code = Codes.generate()
            try {
                list(code).set(
                    mapOf("members" to listOf(uid), "name" to name, "createdAt" to System.currentTimeMillis()),
                ).await()
                return code
            } catch (e: FirebaseFirestoreException) {
                if (e.code != FirebaseFirestoreException.Code.PERMISSION_DENIED) throw e
            }
        }
        error("Kon geen code maken")
    }

    suspend fun join(code: String): JoinResult {
        val uid = ensureSignedIn()
        return try {
            list(code).update("members", FieldValue.arrayUnion(uid)).await()
            JoinResult.OK
        } catch (e: FirebaseFirestoreException) {
            if (e.code == FirebaseFirestoreException.Code.UNAVAILABLE) JoinResult.OFFLINE else JoinResult.NOT_FOUND
        }
    }

    suspend fun leave(code: String) {
        val uid = uid() ?: return
        withTimeoutOrNull(6000) { runCatching { list(code).update("members", FieldValue.arrayRemove(uid)).await() } }
    }

    fun rename(code: String, name: String) {
        list(code).update("name", name).report()
    }

    /** Verwijdert de lijst voor iedereen (eerst de taken, dan de lijst; in één batch). */
    fun deleteList(code: String, itemIds: List<String>) {
        val refs = itemIds.map { items(code).document(it) }
        refs.chunked(400).dropLast(1).forEach { chunk ->
            val b = db.batch(); chunk.forEach { b.delete(it) }; b.commit().report()
        }
        val last = refs.chunked(400).lastOrNull() ?: emptyList()
        val b = db.batch()
        last.forEach { b.delete(it) }
        b.delete(list(code))
        b.commit().report()
    }

    // ---------- taken ----------

    private fun map(t: Todo): Map<String, Any> = mapOf(
        "title" to t.title, "high" to t.high, "due" to t.due, "done" to t.done, "doneAt" to t.doneAt,
        "createdAt" to t.createdAt, "byUid" to t.byUid, "byName" to t.byName, "addedAt" to t.addedAt,
        "pos" to t.pos,
    )

    fun add(code: String, title: String, high: Boolean, due: Long, byName: String): Todo {
        val ref = items(code).document()
        val now = System.currentTimeMillis()
        val t = Todo(ref.id, code, title, high, due, false, 0, now, uid() ?: "", byName, now, now.toDouble())
        ref.set(map(t)).report()
        return t
    }

    fun restore(t: Todo) {
        items(t.listCode).document(t.id).set(map(t)).report()
    }

    fun restoreAll(list: List<Todo>) {
        list.groupBy { it.listCode }.forEach { (code, todos) ->
            todos.chunked(400).forEach { chunk ->
                val b = db.batch()
                chunk.forEach { b.set(items(code).document(it.id), map(it)) }
                b.commit().report()
            }
        }
    }

    /** Nieuwe volgorde opslaan (per lijst één batch). */
    fun setPositions(list: List<Todo>, positions: Map<String, Double>) {
        list.groupBy { it.listCode }.forEach { (code, todos) ->
            todos.chunked(400).forEach { chunk ->
                val b = db.batch()
                chunk.forEach { t -> positions[t.id]?.let { b.update(items(code).document(t.id), "pos", it) } }
                b.commit().report()
            }
        }
    }

    fun update(code: String, id: String, fields: Map<String, Any>) {
        items(code).document(id).update(fields).report()
    }

    fun delete(list: List<Todo>) {
        list.groupBy { it.listCode }.forEach { (code, todos) ->
            todos.chunked(400).forEach { chunk ->
                val b = db.batch()
                chunk.forEach { b.delete(items(code).document(it.id)) }
                b.commit().report()
            }
        }
    }

    suspend fun updateAwait(code: String, id: String, fields: Map<String, Any>) {
        val task = items(code).document(id).update(fields)
        withTimeoutOrNull(4000) { runCatching { task.await() } }
    }

    suspend fun deleteAwait(list: List<Todo>) {
        list.groupBy { it.listCode }.forEach { (code, todos) ->
            todos.chunked(400).forEach { chunk ->
                val b = db.batch()
                chunk.forEach { b.delete(items(code).document(it.id)) }
                withTimeoutOrNull(4000) { runCatching { b.commit().await() } }
            }
        }
    }
}
