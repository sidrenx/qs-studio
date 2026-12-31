package com.qsstudio.app.hook

import de.robv.android.xposed.IXposedHookLoadPackage
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.callbacks.XC_LoadPackage

class XposedInit : IXposedHookLoadPackage {
    override fun handleLoadPackage(lpparam: XC_LoadPackage.LoadPackageParam) {
        if (lpparam.packageName != "com.android.systemui") return
        try {
            XposedBridge.log("[QsStudio] Hooking com.android.systemui (process=${lpparam.processName})")
            OplusHookCompat.probe(lpparam.classLoader)
            SystemUiRegistry.install(lpparam)
            QsBentoHook.install(lpparam)
        } catch (t: Throwable) {
            XposedBridge.log("[QsStudio] Fatal init error (falling back to stock QS): ${t.stackTraceToString()}")
        }
    }
}
