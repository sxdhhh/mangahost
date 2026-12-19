package dev.mangahost.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import dev.mangahost.app.ui.MainScreen
import dev.mangahost.app.ui.MangaHostTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MangaHostTheme {
                // 顶部避让：enableEdgeToEdge 后内容会铺到状态栏下面，
                // 必须用 systemBars 内边距把内容顶下来，否则标题被状态栏盖住。
                Surface(modifier = Modifier.fillMaxSize()) {
                    MainScreen(
                        modifier = Modifier.padding(
                            WindowInsets.systemBars.asPaddingValues()
                        )
                    )
                }
            }
        }
    }
}