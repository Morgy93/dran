package de.morgy93.dran

import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import de.morgy93.dran.data.toBoard
import kotlinx.coroutines.launch
import java.time.LocalDate

/** Kachel in den Schnelleinstellungen: wischen, tippen, eintragen. */
class QuickAddTile : TileService() {
    override fun onStartListening() {
        dran.scope.launch {
            val open = dran.tasks.ready().toBoard(LocalDate.now()).dran.size
            qsTile?.apply {
                state = Tile.STATE_INACTIVE
                subtitle = if (open == 0) "Nichts dran" else "$open dran"
                updateTile()
            }
        }
    }

    override fun onClick() = startActivityAndCollapse(QuickAddActivity.pending(this))
}
