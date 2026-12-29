package com.axionqs.bento.hook

import de.robv.android.xposed.IXposedHookLoadPackage
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.callbacks.XC_LoadPackage

class XposedInit : IXposedHookLoadPackage {
    override fun handleLoadPackage(lpparam: XC_LoadPackage.LoadPackageParam) {
        if (lpparam.packageName != "com.android.systemui") return
        try {
            XposedBridge.log("[AxionQsBento] Hooking com.android.systemui (process=${lpparam.processName})")
            SystemUiRegistry.install(lpparam)
            QsBentoHook.install(lpparam)
        } catch (t: Throwable) {
            XposedBridge.log("[AxionQsBento] Fatal init error (falling back to stock QS): ${t.stackTraceToString()}")
        }
    }
}
