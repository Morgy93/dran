package de.morgy93.dran.ui

import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import de.morgy93.dran.data.Section
import de.morgy93.dran.data.Task
import de.morgy93.dran.data.headline
import de.morgy93.dran.data.toBoard
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState
import java.time.LocalDate
import kotlin.math.roundToInt

private sealed interface Line {
    val key: String

    data class Head(val section: Section, val count: Int) : Line {
        override val key = section.name
    }

    data class Entry(val task: Task, val section: Section) : Line {
        override val key = task.id
    }

    data class Empty(val section: Section) : Line {
        override val key = "leer-$section"
    }

    data class DoneHead(val count: Int) : Line {
        override val key = "erledigt"
    }

    data class DoneEntry(val task: Task) : Line {
        override val key = task.id
    }
}

/** Ein eben abgehakter Eintrag. Er bleibt kurz stehen, damit man sieht, was passiert ist. */
private class Closing(val task: Task) {
    var folding by mutableStateOf(false)
}

@Composable
fun HomeScreen(
    tasks: List<Task>,
    today: LocalDate,
    desk: Desk,
    onSettings: () -> Unit,
    composer: ComposerState = rememberComposerState(desk::now),
    /** Eintrag, der von außen aufgerufen wurde. */
    requested: String? = null,
    onRequestShown: () -> Unit = {},
    banner: @Composable () -> Unit = {},
) {
    val colors = LocalColors.current
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val keyboard = LocalSoftwareKeyboardController.current

    var composing by rememberSaveable { mutableStateOf(false) }
    var showDone by rememberSaveable { mutableStateOf(false) }
    var openId by rememberSaveable { mutableStateOf<String?>(null) }
    var postponing by remember { mutableStateOf<Task?>(null) }
    var picking by remember { mutableStateOf(false) }
    val closing = remember { mutableStateMapOf<String, Closing>() }

    // Während des Ziehens gilt die eigene Reihenfolge, danach wieder die gespeicherte.
    var dragged by remember { mutableStateOf<List<Line>?>(null) }
    val settled by remember(tasks, today, showDone) {
        derivedStateOf { lines(tasks.map { closing[it.id]?.task ?: it }, today, showDone) }
    }
    val lines = dragged ?: settled

    val list = rememberLazyListState()
    BackToTop(list)
    val reorder = rememberReorderableLazyListState(list) { from, to ->
        val order = dragged ?: return@rememberReorderableLazyListState
        val a = order.indexOfFirst { it.key == from.key }
        val b = order.indexOfFirst { it.key == to.key }
        if (a < 0 || b < 0) return@rememberReorderableLazyListState
        dragged = order.toMutableList().apply { add(b, removeAt(a)) }.withSections()
        haptics.performHapticFeedback(HapticFeedbackType.SegmentFrequentTick)
    }

    fun tick(task: Task) {
        if (task.id in closing) return
        val entry = Closing(task)
        closing[task.id] = entry
        haptics.performHapticFeedback(HapticFeedbackType.Confirm)
        desk.complete(task)
        scope.launch {
            delay(650)
            entry.folding = true
            delay(280)
            closing.remove(task.id)
        }
    }

    fun drop(id: String) {
        val order = dragged ?: return
        val section = order.filterIsInstance<Line.Entry>().first { it.key == id }.section
        val ids = order.filterIsInstance<Line.Entry>().filter { it.section == section }.map { it.task.id }
        desk.arrange(id, section, ids) { dragged = null }
    }

    BackHandler(composing) { composing = false }
    CloseWithKeyboard(composing && !picking && composer.field.text.isEmpty()) { composing = false }

    Box(Modifier.fillMaxSize()) {
        val top by remember(lines) { derivedStateOf { lines.sectionAt(list) } }
        LazyColumn(
            state = list,
            contentPadding = PaddingValues(bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + 104.dp),
            modifier = Modifier
                .fillMaxSize()
                .drawBehind { drawRect(colors[lines.firstSection(list)].paper) },
        ) {
            items(lines, key = { it.key }, contentType = { it::class }) { line ->
                when (line) {
                    is Line.Head -> if (line.section == Section.DRAN) {
                        DranHead(line.count, today, onSettings, banner)
                    } else {
                        ReorderableItem(reorder, line.key, animateItemModifier = Modifier.animateItem(null, fadeOutSpec = null)) {
                            SheetHead(line.section.label, line.count, colors[line.section])
                        }
                    }

                    is Line.Empty -> EmptyHint(line.section, first = tasks.isEmpty(), Modifier.animateItem(fadeOutSpec = null))

                    is Line.Entry -> ReorderableItem(reorder, line.key) { isDragging ->
                        val closed = closing[line.task.id]
                        val folding = closed?.folding == true
                        val fold = animateFloatAsState(if (folding) 1f else 0f, tween(260), label = "fold")
                        val lift = animateFloatAsState(if (isDragging) 1f else 0f, label = "lift")
                        SwipeBox(
                            sheet = colors[line.section],
                            right = Icons.Check,
                            left = Icons.Clock,
                            onRight = { tick(line.task) },
                            onLeft = { postponing = line.task },
                            enabled = closed == null && dragged == null,
                            modifier = Modifier
                                .folded(folding) { fold.value }
                                .besideCutout()
                                .lifted(colors[line.section].paper) { lift.value }
                                .clickable(role = Role.Button) { openId = line.task.id }
                                .longPressDraggableHandle(
                                    onDragStarted = {
                                        dragged = settled
                                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                    },
                                    onDragStopped = {
                                        haptics.performHapticFeedback(HapticFeedbackType.GestureEnd)
                                        drop(line.task.id)
                                    },
                                )
                                .semantics {
                                    customActions = listOf(
                                        CustomAccessibilityAction("Erledigt") { tick(line.task); true },
                                        CustomAccessibilityAction("Verschieben") { postponing = line.task; true },
                                    )
                                },
                        ) {
                            TaskRow(line.task, line.section, today, ticked = closed != null, onTick = {
                                if (closed == null) tick(line.task) else { closing.remove(line.task.id); desk.undo() }
                            })
                        }
                    }

                    is Line.DoneHead -> SheetHead(
                        title = "Erledigt",
                        count = line.count,
                        sheet = colors.done,
                        modifier = Modifier.animateItem(null, fadeOutSpec = null),
                        open = showDone,
                        onClick = { showDone = !showDone },
                    )

                    is Line.DoneEntry -> TaskRow(
                        task = line.task,
                        place = null,
                        today = today,
                        ticked = true,
                        onTick = { desk.reopen(line.task) },
                        modifier = Modifier.animateItem().besideCutout().clickable { openId = line.task.id },
                    )
                }
            }
        }

        // Unten läuft die Liste weich aus, statt hinter der Eingabe abgeschnitten zu wirken.
        val bottom by remember(lines) { derivedStateOf { lines.lastSection(list) } }
        val fade by animateColorAsState(colors[bottom].paper, label = "fade")
        Spacer(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + 104.dp).drawBehind {
                drawRect(Brush.verticalGradient(0f to fade.copy(alpha = 0f), 0.55f to fade.copy(alpha = 0.92f), 1f to fade))
            },
        )

        // Damit die Uhr oben lesbar bleibt, wenn die Liste darunter durchläuft.
        val scrolled by remember { derivedStateOf { list.firstVisibleItemIndex > 0 || list.firstVisibleItemScrollOffset > 20 } }
        val shade by animateColorAsState(colors[top].paper.copy(alpha = if (scrolled) 0.94f else 0f), label = "shade")
        Spacer(
            Modifier.fillMaxWidth().height(WindowInsets.statusBars.asPaddingValues().calculateTopPadding()).drawBehind { drawRect(shade) },
        )

        Column(
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding().besideCutout().padding(start = 14.dp, end = 14.dp, bottom = 14.dp),
        ) {
            NoticeBar(desk, visible = !composing) { closing.clear(); desk.undo() }
            InputPill(composer, onClick = { composing = true })
        }

        AnimatedVisibility(composing, enter = fadeIn(), exit = fadeOut()) {
            Spacer(
                Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.45f)).pointerInput(Unit) {
                    detectTapGestures { composing = false; keyboard?.hide() }
                },
            )
        }
        AnimatedVisibility(
            visible = composing,
            enter = slideInVertically(tween(220)) { it },
            exit = slideOutVertically(tween(180)) { it },
            modifier = Modifier.align(Alignment.BottomCenter),
        ) {
            Composer(composer, today, onAdd = desk::add, onPickSchedule = { picking = true })
        }
    }

    LaunchedEffect(requested) {
        if (requested == null) return@LaunchedEffect
        composing = false
        openId = requested
        onRequestShown()
    }
    LaunchedEffect(composing) { if (composing) desk.dismissNotice() else composer.section = null }

    if (picking) {
        ScheduleSheet(
            title = "Wann?",
            sheet = colors[composer.reading.section],
            now = desk.now(),
            waiting = composer.reading.section == Section.WARTEN,
            onPick = { composer.schedule = it },
            onDismiss = { picking = false; composer.refocus() },
        )
    }
    postponing?.let { task ->
        ScheduleSheet(
            title = if (task.section == Section.WARTEN) "Wann nachhaken?" else "Wann wieder?",
            sheet = colors[task.place(today)],
            now = desk.now(),
            waiting = task.section == Section.WARTEN,
            onPick = { desk.postpone(task, it) },
            onDismiss = { postponing = null },
        )
    }
    tasks.find { it.id == openId }?.let { task ->
        DetailSheet(task, today, desk, onComplete = ::tick, onDismiss = { openId = null })
    }
}

