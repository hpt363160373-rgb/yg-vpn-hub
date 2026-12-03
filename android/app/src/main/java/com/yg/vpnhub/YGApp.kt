package com.yg.vpnhub

import android.app.Application

/** 进程启动即挂上周期刷新任务; 具体开关由设置页控制 */
class YGApp : Application() {
    override fun onCreate() {
        super.onCreate()
        RefreshWorker.schedule(this, on = true, hours = 6)
    }
}
