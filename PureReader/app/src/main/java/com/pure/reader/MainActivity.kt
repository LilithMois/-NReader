package com.pure.reader

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.pure.reader.navigation.AppNavHost
import com.pure.reader.ui.AppTheme

/**
 * 应用唯一 Activity：只负责宿主容器与主题。
 * 状态、业务、导航分别下移到 ViewModel / Repository / Navigation。
 */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            AppTheme {
                AppNavHost()
            }
        }
    }
}