/** Klappt die Zeile nach oben weg, sobald sie [folding] ist, [amount] von 0 bis 1. */
private fun Modifier.folded(folding: Boolean, amount: () -> Float) = (if (folding) clipToBounds() else this).layout { measurable, constraints ->
    val row = measurable.measure(constraints)
    val height = (row.height * (1 - amount())).roundToInt()
    layout(row.width, height) {
        row.placeWithLayer(0, height - row.height) { alpha = (1 - amount() * 1.6f).coerceIn(0f, 1f) }
    }
}

/** Beim Ziehen liegt die Zeile als eigene Karte über den anderen, [amount] von 0 bis 1. */
private fun Modifier.lifted(paper: Color, amount: () -> Float) = graphicsLayer {
    val up = amount()
    scaleX = 1 + 0.02f * up
    scaleY = scaleX
    shadowElevation = 10.dp.toPx() * up
    shape = Card
    clip = up > 0f
}.drawBehind { if (amount() > 0f) drawRect(paper) }

private val Card = object : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density) = with(density) {
        Outline.Rounded(RoundRect(10.dp.toPx(), 0f, size.width - 10.dp.toPx(), size.height, CornerRadius(18.dp.toPx())))
    }
}

private fun lines(tasks: List<Task>, today: LocalDate, showDone: Boolean): List<Line> = buildList {
    val board = tasks.toBoard(today)
    Section.entries.forEach { section ->
        add(Line.Head(section, board[section].size))
        if (board[section].isEmpty()) add(Line.Empty(section))
        board[section].mapTo(this) { Line.Entry(it, section) }
    }
    if (board.done.isNotEmpty()) {
        add(Line.DoneHead(board.done.size))
        if (showDone) board.done.mapTo(this) { Line.DoneEntry(it) }
    }
}

