package de.morgy93.dran

import android.appwidget.AppWidgetHostView
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.AdaptiveIconDrawable
import android.view.View.MeasureSpec.EXACTLY
import android.view.View.MeasureSpec.makeMeasureSpec
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.RemoteViews
import androidx.activity.ComponentActivity
import com.github.takahirom.roborazzi.captureRoboImage
import de.morgy93.dran.widget.BoardWidget
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class WidgetTest {
    private fun shoot(name: String, night: Boolean = false, height: Int = 420, views: (Context) -> RemoteViews) {
        if (night) RuntimeEnvironment.setQualifiers("+night")
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
        val density = activity.resources.displayMetrics.density
        val host = AppWidgetHostView(activity)
        host.addView(views(activity).apply(activity, host))
        val frame = FrameLayout(activity).apply { setBackgroundColor(Color.GRAY); addView(host) }
        activity.setContentView(frame)
        val w = (370 * density).toInt()
        val h = (height * density).toInt()
        frame.measure(makeMeasureSpec(w, EXACTLY), makeMeasureSpec(h, EXACTLY))
        frame.layout(0, 0, w, h)
        frame.captureRoboImage("build/bilder/$name.png")
    }

    @Test
    fun light() = shoot("widget") { BoardWidget.views(it, Samples.tasks, Samples.today) }

    @Test
    fun dark() = shoot("widget-dark", night = true) { BoardWidget.views(it, Samples.tasks, Samples.today) }

    @Test
    fun small() = shoot("widget-klein", height = 200) { BoardWidget.views(it, Samples.tasks.takeLast(4), Samples.today) }

    @Test
    fun dateFirst() = shoot("widget-datum") { BoardWidget.views(it, Samples.tasks.drop(3), Samples.today) }

    @Test
    fun preview() = shoot("widget-vorschau") { RemoteViews(it.packageName, R.layout.widget_preview) }

    @Test
    fun icon() {
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
        val icon = activity.getDrawable(R.mipmap.ic_launcher) as AdaptiveIconDrawable
        val row = LinearLayout(activity).apply {
            setBackgroundColor(Color.DKGRAY)
            listOf(icon, icon.monochrome, activity.getDrawable(R.drawable.splash), activity.getDrawable(R.drawable.shortcut_waiting)).forEach {
                addView(ImageView(activity).apply { setImageDrawable(it) }, 260, 260)
            }
        }
        row.measure(makeMeasureSpec(1040, EXACTLY), makeMeasureSpec(260, EXACTLY))
        row.layout(0, 0, 1040, 260)
        row.captureRoboImage("build/bilder/icon.png")
    }
}
