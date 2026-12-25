package nl.vliegendaapje.boodschappie.widget

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.glance.ColorFilter
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.action.ActionParameters
import androidx.glance.action.actionParametersOf
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.lazy.LazyColumn
import androidx.glance.appwidget.lazy.items
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.state.updateAppWidgetState
import androidx.glance.background
import androidx.glance.color.ColorProvider
import androidx.glance.currentState
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.state.GlanceStateDefinition
import androidx.glance.state.PreferencesGlanceStateDefinition
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextAlign
import androidx.glance.text.TextDecoration
import androidx.glance.text.TextStyle
import com.google.firebase.auth.FirebaseAuth
import nl.vliegendaapje.boodschappie.EXTRA_MODE
import nl.vliegendaapje.boodschappie.MainActivity
import nl.vliegendaapje.boodschappie.QuickTodoActivity
import nl.vliegendaapje.boodschappie.R
import nl.vliegendaapje.boodschappie.data.ALL
import nl.vliegendaapje.boodschappie.data.Todo
import nl.vliegendaapje.boodschappie.data.TodoDates
import nl.vliegendaapje.boodschappie.data.TodoList
import nl.vliegendaapje.boodschappie.data.TodoRepo

private val KEY_TODO_LIST = stringPreferencesKey("todo_widget_list")
private val P_CODE = ActionParameters.Key<String>("code")
private val P_ID = ActionParameters.Key<String>("id")
private val P_DONE = ActionParameters.Key<Boolean>("done")
private val P_NEXT = ActionParameters.Key<String>("next")

private val cHot = ColorProvider(day = Color(0xFFD9772B), night = Color(0xFFFFB782))
private val cLate = ColorProvider(day = Color(0xFFBA1A1A), night = Color(0xFFFFB4AB))

data class TodoSnapshot(val linked: Boolean, val lists: List<TodoList>, val items: List<Todo>)

object TodoWidgetData {
    suspend fun load(): TodoSnapshot {
        val uid = FirebaseAuth.getInstance().currentUser?.uid ?: return TodoSnapshot(false, emptyList(), emptyList())
        val repo = TodoRepo()
        val lists = repo.fetchLists(uid).sortedBy { it.createdAt }
        val items = lists.flatMap { repo.fetchItems(it.code) }
        return TodoSnapshot(true, lists, items)
    }
}

class TodoWidget : GlanceAppWidget() {
    override val stateDefinition: GlanceStateDefinition<*> = PreferencesGlanceStateDefinition

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val first = TodoWidgetData.load()
        provideContent {
            val rev = currentState<Preferences>()[KEY_REV] ?: 0L
            val snap by produceState(first, rev) { if (rev != 0L) value = TodoWidgetData.load() }
            TodoContent(context, snap)
        }
    }
}

class TodoWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = TodoWidget()
}

private fun quickTodoIntent(context: Context, voice: Boolean, list: String): Intent =
    Intent(context, QuickTodoActivity::class.java).apply {
        data = Uri.parse("boodschappie://todo/${if (voice) "voice" else "text"}/$list")
        putExtra(QuickTodoActivity.EXTRA_VOICE, voice)
        putExtra(QuickTodoActivity.EXTRA_LIST, list)
        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
    }

private fun openTodoIntent(context: Context): Intent =
    Intent(context, MainActivity::class.java).apply {
        data = Uri.parse("boodschappie://open/todo")
        putExtra(EXTRA_MODE, "todo")
        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
    }

