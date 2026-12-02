package com.semiconductortycoon.launcher

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.util.Log

/** 接收 PackageInstaller 的安装结果，失败时写进 st-launcher-crash.log 方便排查。 */
class InstallResultReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        val message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
        if (status == PackageInstaller.STATUS_SUCCESS) {
            Log.i(TAG, "启动器更新安装成功")
            return
        }
        Log.w(TAG, "启动器更新安装失败 status=$status message=$message")
        runCatching {
            ConfigStore(context).appendCrash("launcher install failed status=$status message=$message")
        }
    }

    private companion object {
        const val TAG = "StLauncher"
    }
}
