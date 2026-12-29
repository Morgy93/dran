package de.morgy93.dran.ui

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import de.morgy93.dran.data.Section
import de.morgy93.dran.data.Stored
import de.morgy93.dran.data.Task
import de.morgy93.dran.data.add
import de.morgy93.dran.data.afterText
import de.morgy93.dran.data.arrange
import de.morgy93.dran.data.clock
import de.morgy93.dran.data.complete
import de.morgy93.dran.data.edit
import de.morgy93.dran.data.onDay
import de.morgy93.dran.data.postponedTo
import de.morgy93.dran.data.remove
import de.morgy93.dran.data.reopen
import de.morgy93.dran.data.revert
import de.morgy93.dran.input.Schedule
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.LocalDateTime

/** Verbindet die Oberfläche mit der gespeicherten Liste und merkt sich den letzten Schritt. */
@Stable
class Desk(
    private val store: Stored<List<Task>>,
    private val scope: CoroutineScope,
    private val clock: () -> LocalDateTime = LocalDateTime::now,
) {
    /** Kurze Meldung unten, solange sich der letzte Schritt zurücknehmen lässt. */
    var notice by mutableStateOf<Notice?>(null)
        private set

    class Notice(val text: String, internal val change: Stored.Change<List<Task>>)

    fun now(): LocalDateTime = clock()

    fun add(tasks: List<Task>) = change { list -> tasks.asReversed().fold(list) { all, task -> all.add(task) } }

    fun complete(task: Task) {
        val now = now()
        val today = now.toLocalDate()
        change({ after ->
            val next = after.find { it.id == task.id && !it.isDone }?.date
            when {
                next != null -> "Erledigt, wieder ${next.onDay(today)}"
                task.section == Section.WARTEN -> "Da ${task.since.afterText(today)}"
                else -> "Erledigt"
            }
        }) { it.complete(task.id, now) }
    }

    fun reopen(task: Task) = change { it.reopen(task.id) }

    fun postpone(task: Task, schedule: Schedule) {
        val today = now().toLocalDate()
        val day = schedule.date?.onDay(today)
        val text = when {
            day == null -> "Ohne Termin"
            task.section == Section.WARTEN -> "Nachhaken $day"
            schedule.date == today && schedule.time != null -> "Erinnert um ${schedule.time.clock()}"
            else -> "Kommt $day wieder"
        }
        change({ text }) { list ->
            list.edit(task.id) {
                val moved = it.postponedTo(schedule.date, schedule.time, today)
                if (schedule.date == null && it.section != Section.WARTEN) moved.copy(section = Section.SPAETER) else moved
            }
        }
    }

    fun edit(id: String, how: (Task) -> Task) = change { list -> list.edit(id, how) }

    fun remove(task: Task) = change({ "Gelöscht" }) { it.remove(task.id) }

    fun clearDone() = change({ "Erledigtes gelöscht" }) { list -> list.filterNot { it.isDone } }

    fun arrange(id: String, section: Section, ids: List<String>, then: () -> Unit) {
        val today: LocalDate = now().toLocalDate()
        scope.launch {
            store.update { it.arrange(id, section, ids, today) }
            then()
        }
    }

    fun undo() {
        val step = notice?.change ?: return
        notice = null
        change { it.revert(step.before, step.after) }
    }

    fun dismissNotice() {
        notice = null
    }

    private fun change(notice: ((List<Task>) -> String)? = null, how: (List<Task>) -> List<Task>) {
        scope.launch {
            val step = store.update(how)
            if (notice != null && step.before != step.after) this@Desk.notice = Notice(notice(step.after), step)
        }
    }
}
