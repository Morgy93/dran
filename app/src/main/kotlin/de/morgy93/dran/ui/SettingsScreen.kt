package de.morgy93.dran.ui

import android.app.Activity
import android.app.StatusBarManager
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Intent
import android.graphics.drawable.Icon
import android.net.Uri
import android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS
import android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES
import android.provider.Settings.EXTRA_APP_PACKAGE
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.CreateDocument
import androidx.activity.result.contract.ActivityResultContracts.OpenDocument
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Switch
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import de.morgy93.dran.BuildConfig
import de.morgy93.dran.QuickAddTile
import de.morgy93.dran.R
import de.morgy93.dran.data.Settings
import de.morgy93.dran.data.clock
import de.morgy93.dran.dran
import de.morgy93.dran.guarded
import de.morgy93.dran.sync.SyncState
import de.morgy93.dran.update.Release
import de.morgy93.dran.update.Updater.Step
import de.morgy93.dran.widget.BoardWidget
import java.time.Duration
import java.time.LocalDateTime
import java.time.LocalTime
import kotlinx.coroutines.launch

private const val SOURCE = "https://github.com/Morgy93/dran"

/** Was die Einstellungen zeigen, getrennt von dem, was sie tun. */
data class SettingsView(
    val settings: Settings = Settings(),
    val notifications: Boolean = true,
    val sync: SyncState = SyncState(),
    val fileName: String = "Dran.txt",
    val connecting: Boolean = false,
    val message: String? = null,
    val step: Step = Step.Idle,
    val waiting: Release? = null,
    val canInstall: Boolean = true,
    val done: Int = 0,
    val now: LocalDateTime = LocalDateTime.now(),
)

interface SettingsActions {
    fun setMorning(time: LocalTime) {}
    fun allowNotifications() {}
    fun createFile() {}
    fun openFile() {}
    fun syncNow() {}
    fun disconnect() {}
    fun addWidget() {}
    fun addTile() {}
    fun setAutoUpdate(on: Boolean) {}
    fun update() {}
    fun allowInstall() {}
    fun clearDone() {}
    fun openSource() {}
}

@Composable
fun SettingsScreen(activity: Activity, onBack: () -> Unit) {
    val app = activity.dran
    val settings by app.settings.flow.collectAsStateWithLifecycle()
    val sync by app.sync.state.flow.collectAsStateWithLifecycle()
    val step by app.updater.step.collectAsStateWithLifecycle()
    val update by app.updater.state.flow.collectAsStateWithLifecycle()
    val tasks by app.tasks.flow.collectAsStateWithLifecycle()
    var notifications by remember { mutableStateOf(app.reminders.allowed) }
    var canInstall by remember { mutableStateOf(app.updater.allowed) }
    var message by remember { mutableStateOf<String?>(null) }
    var connecting by remember { mutableStateOf(false) }
    val name by produceState("Dran.txt", settings.textFile) { value = app.sync.name() }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        notifications = app.reminders.allowed
        canInstall = app.updater.allowed
    }

    fun connect(uri: Uri?, isNew: Boolean) {
        if (uri == null) return
        connecting = true
        // Läuft auch zu Ende, wenn die Einstellungen inzwischen geschlossen sind.
        app.scope.launch {
            guarded { message = app.sync.connect(uri, isNew) }
            connecting = false
        }
    }
    val create = rememberLauncherForActivityResult(CreateDocument("text/plain")) { connect(it, isNew = true) }
    val open = rememberLauncherForActivityResult(OpenDocument()) { connect(it, isNew = false) }

    val actions = object : SettingsActions {
        override fun setMorning(time: LocalTime) { app.scope.launch { app.settings.update { it.copy(morning = time) } } }
        override fun allowNotifications() =
            activity.startActivity(Intent(ACTION_APP_NOTIFICATION_SETTINGS).putExtra(EXTRA_APP_PACKAGE, activity.packageName))
        override fun createFile() { message = null; create.launch("Dran.txt") }
        override fun openFile() { message = null; open.launch(arrayOf("text/*")) }
        override fun syncNow() {
            connecting = true
            app.scope.launch { guarded { app.sync.now() }; connecting = false }
        }
        override fun disconnect() { app.scope.launch { app.sync.disconnect() } }
        override fun addWidget() {
            AppWidgetManager.getInstance(activity).requestPinAppWidget(ComponentName(activity, BoardWidget::class.java), null, null)
        }
        override fun addTile() = activity.getSystemService(StatusBarManager::class.java).requestAddTileService(
            ComponentName(activity, QuickAddTile::class.java),
            activity.getString(R.string.tile),
            Icon.createWithResource(activity, R.drawable.ic_plus),
            activity.mainExecutor,
        ) { }
        override fun setAutoUpdate(on: Boolean) { app.scope.launch { app.settings.update { it.copy(autoUpdate = on) } } }
        override fun update() { app.scope.launch { app.updater.checkNow() } }
        override fun allowInstall() =
            activity.startActivity(Intent(ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.fromParts("package", activity.packageName, null)))
        override fun clearDone() { app.scope.launch { app.tasks.update { list -> list.filterNot { it.isDone } } } }
        override fun openSource() = activity.startActivity(Intent(Intent.ACTION_VIEW, SOURCE.toUri()))
    }

    SettingsContent(
        view = SettingsView(
            settings = settings,
            notifications = notifications,
            sync = sync,
            fileName = name,
            connecting = connecting,
            message = message,
            step = step,
            waiting = update.waiting?.takeIf { it.isNewer },
            canInstall = canInstall,
            done = tasks.count { it.isDone },
        ),
        actions = actions,
        onBack = onBack,
    )
}