/** Ordnet nach dem Ziehen jeden Eintrag dem Abschnitt zu, unter dessen Überschrift er liegt. */
private fun List<Line>.withSections(): List<Line> {
    var section = Section.DRAN
    return map { line ->
        if (line is Line.Head) section = line.section
        if (line is Line.Entry && line.section != section) line.copy(section = section) else line
    }
}

private val Line.section: Section? get() = when (this) {
    is Line.Head -> section
    is Line.Entry -> section
    is Line.Empty -> section
    is Line.DoneHead, is Line.DoneEntry -> null
}

/** Wer nach einer Weile wiederkommt, will den Überblick und nicht die Stelle, an der die Liste zuletzt stand. */
@Composable
private fun BackToTop(list: LazyListState) {
    var leftAt by rememberSaveable { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LifecycleStartEffect(list) {
        if (SystemClock.elapsedRealtime() - leftAt > 5 * 60_000) list.requestScrollToItem(0)
        onStopOrDispose { leftAt = SystemClock.elapsedRealtime() }
    }
}

private fun List<Line>.firstSection(list: LazyListState): Section? = getOrNull(list.firstVisibleItemIndex)?.section

/** Der Bogen, der gerade ganz oben am Bildschirm liegt. */
private fun List<Line>.sectionAt(list: LazyListState): Section? {
    val item = list.layoutInfo.visibleItemsInfo.lastOrNull { it.offset <= 60 } ?: return firstOrNull()?.section
    return getOrNull(item.index)?.section
}

/** Der Bogen, der unten hinter der Eingabe liegt. */
private fun List<Line>.lastSection(list: LazyListState): Section? {
    val layout = list.layoutInfo
    val item = layout.visibleItemsInfo.lastOrNull { it.offset < layout.viewportSize.height - 200 } ?: return firstOrNull()?.section
    return getOrNull(item.index)?.section
}

@Composable
private fun DranHead(count: Int, today: LocalDate, onSettings: () -> Unit, banner: @Composable () -> Unit) {
    val sheet = LocalColors.current.dran
    Column(Modifier.statusBarsPadding().besideCutout()) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth().padding(start = 22.dp, end = 10.dp, top = 14.dp),
        ) {
            BasicText(today.headline(), style = Type.small.copy(color = sheet.ink.copy(alpha = 0.72f)), modifier = Modifier.weight(1f))
            RoundButton(Icons.Sliders, "Einstellungen", onSettings, sheet.ink)
        }
        Title("Dran", count, sheet, hero = true, Modifier.padding(start = 22.dp, end = 22.dp, bottom = 4.dp))
        banner()
    }
}

