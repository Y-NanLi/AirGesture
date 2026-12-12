package com.anc.airgesture.xposed

import android.content.Context
import de.robv.android.xposed.IXposedHookLoadPackage
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import de.robv.android.xposed.callbacks.XC_LoadPackage
import java.lang.reflect.Method

/**
 * 模块入口（旧版 Xposed API，LSPosed 各版本含 API 100 都兼容）。
 *
 * 只处理系统框架进程：拿到系统 Context 后交给 SystemInjector 注册接收器。
 * 每一步都写 XposedBridge.log，排查时在 LSPosed 日志里搜 AirGesture 即可。
 */
class HookEntry : IXposedHookLoadPackage {

    private companion object {
        const val TAG = "[AirGesture]"
    }

    override fun handleLoadPackage(lpparam: XC_LoadPackage.LoadPackageParam) {
        XposedBridge.log("$TAG handleLoadPackage pkg=${lpparam.packageName} proc=${lpparam.processName}")
        if (lpparam.packageName != "android") return

        // 依次尝试多个入口，任意一个成功即可（后面的会因 installed 标记跳过重复注册）
        hookBySystemMain(lpparam)
        hookBySystemServer(lpparam, "startBootstrapServices")
        hookBySystemServer(lpparam, "startOtherServices")
    }

    /** 入口 1：ActivityThread#systemMain 返回后拿系统 Context（最通用） */
    private fun hookBySystemMain(lpparam: XC_LoadPackage.LoadPackageParam) {
        try {
            XposedHelpers.findAndHookMethod(
                "android.app.ActivityThread",
                lpparam.classLoader,
                "systemMain",
                object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        try {
                            val thread = param.result
                            XposedBridge.log("$TAG systemMain hooked, thread=$thread")
                            if (thread != null) {
                                val ctx = XposedHelpers.callMethod(thread, "getSystemContext") as? Context
                                XposedBridge.log("$TAG systemMain ctx=$ctx")
                                if (ctx != null) SystemInjector.install(ctx)
                            }
                        } catch (t: Throwable) {
                            XposedBridge.log("$TAG systemMain body failed: $t")
                        }
                    }
                }
            )
            XposedBridge.log("$TAG systemMain hook installed ok")
        } catch (t: Throwable) {
            XposedBridge.log("$TAG hook systemMain failed: $t")
        }
    }

    /**
     * 入口 2/3：SystemServer 里的启动阶段。
     * 不同 Android 版本这些方法的参数不同，所以按方法名扫描所有重载逐个挂。
     */
    private fun hookBySystemServer(lpparam: XC_LoadPackage.LoadPackageParam, methodName: String) {
        try {
            val clazz = XposedHelpers.findClass("com.android.server.SystemServer", lpparam.classLoader)
            val methods: List<Method> = clazz.declaredMethods.filter { it.name == methodName }
            if (methods.isEmpty()) {
                XposedBridge.log("$TAG no $methodName found")
                return
            }
            for (m in methods) {
                XposedBridge.hookMethod(m, object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        try {
                            val ctx = XposedHelpers.getObjectField(param.thisObject, "mSystemContext") as? Context
                            XposedBridge.log("$TAG $methodName ctx=$ctx")
                            if (ctx != null) SystemInjector.install(ctx)
                        } catch (t: Throwable) {
                            XposedBridge.log("$TAG $methodName body failed: $t")
                        }
                    }
                })
            }
            XposedBridge.log("$TAG $methodName hooked ${methods.size} overload(s)")
        } catch (t: Throwable) {
            XposedBridge.log("$TAG hook $methodName failed: $t")
        }
    }
}