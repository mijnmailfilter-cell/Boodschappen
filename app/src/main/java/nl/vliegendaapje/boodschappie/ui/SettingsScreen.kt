package nl.vliegendaapje.boodschappie.ui

import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import nl.vliegendaapje.boodschappie.MainViewModel
import nl.vliegendaapje.boodschappie.TodoViewModel
import nl.vliegendaapje.boodschappie.data.Codes
import nl.vliegendaapje.boodschappie.data.ShopList

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(vm: MainViewModel, todoVm: TodoViewModel, code: String, onBack: () -> Unit, onLeave: () -> Unit) {
    val todoLists by todoVm.lists.collectAsStateWithLifecycle()
    val lists by vm.lists.collectAsStateWithLifecycle()
    val myName by vm.myName.collectAsStateWithLifecycle()
    val notify by vm.notify.collectAsStateWithLifecycle()
    var editName by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val pretty = Codes.pretty(code)

    var newList by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf<ShopList?>(null) }
    var deleting by remember { mutableStateOf<ShopList?>(null) }
    var confirmLeave by remember { mutableStateOf(false) }

    val version = remember {
        runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull() ?: ""
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text("Instellingen") },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Terug") }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
            )
        },
    ) { padding ->
        Column(
            Modifier
                .padding(padding)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
        ) {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
                shape = MaterialTheme.shapes.extraLarge,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(20.dp)) {
                    Text("🛒  Koppelcode boodschappen", style = MaterialTheme.typography.labelLarge)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        pretty,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 34.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 3.sp,
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "Wie mee wil doen installeert de app, kiest \"Ik heb een code\" en vult deze code in.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Spacer(Modifier.height(14.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button(onClick = {
                            val send = Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(
                                    Intent.EXTRA_TEXT,
                                    "Doe mee met onze boodschappenlijst in Boodschappie! Kies \"Ik heb een code\" en vul in: $pretty",
                                )
                            }
                            context.startActivity(Intent.createChooser(send, "Code delen"))
                        }) {
                            Icon(Icons.Filled.Share, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("Delen")
                        }
                        OutlinedButton(onClick = {
                            clipboard.setText(AnnotatedString(pretty))
                            Toast.makeText(context, "Code gekopieerd", Toast.LENGTH_SHORT).show()
                        }) { Text("Kopiëren") }
                    }
                }
            }

            Spacer(Modifier.height(28.dp))
            Text("Lijsten", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(8.dp))
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLowest),
                shape = MaterialTheme.shapes.large,
                modifier = Modifier.fillMaxWidth(),
            ) {
                lists.sortedBy { it.order }.forEach { l ->
                    ListItem(
                        headlineContent = { Text(l.name) },
                        colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainerLowest),
                        trailingContent = {
                            Row {
                                IconButton(onClick = { renaming = l }) { Icon(Icons.Filled.Edit, "Hernoemen") }
                                IconButton(onClick = { deleting = l }) { Icon(Icons.Filled.Delete, "Verwijderen") }
                            }
                        },
                    )
                }
                TextButton(onClick = { newList = true }, modifier = Modifier.padding(8.dp)) {
                    Icon(Icons.Filled.Add, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Nieuwe lijst")
                }
            }

            Spacer(Modifier.height(28.dp))
            Text("✅  To-do-lijsten", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(4.dp))
            Text(
                "Elke to-do-lijst heeft een eigen code. Wie mee wil doen, kiest bij To-do ⋮ → \"Meedoen met een code\".",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLowest),
                shape = MaterialTheme.shapes.large,
                modifier = Modifier.fillMaxWidth(),
            ) {
                if (todoLists.isEmpty()) {
                    Text(
                        "Nog geen to-do-lijsten. Maak er een bij To-do (bovenin wisselen).",
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(16.dp),
                    )
                }
                todoLists.forEach { l ->
                    ListItem(
                        headlineContent = { Text(l.name) },
                        supportingContent = {
                            Text(
                                Codes.pretty(l.code) + if (l.members.size > 1) "  ·  ${l.members.size} personen" else "  ·  alleen jij",
                                fontFamily = FontFamily.Monospace,
                            )
                        },
                        trailingContent = {
                            Row {
                                IconButton(onClick = {
                                    clipboard.setText(AnnotatedString(Codes.pretty(l.code)))
                                    Toast.makeText(context, "Code gekopieerd", Toast.LENGTH_SHORT).show()
                                }) { Text("📋") }
                                IconButton(onClick = { shareTodoList(context, l) }) { Icon(Icons.Filled.Share, "Delen") }
                            }
                        },
                        colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainerLowest),
                    )
                }
            }

            Spacer(Modifier.height(28.dp))
            Text("Jij", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(8.dp))
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLowest),
                shape = MaterialTheme.shapes.large,
                modifier = Modifier.fillMaxWidth(),
            ) {
                ListItem(
                    headlineContent = { Text("Jouw naam") },
                    supportingContent = { Text(myName.ifBlank { "Nog niet ingevuld" }) },
                    leadingContent = { if (myName.isNotBlank()) InitialBubble(myName.take(1).uppercase(), myName) },
                    trailingContent = { IconButton(onClick = { editName = true }) { Icon(Icons.Filled.Edit, "Wijzigen") } },
                    colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainerLowest),
                )
                ListItem(
                    headlineContent = { Text("Meldingen") },
                    supportingContent = { Text("Seintje als de ander iets toevoegt (kan tot een kwartier duren)") },
                    trailingContent = { Switch(checked = notify, onCheckedChange = { vm.setNotify(it) }) },
                    colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainerLowest),
                )
            }

            Spacer(Modifier.height(28.dp))
            Text("Handig om te weten", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(6.dp))
            Text(
                "• Typ \"3 bananen\" of \"500g gehakt\" om meteen de hoeveelheid mee te geven.\n" +
                    "• Tik op een product om het af te vinken.\n" +
                    "• Houd een product vast (of tik op het aantal) om het aan te passen of een andere categorie te kiezen. De app onthoudt dat voor de volgende keer.\n" +
                    "• Veeg naar links om te verwijderen.\n" +
                    "• Tik op 🎤 en zeg bijv. \"melk, drie bananen en een pond gehakt\".\n" +
                    "• Widget: houd je beginscherm ingedrukt → Widgets → Boodschappie. Tik op de lijstnaam in de widget om van lijst te wisselen.\n" +
                    "• Werkt ook zonder bereik in de winkel; alles synchroniseert zodra je weer verbinding hebt.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Spacer(Modifier.height(32.dp))
            OutlinedButton(
                onClick = { confirmLeave = true },
                colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Ontkoppelen van deze lijst") }

            Spacer(Modifier.height(16.dp))
            Text(
                "Boodschappie $version",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }

    if (editName) {
        NameDialog("Jouw naam", myName, "Opslaan", { vm.setName(it); editName = false }, { editName = false }, placeholder = "Je voornaam")
    }
    if (newList) NameDialog("Nieuwe lijst", "", "Maken", { vm.addList(it); newList = false }, { newList = false })
    renaming?.let { l ->
        NameDialog("Lijst hernoemen", l.name, "Opslaan", { vm.renameList(l.id, it); renaming = null }, { renaming = null })
    }
    deleting?.let { l ->
        ConfirmDialog(
            "\"${l.name}\" verwijderen?",
            "De lijst en alle producten erop worden voor jullie allebei verwijderd.",
            "Verwijderen",
            { vm.deleteList(l.id); deleting = null },
            { deleting = null },
        )
    }
    if (confirmLeave) {
        ConfirmDialog(
            "Ontkoppelen?",
            "Je ziet de gedeelde lijst dan niet meer op deze telefoon. De lijst zelf blijft bestaan; met de code ($pretty) kun je later weer koppelen.",
            "Ontkoppelen",
            { confirmLeave = false; onLeave() },
            { confirmLeave = false },
        )
    }
}
