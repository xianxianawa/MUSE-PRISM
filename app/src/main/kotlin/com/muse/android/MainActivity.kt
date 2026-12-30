package com.muse.android

import android.os.Bundle
import android.Manifest
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.muse.android.ui.MuseApp
import com.muse.android.playback.PlaybackSessionRestorer
import com.muse.core.player.PlayerController
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import androidx.activity.result.contract.ActivityResultContracts

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    @Inject lateinit var playerController: PlayerController
    @Inject lateinit var sessionRestorer: PlaybackSessionRestorer
    private val permissionLauncher = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {}

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // 蔚蓝档案风格固定浅色：系统状态栏 / 导航栏图标用深色，背景透明透出 BA 底纹
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT),
        )
        // 本地音乐读取 + 通知栏控制（Android 13+）
        permissionLauncher.launch(arrayOf(Manifest.permission.READ_MEDIA_AUDIO, Manifest.permission.POST_NOTIFICATIONS))
        playerController.connect()
        // 恢复上次会话（队列 + 进度，暂停态）；等连上 Service 后在后台跑
        sessionRestorer.restoreOnce()
        setContent {
            MuseApp(playerController = playerController)
        }
    }

    override fun onDestroy() {
        if (isFinishing) playerController.release()
        super.onDestroy()
    }
}
