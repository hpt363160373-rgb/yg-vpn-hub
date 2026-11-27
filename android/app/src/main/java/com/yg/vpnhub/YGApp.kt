package com.yg.vpnhub

import android.app.Application

/** 进程一起来就挂上 6h 周期刷新任务, 不依赖用户打开界面 */
class YGApp : Application() {
    override fun onCreate() {
        super.onCreate()
        RefreshWorker.schedule(this)
    }
}
