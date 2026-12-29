package de.morgy93.dran.widget

import android.app.Activity
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.core.net.toUri
import de.morgy93.dran.MainActivity
import de.morgy93.dran.data.complete
import de.morgy93.dran.dran
import java.time.LocalDateTime
import kotlinx.coroutines.launch

/**
 * Nimmt jeden Tipp aus der Widget-Liste entgegen, ohne selbst sichtbar zu werden. Eine Liste kennt
 * nur ein gemeinsames Ziel für alle Tipps, es muss also abhaken und die App öffnen können.
 */
class TapActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val id = intent.data?.lastPathSegment
        if (intent.data?.host == TICK && id != null) {
            dran.scope.launch { dran.tasks.update { it.complete(id, LocalDateTime.now()) } }
        } else {
            startActivity(Intent(this, MainActivity::class.java).setAction(Intent.ACTION_VIEW).setData(intent.data).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
        finish()
    }

    companion object {
        private const val TICK = "abhaken"

        fun tick(id: String): Intent = Intent().setData("dran://$TICK/$id".toUri())
        fun open(id: String?): Intent = Intent().setData(id?.let { "dran://eintrag/$it".toUri() })

        fun template(context: Context): PendingIntent = PendingIntent.getActivity(
            context,
            0,
            Intent(context, TapActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_MULTIPLE_TASK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
        )
    }
}
