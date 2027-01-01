package com.qsstudio.app.config

/**
 * Verified iOS 18–26 Control Center geometry (390 x 844 dp base canvas, 1 pt = 1 dp).
 * Grid math: 4 * 72 + 3 * 16 = 336 dp active grid; (390 - 336) / 2 = 27 dp side margins.
 */
object IosControlSpec {
    const val BASE_WIDTH_DP = 390f
    const val BASE_HEIGHT_DP = 844f
    const val COLUMNS = 4
    const val ROWS_PER_PAGE = 8

    // Verified exact horizontal fit: 27 + 336 + 27 = 390 dp
    const val OUTER_MARGIN_DP = 27f
    const val ACTIVE_GRID_WIDTH_DP = 336f
    const val CELL_SIZE_DP = 72f
    const val GUTTER_DP = 16f
    const val TOP_INSET_DP = 58f
    const val BOTTOM_INSET_DP = 34f
    const val HEADER_BTN_SIZE_DP = 36f
    const val HEADER_BTN_ICON_DP = 18f

    // Corner radii
    const val RADIUS_CIRCLE_DP = 36f
    const val RADIUS_PILL_DP = 36f
    const val RADIUS_SLIDER_DP = 36f
    const val RADIUS_MODULE_DP = 36f
    const val RADIUS_EXPANDED_CARD_DP = 38f
    const val RADIUS_EXPANDED_SLIDER_DP = 44f
    const val RADIUS_SHEET_DP = 38f
    const val SQUIRCLE_SMOOTHING = 0.6f

    // Screen 2 Expanded Detail Overlays
    const val EXPANDED_CARD_W_DP = 336f
    const val EXPANDED_CARD_H_DP = 420f
    const val EXPANDED_ROW_H_DP = 54f
    const val EXPANDED_BADGE_DP = 44f
    const val EXPANDED_SLIDER_W_DP = 130f
    const val EXPANDED_SLIDER_H_DP = 320f
    const val EXPANDED_TOGGLE_DP = 56f
    const val DISMISS_SWIPE_DP = 40f

    // Ambient shadow elevation tokens (dp)
    const val SHADOW_IDLE_ELEV_DP = 6f
    const val SHADOW_PRESSED_ELEV_DP = 14f
    const val SHADOW_EXPANDED_ELEV_DP = 24f

    // Timing (ms)
    const val LONG_PRESS_MORPH_MS = 340L
    const val EDIT_EMPTY_HOLD_MS = 500L
    const val MORPH_DURATION_MS = 280L
    const val MORPH_DISMISS_MS = 220L
    const val GALLERY_SHEET_DURATION_MS = 320L

    // Semantic system colors
    const val COLOR_ORANGE = 0xFFFF9500.toInt()
    const val COLOR_BLUE = 0xFF007AFF.toInt()
    const val COLOR_GREEN = 0xFF34C759.toInt()
    const val COLOR_RED = 0xFFFF3B30.toInt()
    const val COLOR_INDIGO = 0xFF5E5CE6.toInt()
    const val COLOR_YELLOW = 0xFFFFCC00.toInt()
    const val COLOR_DARK_INK = 0xFF1C1C1E.toInt()
    const val COLOR_SLIDER_DARK_ICON = 0xFF3A3A3C.toInt()

    fun scaleForWidth(screenWidthDp: Float): Float =
        (screenWidthDp / BASE_WIDTH_DP).coerceIn(0.78f, 1.45f)
}
