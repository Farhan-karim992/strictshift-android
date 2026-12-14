package com.farhan.scheduler

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.core.content.ContextCompat
import com.farhan.scheduler.alarm.ReminderScheduler
import com.farhan.scheduler.ui.FarhanSchedulerApp
import com.farhan.scheduler.ui.SchedulerViewModel
import com.farhan.scheduler.ui.theme.FarhanScedulerTheme

class MainActivity : ComponentActivity() {
    private val vm: SchedulerViewModel by viewModels()

    private val requestNotifPerm = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { _ -> }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT)
        )
        ReminderScheduler.ensureChannels(this)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
            if (!granted) {
                requestNotifPerm.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }

        setContent {
            FarhanScedulerTheme(darkTheme = true) {
                FarhanSchedulerApp(vm = vm)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        vm.refreshFromDisk()
    }
}
