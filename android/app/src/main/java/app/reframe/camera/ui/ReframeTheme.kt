package app.reframe.camera.ui

import androidx.compose.ui.graphics.Color

/**
 * Customizable accent color themes for Reframe (inspired by Material 3 tonal palettes
 * while keeping the viewfinder crisp and low-glare).
 */
enum class ReframeAccent(
    val label: String,
    val primary: Color,
    val onPrimary: Color,
    val container: Color
) {
    AMBER(
        label = "Amber",
        primary = Color(0xFFFFD60A),
        onPrimary = Color(0xFF141100),
        container = Color(0x2CFFD60A)
    ),
    GLACIER(
        label = "Glacier",
        primary = Color(0xFF5CA8FF),
        onPrimary = Color(0xFF001A36),
        container = Color(0x2C5CA8FF)
    ),
    EMERALD(
        label = "Emerald",
        primary = Color(0xFF34D399),
        onPrimary = Color(0xFF002114),
        container = Color(0x2C34D399)
    ),
    CORAL(
        label = "Coral",
        primary = Color(0xFFFF6B57),
        onPrimary = Color(0xFF280600),
        container = Color(0x2CFF6B57)
    ),
    IRIS(
        label = "Iris",
        primary = Color(0xFFB49AFF),
        onPrimary = Color(0xFF1A093A),
        container = Color(0x2CB49AFF)
    ),
    SNOW(
        label = "Mono",
        primary = Color(0xFFF5F5F7),
        onPrimary = Color(0xFF111114),
        container = Color(0x2CF5F5F7)
    )
}