@Composable
private fun SheetHead(
    title: String,
    count: Int,
    sheet: Sheet,
    modifier: Modifier = Modifier,
    open: Boolean? = null,
    onClick: () -> Unit = {},
) {
    val radius = with(LocalDensity.current) { CornerRadius(30.dp.toPx()) }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .fillMaxWidth()
            .padding(top = 14.dp)
            // Der Bogen reicht bis ganz nach unten, der nächste legt sich darüber.
            .drawBehind { drawRoundRect(sheet.paper, size = Size(size.width, 20_000f), cornerRadius = radius) }
            .clickable(enabled = open != null, role = Role.Button, onClick = onClick)
            .besideCutout()
            .padding(start = 22.dp, end = 22.dp, top = 19.dp, bottom = 6.dp),
    ) {
        Title(title, count, sheet, hero = false, Modifier.weight(1f))
        if (open != null) {
            val turn by animateFloatAsState(if (open) 180f else 0f, label = "turn")
            Symbol(Icons.Down, sheet.ink, Modifier.rotate(turn))
        }
    }
}

@Composable
private fun Title(text: String, count: Int, sheet: Sheet, hero: Boolean, modifier: Modifier) {
    val style = if (hero) Type.hero else Type.heading
    Row(modifier.semantics(mergeDescendants = true) { heading() }) {
        BasicText(text, style = style.copy(color = sheet.accent))
        if (count > 0) {
            BasicText("$count", style = style.copy(color = sheet.accent.copy(alpha = 0.42f)), modifier = Modifier.padding(start = if (hero) 14.dp else 9.dp))
        }
    }
}

@Composable
private fun EmptyHint(section: Section, first: Boolean, modifier: Modifier) {
    val sheet = LocalColors.current[section]
    val text = when (section) {
        Section.DRAN -> if (first) "Tipp unten ein, was ansteht." else "Nichts dran."
        Section.WARTEN -> "Rücksendungen, Geld, Briefe: alles, worauf du wartest."
        Section.SPAETER -> "Alles, was noch Zeit hat."
    }
    BasicText(
        text,
        style = Type.entry.copy(color = sheet.ink.copy(alpha = 0.7f)),
        modifier = modifier.fillMaxWidth().besideCutout().padding(start = 22.dp, end = 40.dp, top = 6.dp, bottom = 16.dp),
    )
}

@Composable
private fun InputPill(composer: ComposerState, onClick: () -> Unit) {
    val colors = LocalColors.current
    // Liegt noch Angefangenes in der Eingabe, steht es hier, sonst sucht man es.
    val started by remember(composer) { derivedStateOf { composer.field.text.lineSequence().firstOrNull { it.isNotBlank() } } }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .height(62.dp)
            .clip(CircleShape)
            .background(colors.bar)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(start = 24.dp, end = 19.dp),
    ) {
        BasicText(
            started?.let { "${it.trim()} …" } ?: "Was steht an?",
            style = Type.entry.copy(color = colors.onBar),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).padding(end = 14.dp),
        )
        Symbol(Icons.Plus, colors.onBar)
    }
}

@Composable
private fun NoticeBar(desk: Desk, visible: Boolean, onUndo: () -> Unit) {
    val colors = LocalColors.current
    val current = desk.notice
    // Der Text bleibt stehen, während die Leiste ausblendet.
    var shown by remember { mutableStateOf(current) }
    if (current != null) shown = current
    LaunchedEffect(current) {
        if (current != null) {
            delay(5000)
            desk.dismissNotice()
        }
    }
    AnimatedVisibility(visible && current != null, enter = fadeIn() + slideInVertically { it / 2 }, exit = fadeOut()) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth().shadow(10.dp, CircleShape).background(lerp(colors.done.paper, colors.done.ink, 0.08f)).catchTaps().padding(start = 22.dp, end = 6.dp, top = 5.dp, bottom = 5.dp),
        ) {
            BasicText(shown?.text.orEmpty(), style = Type.label.copy(color = colors.done.ink), modifier = Modifier.weight(1f))
            Chip("Zurück", selected = false, sheet = colors.done, icon = Icons.Undo, onClick = onUndo)
        }
    }
}

/** Wer die Tastatur zuklappt, ohne etwas getippt zu haben, will auch die Eingabe los sein. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CloseWithKeyboard(active: Boolean, onClose: () -> Unit) {
    val visible = WindowInsets.isImeVisible
    var wasVisible by remember { mutableStateOf(false) }
    LaunchedEffect(visible, active) {
        if (!active) wasVisible = visible
        if (visible) wasVisible = true else if (active && wasVisible) { wasVisible = false; onClose() }
    }
}
