package com.example.ttdpicker

import android.app.PendingIntent
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import android.provider.Settings
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.widget.Toast

class PickerTileService : TileService() {

    override fun onStartListening() {
        val t = qsTile ?: return
        t.icon = Icon.createWithResource(this, android.R.drawable.ic_menu_edit)
        t.label = "Elite Vittal Fill"
        t.state = Tile.STATE_INACTIVE
        t.updateTile()
    }

    override fun onClick() {
        val svc = PickerService.instance
        Report.append(this, "tile pressed (service " + (if (svc == null) "OFF" else "on") + ")")
        if (A11y.runWhenReady(this, true, 4)) return
        Toast.makeText(this, "Turn on Elite Vittal, then pull down and press the tile again", Toast.LENGTH_LONG).show()
        val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= 34) {
            startActivityAndCollapse(PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE))
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }
}