@Composable
fun SettingsContent(view: SettingsView, actions: SettingsActions, onBack: () -> Unit) {
    val colors = LocalColors.current
    val sheet = colors.done
    var picking by remember { mutableStateOf(false) }
    var clearing by remember { mutableStateOf(false) }
    var licenses by remember { mutableStateOf(false) }

    Column(
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier
            .fillMaxSize()
            .background(sheet.paper)
            .statusBarsPadding()
            .verticalScroll(rememberScrollState())
            .navigationBarsPadding()
            .besideCutout()
            .padding(bottom = 24.dp),
    ) {
        RoundButton(Icons.Back, "Zurück", onBack, sheet.ink, Modifier.padding(start = 10.dp, top = 10.dp))
        BasicText(
            "Einstellungen",
            style = Type.heading.copy(color = sheet.accent, fontSize = Type.hero.fontSize * 0.66f),
            modifier = Modifier.padding(horizontal = 22.dp).semantics { heading() },
        )

        Card("Erinnern", colors.dran) {
            Line("Morgens um", "für alles, was nur ein Datum hat", colors.dran) {
                Chip(view.settings.morning.clock(), selected = true, sheet = colors.dran, onClick = { picking = true })
            }
            if (!view.notifications) {
                BasicText("Benachrichtigungen sind ausgeschaltet.", style = Type.small.copy(color = colors.dran.alarm))
                Chip("Einschalten", selected = false, sheet = colors.dran, onClick = actions::allowNotifications)
            }
        }

        Card("Textdatei in kDrive", colors.warten) {
            val connected = view.settings.textFile != null
            Hint(
                if (connected) {
                    "Deine Liste liegt als ${view.fileName} im Speicher deiner Wahl. Was du dort im Browser änderst, kommt hier an."
                } else {
                    "Die Liste zusätzlich als Dran.txt ablegen, in kDrive oder einem anderen Speicher. Dort ist sie gesichert und du kannst sie auch im Browser bearbeiten."
                },
                colors.warten,
            )
            val status = when {
                view.connecting -> "Wird abgeglichen …"
                view.message != null -> view.message
                !connected -> null
                view.sync.problem != null -> view.sync.problem
                view.sync.lastSync != null -> "Abgeglichen ${view.sync.lastSync.ago(view.now)}"
                else -> null
            }
            val bad = !view.connecting && (view.message != null || connected && view.sync.problem != null)
            if (status != null) BasicText(status, style = Type.label.copy(color = if (bad) colors.warten.alarm else colors.warten.ink))
            Chips {
                if (connected) {
                    Chip("Jetzt abgleichen", selected = true, sheet = colors.warten, icon = Icons.Repeat, onClick = actions::syncNow)
                    Chip("Trennen", selected = false, sheet = colors.warten, onClick = actions::disconnect)
                } else {
                    Chip("Neue Datei", selected = true, sheet = colors.warten, icon = Icons.Plus, onClick = actions::createFile)
                    Chip("Vorhandene öffnen", selected = false, sheet = colors.warten, onClick = actions::openFile)
                }
            }
        }

        Card("Schneller eintragen", colors.spaeter) {
            Hint("Widget auf den Startbildschirm oder Kachel in die Schnelleinstellungen. Auch „Teilen“ aus anderen Apps funktioniert.", colors.spaeter)
            Chips {
                Chip("Widget", selected = true, sheet = colors.spaeter, icon = Icons.Plus, onClick = actions::addWidget)
                Chip("Kachel", selected = true, sheet = colors.spaeter, icon = Icons.Plus, onClick = actions::addTile)
            }
        }

        val plain = sheet.copy(paper = sheet.ink.copy(alpha = 0.07f))
        Card("Umzug von Microsoft To Do", plain) {
            Hint("In To Do eine Liste öffnen, oben auf ⋮ und „Senden“ oder „Kopie senden“ tippen, dann Dran auswählen. Jede Zeile wird ein Eintrag.", plain)
        }

        Card("Version ${BuildConfig.VERSION_NAME}", plain) {
            Line("Von selbst aktualisieren", "direkt aus den Releases auf GitHub", plain) {
                Switch(view.settings.autoUpdate, actions::setAutoUpdate)
            }
            val text = when (val step = view.step) {
                Step.Idle -> view.waiting?.let { "Version ${it.versionName} ist da." + it.notes.ifNotBlank { note -> " $note" } }
                Step.Searching -> "Sucht …"
                Step.Current -> "Du hast die neueste Version."
                is Step.Loading -> "Version ${step.release.versionName} lädt, ${(step.progress * 100).toInt()} %"
                is Step.Ready -> "Version ${step.release.versionName} ist geladen und wird eingespielt, sobald du die App ein paar Minuten nicht benutzt."
                is Step.Installing -> "Version ${step.release.versionName} wird eingespielt. Dran schließt sich dafür kurz."
                is Step.Failed -> step.message
            }
            if (text != null) BasicText(text, style = Type.label.copy(color = if (view.step is Step.Failed) sheet.alarm else sheet.ink))
            if (view.settings.autoUpdate && !view.canInstall) {
                Hint("Damit das ohne Rückfrage klappt, braucht Dran einmal die Erlaubnis, Apps zu installieren. Es nutzt sie nur für sich selbst.", plain)
                Chip("Erlauben", selected = false, sheet = sheet, onClick = actions::allowInstall)
            }
            val ready = view.waiting != null || view.step is Step.Ready
            Chips {
                Chip(
                    if (ready) "Jetzt installieren" else "Nach Updates suchen",
                    selected = ready,
                    sheet = sheet,
                    onClick = actions::update,
                )
                Chip("Quellcode", selected = false, sheet = sheet, icon = Icons.Link, onClick = actions::openSource)
                Chip("Lizenzen", selected = false, sheet = sheet, onClick = { licenses = true })
            }
        }

        if (view.done > 0) {
            Chips(Modifier.padding(horizontal = 16.dp)) {
                Chip(
                    if (clearing) "Wirklich ${view.done} Erledigte löschen?" else "Erledigtes löschen",
                    selected = clearing,
                    sheet = sheet,
                    icon = Icons.Trash,
                    onClick = { if (clearing) actions.clearDone(); clearing = !clearing },
                    onClear = if (clearing) ({ clearing = false }) else null,
                )
            }
        }
    }
    if (picking) TimeDialog(view.settings.morning, actions::setMorning) { picking = false }
    if (licenses) LicenseSheet(sheet) { licenses = false }
}

