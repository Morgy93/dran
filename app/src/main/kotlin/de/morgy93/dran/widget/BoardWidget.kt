package de.morgy93.dran.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.View
import android.widget.RemoteViews
import androidx.core.graphics.createBitmap
import de.morgy93.dran.QuickAddActivity
import de.morgy93.dran.R
import de.morgy93.dran.data.Section
import de.morgy93.dran.data.Task
import de.morgy93.dran.data.details
import de.morgy93.dran.data.figure
import de.morgy93.dran.data.toBoard
import de.morgy93.dran.dran
import de.morgy93.dran.ui.label
import java.time.LocalDate
import kotlin.math.ceil
import kotlinx.coroutines.launch

/** Die Liste auf dem Startbildschirm, mit denselben Bögen wie in der App. */
class BoardWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        val pending = goAsync()
        context.dran.scope.launch {
            refresh(context, context.dran.tasks.ready())
            pending.finish()
        }
    }

    companion object {
        /** Mehr passt nicht sinnvoll auf einen Startbildschirm und hält die Übergabe klein. */
        private const val MAX_ROWS = 40

        fun refresh(context: Context, list: List<Task>) {
            val manager = AppWidgetManager.getInstance(context) ?: return
            val ids = manager.getAppWidgetIds(ComponentName(context, BoardWidget::class.java))
            if (ids.isNotEmpty()) manager.updateAppWidget(ids, views(context, list, LocalDate.now()))
        }

        fun views(context: Context, list: List<Task>, today: LocalDate): RemoteViews {
            val board = list.toBoard(today)
            val shown = Section.entries.filter { it == Section.DRAN || board[it].isNotEmpty() }
            val rows = RemoteViews.RemoteCollectionItems.Builder().setHasStableIds(true).setViewTypeCount(3)
            shown.forEach { section ->
                rows.addItem(-1L - section.ordinal, head(context, section, board[section].size, shown))
                if (board[section].isEmpty()) {
                    rows.addItem(-9, RemoteViews(context.packageName, R.layout.widget_empty).apply {
                        setTextViewText(R.id.empty, "Nichts dran.")
                        setInt(R.id.empty, "setBackgroundResource", section.paper)
                    })
                }
                board[section].take(MAX_ROWS).forEach { rows.addItem(it.id.hashCode().toLong() and 0xFFFFFFFFL, row(context, it, section, today)) }
            }
            return RemoteViews(context.packageName, R.layout.widget_board).apply {
                setRemoteAdapter(R.id.list, rows.build())
                setPendingIntentTemplate(R.id.list, TapActivity.template(context))
                setOnClickPendingIntent(R.id.plus, QuickAddActivity.pending(context))
                // Unter der letzten Zeile geht ihr Bogen weiter.
                setColorStateList(android.R.id.background, "setBackgroundTintList", shown.last().paper)
            }
        }

        private fun row(context: Context, task: Task, section: Section, today: LocalDate) =
            RemoteViews(context.packageName, R.layout.widget_entry).apply {
                setInt(R.id.row, "setBackgroundResource", section.paper)
                setTextViewText(R.id.title, task.title)

                val details = task.details(section, today)
                setTextViewText(R.id.details, details.text)
                setViewVisibility(R.id.details, if (details.text.isEmpty()) View.GONE else View.VISIBLE)
                setColor(R.id.details, "setTextColor", if (details.overdue) R.color.alarm else R.color.ink_soft)

                val figure = task.figure(section, today)
                setViewVisibility(R.id.figure, if (figure == null) View.GONE else View.VISIBLE)
                setTextViewText(R.id.number, figure?.number)
                setTextViewText(R.id.unit, figure?.unit)
                setViewVisibility(R.id.unit, if (figure?.unit == null) View.GONE else View.VISIBLE)

                setContentDescription(R.id.tick, "${task.title} abhaken")
                setOnClickFillInIntent(R.id.tick, TapActivity.tick(task.id))
                setOnClickFillInIntent(R.id.text, TapActivity.open(task.id))
            }

        private fun head(context: Context, section: Section, count: Int, shown: List<Section>) =
            RemoteViews(context.packageName, R.layout.widget_head).apply {
                val background = when (section) {
                    Section.DRAN -> R.color.paper_dran
                    Section.WARTEN -> R.drawable.widget_head_warten
                    Section.SPAETER -> if (Section.WARTEN in shown) R.drawable.widget_head_spaeter else R.drawable.widget_head_spaeter_first
                }
                setInt(R.id.head, "setBackgroundResource", background)
                setImageViewBitmap(R.id.title, title(context, section.label, count))
                setColorStateList(R.id.title, "setImageTintList", section.accent)
                setContentDescription(R.id.title, "${section.label}, $count")
                setOnClickFillInIntent(R.id.head, TapActivity.open(null))
            }

        /** Widgets können keine eigenen Schriften, deshalb kommt die Überschrift als Bild. */
        private fun title(context: Context, text: String, count: Int): Bitmap {
            val density = context.resources.displayMetrics.density
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                typeface = context.resources.getFont(R.font.bricolage)
                fontVariationSettings = "'wght' 800, 'wdth' 88, 'opsz' 48"
                textSize = 27 * density
                letterSpacing = -0.03f
                color = Color.BLACK
            }
            val number = if (count == 0) "" else "$count"
            val gap = 7 * density
            val first = paint.measureText(text)
            val width = ceil(first + gap + paint.measureText(number)).toInt()
            val metrics = paint.fontMetrics
            val bitmap = createBitmap(width, ceil(metrics.descent - metrics.ascent).toInt())
            bitmap.density = context.resources.displayMetrics.densityDpi
            Canvas(bitmap).apply {
                drawText(text, 0f, -metrics.ascent, paint)
                paint.alpha = 107
                drawText(number, first + gap, -metrics.ascent, paint)
            }
            return bitmap
        }

        private val Section.paper get() = when (this) {
            Section.DRAN -> R.color.paper_dran
            Section.WARTEN -> R.color.paper_warten
            Section.SPAETER -> R.color.paper_spaeter
        }

        private val Section.accent get() = when (this) {
            Section.DRAN -> R.color.accent_dran
            Section.WARTEN -> R.color.accent_warten
            Section.SPAETER -> R.color.accent_spaeter
        }
    }
}
