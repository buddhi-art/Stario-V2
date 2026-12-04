package com.stario.launcher.controlpanel.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

/**
 * High-contrast, 100% opaque One UI 9 Dual-Shade palettes.
 * Zero blur and zero alpha transparency for locked 60/120fps performance on mid-range GPUs.
 */
@Immutable
data class OneUi9Palette(
    val isDark: Boolean,
    val scrimColor: Color,
    val cardFill: Color,
    val cardFillElevated: Color,
    val cardFillSelected: Color,
    val iconWellInactive: Color,
    val tileCircleInactive: Color,
    val activeSurface: Color,
    val activeGlyph: Color,
    val primaryTextOnGlass: Color,
    val secondaryTextOnGlass: Color,
    val sliderTrackFill: Color,
    val sliderCapsuleColor: Color,
    val sliderGlyph: Color,
    val borderColor: Color,
    val dragHandleColor: Color,
    val statusBarText: Color
)

object OneUi9Themes {

    val Light = OneUi9Palette(
        isDark = false,
        scrimColor = Color(0xFF919BA6),
        cardFill = Color(0xFF747E8A),
        cardFillElevated = Color(0xFF646E7A),
        cardFillSelected = Color(0xFF818C99),
        iconWellInactive = Color(0xFF56606C),
        tileCircleInactive = Color(0xFF5B6572),
        activeSurface = Color(0xFFFFFFFF),
        activeGlyph = Color(0xFF1C1C1E),
        primaryTextOnGlass = Color(0xFFFFFFFF),
        secondaryTextOnGlass = Color(0xFFE3E8EF),
        sliderTrackFill = Color(0xFFB3BCC6),
        sliderCapsuleColor = Color(0xFFFFFFFF),
        sliderGlyph = Color(0xFF1C1C1E),
        borderColor = Color(0xFF828C99),
        dragHandleColor = Color(0xFFCFD6DF),
        statusBarText = Color(0xFFFFFFFF)
    )

    val Dark = OneUi9Palette(
        isDark = true,
        scrimColor = Color(0xFF0E1014),
        cardFill = Color(0xFF1C2027),
        cardFillElevated = Color(0xFF242A33),
        cardFillSelected = Color(0xFF333B47),
        iconWellInactive = Color(0xFF2B323D),
        tileCircleInactive = Color(0xFF2F3743),
        activeSurface = Color(0xFFFFFFFF),
        activeGlyph = Color(0xFF1C1C1E),
        primaryTextOnGlass = Color(0xFFFFFFFF),
        secondaryTextOnGlass = Color(0xFFAAB3C0),
        sliderTrackFill = Color(0xFF2F353F),
        sliderCapsuleColor = Color(0xFFF5F6F8),
        sliderGlyph = Color(0xFF1C1C1E),
        borderColor = Color(0xFF2E3540),
        dragHandleColor = Color(0xFF555E6A),
        statusBarText = Color(0xFFFFFFFF)
    )

    fun forTheme(isDark: Boolean): OneUi9Palette = if (isDark) Dark else Light
}

val LocalOneUi9Palette = staticCompositionLocalOf { OneUi9Themes.Dark }
