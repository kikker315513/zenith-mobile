package com.zenithmobile.app

import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.ViewModelProvider
import com.zenithmobile.app.ui.MainShell
import com.zenithmobile.app.ui.MainViewModel
import com.zenithmobile.app.ui.components.ZenithDialogHost
import com.zenithmobile.app.ui.components.ZenithToastHost
import com.zenithmobile.app.ui.theme.ZenithTheme

/**
 * 唯一的 Activity（启动页除外）。
 * 全部 UI 由 Compose 渲染：MainShell → NavHost → 各 Screen。
 * 业务逻辑在 MainViewModel。
 */
class MainActivity : ComponentActivity() {

    private lateinit var vm: MainViewModel

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        vm = ViewModelProvider(this)[MainViewModel::class.java]
        handleIntent(intent)

        setContent {
            ZenithTheme {
                androidx.compose.runtime.CompositionLocalProvider(
                    androidx.lifecycle.compose.LocalLifecycleOwner provides this
                ) {
                    MainShell(vm)
                    ZenithDialogHost(vm)
                    ZenithToastHost(vm)
                }
            }
            // 通知权限（Android 13+）
            if (Build.VERSION.SDK_INT >= 33 && vm.needNotifPerm) {
                LaunchedEffect(Unit) {
                    requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 9)
                }
            }
        }

        // 生命周期桥接到 ViewModel
        lifecycle.addObserver(object : androidx.lifecycle.LifecycleEventObserver {
            override fun onStateChanged(source: androidx.lifecycle.LifecycleOwner, event: androidx.lifecycle.Lifecycle.Event) {
                when (event) {
                    androidx.lifecycle.Lifecycle.Event.ON_RESUME -> vm.onResume()
                    androidx.lifecycle.Lifecycle.Event.ON_PAUSE -> vm.onPause()
                    else -> {}
                }
            }
        })
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(i: android.content.Intent) {
        vm.handleIntent(i)
    }

    companion object {
        const val EXTRA_COPY_CODE = "copy_code"
    }
}
