package com.qsstudio.app.config

object IosControlSpec {
    const val BASE_WIDTH_DP = 390f
    const val BASE_HEIGHT_DP = 844f
    const val COLUMNS = 4
    const val ROWS_PER_PAGE = 8
    const val OUTER_MARGIN_DP = 24f
    const val GUTTER_DP = 16f
    const val TOP_INSET_DP = 58f
    const val BOTTOM_INSET_DP = 34f

    const val RADIUS_CIRCLE_DP = 36f
    const val RADIUS_PILL_DP = 36f
    const val RADIUS_SLIDER_DP = 36f
    const val RADIUS_MODULE_DP = 36f
    const val RADIUS_SHEET_DP = 38f
    const val SQUIRCLE_SMOOTHING = 0.6f

    const val LONG_PRESS_MORPH_MS = 220L
    const val MORPH_DURATION_MS = 280L
    const val GALLERY_SHEET_DURATION_MS = 320L

    const val COLOR_ORANGE = 0xFFFF9500.toInt()
    const val COLOR_BLUE = 0xFF007AFF.toInt()
    const val COLOR_GREEN = 0xFF34C759.toInt()
    const val COLOR_RED = 0xFFFF3B30.toInt()
    const val COLOR_INDIGO = 0xFF5E5CE6.toInt()
    const val COLOR_YELLOW = 0xFFFFCC00.toInt()

    fun scaleForWidth(screenWidthDp: Float): Float =
        (screenWidthDp / BASE_WIDTH_DP).coerceIn(0.75f, 1.6f)
}
