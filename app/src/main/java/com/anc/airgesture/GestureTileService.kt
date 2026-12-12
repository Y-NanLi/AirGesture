package com.anc.airgesture

import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

/**
 * 控制中心快捷开关（TileService）。
 * 红米 HyperOS：下拉控制中心 → 编辑 → 在开关列表里找到「隔空手势」拖进面板。
 */
class GestureTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        render()
    }

    override fun onClick() {
        super.onClick()
        Controller.toggle(this)
        render()
    }

    private fun render() {
        val tile = qsTile ?: return
        tile.label = getString(R.string.app_name)
        tile.state =
            if (Prefs.isEnabled(this)) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        // setToggleable 是 @SystemApi，公开 SDK 里没有，反射试一下：
        // 成功时单击直接切换；失败也不影响，点一下同样会回调 onClick。
        runCatching {
            Tile::class.java
                .getMethod("setToggleable", Boolean::class.javaPrimitiveType)
                .invoke(tile, true)
        }
        tile.updateTile()
    }
}