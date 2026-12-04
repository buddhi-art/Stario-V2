package com.stario.launcher.controlpanel.data

/**
 * Tile identifiers for the One UI 9 Control Panel quick toggle grid.
 *
 * The first 8 entries in [ControlPanelConfig.activeTiles] appear in the collapsed 4x2 grid
 * matching the reference layout:
 * Auto-rotate, Airplane mode, Flashlight, Mobile Data, Mobile Hotspot, Power Saving, Location, Screen Recorder.
 */
enum class QuickTileId(val key: String, val defaultLabel: String) {
    AUTO_ROTATE("auto_rotate", "Auto-rotate"),
    AIRPLANE_MODE("airplane_mode", "Airplane mode"),
    FLASHLIGHT("flashlight", "Flashlight"),
    MOBILE_DATA("mobile_data", "Mobile data"),
    HOTSPOT("hotspot", "Mobile Hotspot"),
    POWER_SAVING("power_saving", "Power saving"),
    LOCATION("location", "Location"),
    SCREEN_RECORDER("screen_recorder", "Screen recorder"),

    // Page 2+ / expanded tiles
    NFC("nfc", "NFC"),
    DND("dnd", "Do not disturb"),
    EXTRA_DIM("extra_dim", "Extra dim"),
    AUTO_SYNC("auto_sync", "Auto-sync"),
    INVERT_COLORS("invert_colors", "Invert colors"),
    CAFFEINE("caffeine", "Caffeine"),
    ADB_WIRELESS("adb_wireless", "Wireless ADB"),
    USB_TETHERING("usb_tethering", "USB tethering"),
    SCREEN_LOCK("screen_lock", "Lock screen"),
    VPN("vpn", "VPN");

    companion object {
        fun fromKey(key: String): QuickTileId? = entries.firstOrNull { it.key == key }

        val defaultActiveTiles: List<QuickTileId> = listOf(
            AUTO_ROTATE,
            AIRPLANE_MODE,
            FLASHLIGHT,
            MOBILE_DATA,
            HOTSPOT,
            POWER_SAVING,
            LOCATION,
            SCREEN_RECORDER,
            NFC,
            DND,
            EXTRA_DIM,
            AUTO_SYNC,
            INVERT_COLORS,
            CAFFEINE,
            ADB_WIRELESS,
            USB_TETHERING
        )

        val defaultAvailableTiles: List<QuickTileId> = listOf(
            SCREEN_LOCK,
            VPN
        )
    }
}

enum class PanelPullDownStyle(val key: String) {
    TOGETHER("together"),
    SEPARATE("separate");

    companion object {
        fun fromKey(key: String): PanelPullDownStyle =
            entries.firstOrNull { it.key == key } ?: SEPARATE
    }
}

enum class TriggerSide(val key: String) {
    RIGHT("right"),
    LEFT("left"),
    FULL_TOP("full_top");

    companion object {
        fun fromKey(key: String): TriggerSide =
            entries.firstOrNull { it.key == key } ?: RIGHT
    }
}

data class ControlPanelConfig(
    val schemaVersion: Int = 1,
    val overlayEnabled: Boolean = true,
    val pullDownStyle: PanelPullDownStyle = PanelPullDownStyle.SEPARATE,
    val triggerSide: TriggerSide = TriggerSide.RIGHT,
    val triggerWidthFraction: Float = 0.48f,
    val triggerHeightDp: Int = 28,
    val extraDimIntensity: Int = 55,
    val redactLockscreenNotificationsWithPrivacy: Boolean = true,
    val activeTiles: List<QuickTileId> = QuickTileId.defaultActiveTiles,
    val availableTiles: List<QuickTileId> = QuickTileId.defaultAvailableTiles,
    val onboardingCompleted: Boolean = false
)
