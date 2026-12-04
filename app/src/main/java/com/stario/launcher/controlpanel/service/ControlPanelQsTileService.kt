package com.stario.launcher.controlpanel.service

import android.annotation.SuppressLint
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.stario.launcher.controlpanel.overlay.ControlPanelHost
import com.stario.launcher.controlpanel.root.PersistentRootShell
import com.stario.launcher.controlpanel.ui.setup.ControlPanelSetupActivity

/**
 * Quick Settings Tile proxy allowing one-tap launch of the Control Panel
 * directly from the system Quick Settings bar.
 */
class ControlPanelQsTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        qsTile?.apply {
            state = Tile.STATE_ACTIVE
            label = "Control Panel"
            updateTile()
        }
    }

    @SuppressLint("StartActivityAndCollapseDeprecated")
    override fun onClick() {
        super.onClick()
        val canShowOverlay = android.provider.Settings.canDrawOverlays(this) ||
            ControlPanelHost.getAccessibilityService() != null

        if (canShowOverlay) {
            if (PersistentRootShell.state.value.isGranted) {
                PersistentRootShell.execAsync("cmd statusbar collapse")
            }
            ControlPanelHost.open(this)
        } else {
            val setupIntent = Intent(this, ControlPanelSetupActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startActivityAndCollapse(
                    android.app.PendingIntent.getActivity(
                        this,
                        0,
                        setupIntent,
                        android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT
                    )
                )
            } else {
                startActivityAndCollapse(setupIntent)
            }
        }
    }
}