@Composable
private fun TodoContent(context: Context, snap: TodoSnapshot) {
    val state = currentState<Preferences>()
    val code = state[KEY_TODO_LIST]?.takeIf { c -> c == ALL || snap.lists.any { it.code == c } } ?: ALL
    val order = listOf(ALL) + snap.lists.map { it.code }
    val next = order[(order.indexOf(code) + 1) % order.size]
    val title = if (code == ALL) "Alle to-do's" else snap.lists.firstOrNull { it.code == code }?.name ?: "Alle to-do's"
    val visible = if (code == ALL) snap.items else snap.items.filter { it.listCode == code }
    val high = visible.filter { !it.done && it.high }.sortedWith(TodoDates.order)
    val low = visible.filter { !it.done && !it.high }.sortedWith(TodoDates.order)
    val done = visible.filter { it.done }.sortedByDescending { it.doneAt }
    val names = snap.lists.associate { it.code to it.name }
    val showTag = code == ALL && snap.lists.size > 1
    val open = actionStartActivity(openTodoIntent(context))

    Column(GlanceModifier.fillMaxSize().background(cBg).cornerRadius(24.dp).padding(10.dp)) {
        Row(GlanceModifier.fillMaxWidth().padding(bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("✅", style = TextStyle(fontSize = 18.sp), modifier = GlanceModifier.padding(end = 6.dp).clickable(open))
            Text(
                if (snap.lists.size > 0) "$title ▾" else "To-do",
                style = TextStyle(color = cPrimary, fontSize = 16.sp, fontWeight = FontWeight.Bold),
                maxLines = 1,
                modifier = GlanceModifier.defaultWeight()
                    .clickable(actionRunCallback<CycleTodoListAction>(actionParametersOf(P_NEXT to next))),
            )
            if (snap.lists.isNotEmpty()) {
                RoundButton("🎤", actionStartActivity(quickTodoIntent(context, true, code)))
                Spacer(GlanceModifier.width(6.dp))
                RoundButton("＋", actionStartActivity(quickTodoIntent(context, false, code)))
            }
            Spacer(GlanceModifier.width(4.dp))
            Box(GlanceModifier.size(30.dp).cornerRadius(15.dp).clickable(open), contentAlignment = Alignment.Center) {
                Image(
                    provider = ImageProvider(R.drawable.ic_open_app),
                    contentDescription = "App openen",
                    colorFilter = ColorFilter.tint(cDim),
                    modifier = GlanceModifier.size(18.dp),
                )
            }
        }

        when {
            !snap.linked || snap.lists.isEmpty() ->
                CenterText("Nog geen to-do-lijst.\nOpen Boodschappie → To-do om er een te maken of mee te doen.", open)
            visible.isEmpty() -> CenterText("Niks te doen 🎉\nTik op ＋ of 🎤 om een taak toe te voegen.", null)
            else -> LazyColumn(GlanceModifier.fillMaxWidth().defaultWeight()) {
                if (high.isNotEmpty()) {
                    item(itemId = -10L) { Header("🔥  Hoge prioriteit (${high.size})", cHot) }
                    items(high, itemId = { it.id.hashCode().toLong() }) { t -> TodoWidgetRow(t, if (showTag) names[t.listCode] else null) }
                }
                if (low.isNotEmpty()) {
                    item(itemId = -11L) { Header("📋  Lage prioriteit (${low.size})", cPrimary) }
                    items(low, itemId = { it.id.hashCode().toLong() }) { t -> TodoWidgetRow(t, if (showTag) names[t.listCode] else null) }
                }
                if (done.isNotEmpty()) {
                    item(itemId = -12L) {
                        Row(
                            GlanceModifier.fillMaxWidth().padding(start = 4.dp, top = 8.dp, bottom = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                "✓  Gedaan (${done.size})",
                                style = TextStyle(color = cDim, fontSize = 12.sp, fontWeight = FontWeight.Medium),
                                modifier = GlanceModifier.defaultWeight(),
                            )
                            Box(
                                GlanceModifier.size(32.dp).cornerRadius(16.dp)
                                    .clickable(actionRunCallback<ClearDoneTodosAction>(actionParametersOf(P_CODE to code))),
                                contentAlignment = Alignment.Center,
                            ) {
                                Image(
                                    provider = ImageProvider(R.drawable.ic_trash),
                                    contentDescription = "Afgeronde taken wissen",
                                    colorFilter = ColorFilter.tint(cDim),
                                    modifier = GlanceModifier.size(18.dp),
                                )
                            }
                        }
                    }
                    items(done, itemId = { it.id.hashCode().toLong() }) { t -> TodoWidgetRow(t, null) }
                }
            }
        }
    }
}

@Composable
private fun Header(text: String, color: androidx.glance.unit.ColorProvider) {
    Text(
        text,
        style = TextStyle(color = color, fontSize = 12.sp, fontWeight = FontWeight.Bold),
        modifier = GlanceModifier.padding(start = 4.dp, top = 6.dp, bottom = 3.dp),
    )
}

@Composable
private fun CenterText(text: String, action: androidx.glance.action.Action?) {
    val base = GlanceModifier.fillMaxSize().padding(12.dp)
    Box(if (action != null) base.clickable(action) else base, contentAlignment = Alignment.Center) {
        Text(text, style = TextStyle(color = cDim, fontSize = 14.sp, textAlign = TextAlign.Center))
    }
}

@Composable
private fun TodoWidgetRow(t: Todo, listName: String?) {
    val toggle = actionRunCallback<ToggleTodoAction>(actionParametersOf(P_CODE to t.listCode, P_ID to t.id, P_DONE to !t.done))
    val late = TodoDates.overdue(t)
    Box(GlanceModifier.fillMaxWidth().padding(vertical = 2.dp)) {
        Row(
            GlanceModifier.fillMaxWidth().background(cCard).cornerRadius(12.dp)
                .padding(horizontal = 10.dp, vertical = 8.dp).clickable(toggle),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                if (t.done) "✓" else "○",
                style = TextStyle(color = if (t.done) cPrimary else if (t.high) cHot else cDim, fontSize = 16.sp, fontWeight = FontWeight.Bold),
            )
            Spacer(GlanceModifier.width(8.dp))
            Column(GlanceModifier.defaultWeight()) {
                Text(
                    t.title,
                    maxLines = 2,
                    style = TextStyle(
                        color = if (t.done) cDim else cText,
                        fontSize = 14.sp,
                        fontWeight = if (t.done) FontWeight.Normal else FontWeight.Medium,
                        textDecoration = if (t.done) TextDecoration.LineThrough else TextDecoration.None,
                    ),
                )
                val sub = listOfNotNull(
                    if (t.due >= 0) (if (late) "⚠ " else "📅 ") + TodoDates.label(t.due) else null,
                    listName,
                ).joinToString("  ·  ")
                if (sub.isNotEmpty()) {
                    Text(sub, maxLines = 1, style = TextStyle(color = if (late) cLate else cDim, fontSize = 11.sp))
                }
            }
            if (t.initial.isNotEmpty()) {
                val col = initialColor(t.byName)
                Box(
                    GlanceModifier.size(20.dp).background(ColorProvider(day = col, night = col)).cornerRadius(10.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(t.initial, style = TextStyle(color = cWhite, fontSize = 10.sp, fontWeight = FontWeight.Bold))
                }
            }
        }
    }
}

class ToggleTodoAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        val code = parameters[P_CODE] ?: return
        val id = parameters[P_ID] ?: return
        val done = parameters[P_DONE] ?: return
        TodoRepo().updateAwait(code, id, mapOf("done" to done, "doneAt" to System.currentTimeMillis()))
        WidgetRefresher.refreshAll(context)
    }
}

class ClearDoneTodosAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        val code = parameters[P_CODE] ?: ALL
        val snap = TodoWidgetData.load()
        val gone = snap.items.filter { it.done && (code == ALL || it.listCode == code) }
        if (gone.isNotEmpty()) TodoRepo().deleteAwait(gone)
        WidgetRefresher.refreshAll(context)
    }
}

class CycleTodoListAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        val next = parameters[P_NEXT] ?: ALL
        updateAppWidgetState(context, glanceId) {
            it[KEY_TODO_LIST] = next
            it[KEY_REV] = System.currentTimeMillis()
        }
        TodoWidget().update(context, glanceId)
    }
}
