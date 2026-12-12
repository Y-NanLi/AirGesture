package com.anc.airgesture.inject

import android.content.Context
import android.content.Intent
import com.anc.airgesture.Cmd

/**
 * App 侧：把指令丢给 system_server 里的模块接收器。
 * 用动态注册的接收器（导出），比 AIDL 省事，一次广播几十微秒级别，够用。
 */
object RemoteInjector {

    fun send(context: Context, kind: Int) {
        val intent = Intent(Cmd.ACTION)
            .putExtra(Cmd.EXTRA_KIND, kind)
            .addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
        context.sendBroadcast(intent)
    }

    fun ping(context: Context) = send(context, Cmd.PING)
}