package com.anc.airgesture

/**
 * App 进程与 system_server 之间约定的广播协议。
 *
 * kind 同时也是「手势可以绑定的动作」编号，0 表示关闭该手势。
 */
object Cmd {
    const val ACTION = "com.anc.airgesture.INJECT"
    const val PONG = "com.anc.airgesture.PONG"
    const val EXTRA_KIND = "kind"

    /** 自检，模块收到后回 PONG */
    const val PING = -1

    /** 0 = 该手势不响应 */
    const val OFF = 0

    const val SWIPE_UP = 1
    const val SWIPE_DOWN = 2
    const val SWIPE_LEFT = 3
    const val SWIPE_RIGHT = 4
    const val BACK = 5
    const val HOME = 6
    const val RECENTS = 7
    const val VOL_UP = 8
    const val VOL_DOWN = 9
    const val PLAY_PAUSE = 10

    /** 下拉框里的可选动作，顺序即编号 */
    val ALL_ACTIONS = listOf(
        OFF to "关闭",
        SWIPE_UP to "上滑",
        SWIPE_DOWN to "下滑",
        SWIPE_LEFT to "左滑",
        SWIPE_RIGHT to "右滑",
        BACK to "返回",
        HOME to "回主页",
        RECENTS to "最近任务",
        VOL_UP to "音量+",
        VOL_DOWN to "音量-",
        PLAY_PAUSE to "播放/暂停",
    )

    fun nameOf(kind: Int): String = when (kind) {
        PING -> "PING"
        OFF -> "关闭"
        SWIPE_UP -> "上滑"
        SWIPE_DOWN -> "下滑"
        SWIPE_LEFT -> "左滑"
        SWIPE_RIGHT -> "右滑"
        BACK -> "返回"
        HOME -> "主页"
        RECENTS -> "最近任务"
        VOL_UP -> "音量+"
        VOL_DOWN -> "音量-"
        PLAY_PAUSE -> "播放/暂停"
        else -> "未知($kind)"
    }
}