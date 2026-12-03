package com.yg.vpnhub

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import com.yg.vpnhub.ui.AppScaffold
import com.yg.vpnhub.ui.YgTheme

class MainActivity : ComponentActivity() {

    companion object {
        const val ACTION_STATE = "com.yg.vpnhub.STATE"
    }

    private val notifPerm =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            notifPerm.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        setContent {
            YgTheme { AppScaffold() }
        }
    }

    override fun onResume() {
        super.onResume()
        sendBroadcast(Intent(ACTION_STATE).setPackage(packageName))
    }
}
