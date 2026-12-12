package com.anc.airgesture

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import com.anc.airgesture.service.GestureService

/** 启动 / 停止手势服务，App、快捷开关共用 */
object Controller {

    fun start(context: Context) {
        Prefs.setEnabled(context, true)
        val intent = Intent(context, GestureService::class.java)
        ContextCompat.startForegroundService(context, intent)
    }

    fun stop(context: Context) {
        Prefs.setEnabled(context, false)
        context.stopService(Intent(context, GestureService::class.java))
    }

    fun toggle(context: Context): Boolean {
        val next = !Prefs.isEnabled(context)
        if (next) start(context) else stop(context)
        return next
    }
}