@Composable
private fun LicenseSheet(sheet: Sheet, onDismiss: () -> Unit) {
    val resources = LocalResources.current
    val text = remember { resources.openRawResource(R.raw.lizenzen).use { it.readBytes().decodeToString() } }
    BottomSheet(sheet, onDismiss) {
        BasicText(
            text,
            style = Type.small.copy(color = sheet.ink),
            modifier = Modifier.verticalScroll(rememberScrollState()).padding(start = 22.dp, end = 22.dp, top = 10.dp, bottom = 24.dp),
        )
    }
}

private fun String.ifNotBlank(use: (String) -> String) = if (isBlank()) "" else use(this)

/** „gerade eben“, „vor 5 Minuten“, „vor 3 Stunden“, „vor 2 Tagen“ */
private fun LocalDateTime.ago(now: LocalDateTime): String {
    val minutes = Duration.between(this, now).toMinutes()
    return when {
        minutes < 1 -> "gerade eben"
        minutes == 1L -> "vor einer Minute"
        minutes < 60 -> "vor $minutes Minuten"
        minutes < 120 -> "vor einer Stunde"
        minutes < 48 * 60 -> "vor ${minutes / 60} Stunden"
        else -> "vor ${minutes / 60 / 24} Tagen"
    }
}

@Composable
private fun Card(title: String, sheet: Sheet, content: @Composable ColumnScope.() -> Unit) {
    Column(
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier
            .padding(horizontal = 12.dp)
            .fillMaxWidth()
            .clip(RoundedCornerShape(26.dp))
            .background(sheet.paper)
            .padding(horizontal = 18.dp, vertical = 16.dp),
    ) {
        BasicText(title, style = Type.heading.copy(color = sheet.accent, fontSize = Type.input.fontSize), modifier = Modifier.semantics { heading() })
        content()
    }
}

@Composable
private fun Hint(text: String, sheet: Sheet) =
    BasicText(text, style = Type.label.copy(color = sheet.ink.copy(alpha = 0.78f), fontWeight = Type.entry.fontWeight))

@Composable
private fun Line(title: String, detail: String, sheet: Sheet, end: @Composable () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f)) {
            BasicText(title, style = Type.entry.copy(color = sheet.ink))
            BasicText(detail, style = Type.small.copy(color = sheet.ink.copy(alpha = 0.72f)))
        }
        end()
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Chips(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
        modifier = modifier,
    ) { content() }
}
