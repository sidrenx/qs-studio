package com.qsstudio.app.hook

import com.qsstudio.app.config.MicroLogger
import de.robv.android.xposed.XposedHelpers

/**
 * Safe compatibility probe for OxygenOS 16 / ColorOS SystemUI classes
 * documented in OXYGENOS_SPEC.md. Never throws on AOSP/PixelOS devices.
 */
object OplusHookCompat {

    private val candidateClasses = listOf(
        "panelContainer" to "com.oplus.systemui.qs.OplusQSContainerImpl",
        "panelContainerOs" to "com.oplusos.systemui.qs.OplusQSContainerImpl",
        "qsAnimator" to "com.oplus.systemui.qs.OplusQSAnimator",
        "slider" to "com.oplus.systemui.qs.widget.OplusQsToggleSliderLayout",
        "pressAnim" to "com.oplus.systemui.qs.base.tile.PressFeedbackHelper",
        "tileBg" to "com.oplus.systemui.qs.base.widget.QsViewBackgroundProxy",
        "colorOs17Mix" to "com.oplus.systemui.qs.base.tile.MixColorTileDrawable"
    )

    @Volatile
    var isOplusSystemUi: Boolean = false
        private set

    @Volatile
    var detectedSummary: String = "none"
        private set

    fun probe(classLoader: ClassLoader) {
        val found = mutableListOf<String>()
        for ((label, fqcn) in candidateClasses) {
            val exists = runCatching {
                XposedHelpers.findClassIfExists(fqcn, classLoader) != null
            }.getOrDefault(false)
            if (exists) {
                found.add(label)
                MicroLogger.log("HOOK", "OplusHookCompat found $label -> $fqcn")
            }
        }
        isOplusSystemUi = found.isNotEmpty()
        detectedSummary = if (found.isEmpty()) "none" else found.joinToString(",")
    }
}
