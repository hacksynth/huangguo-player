package com.hacksynth.hgplayer

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.mutableStateOf
import com.hacksynth.hgplayer.data.Api
import com.hacksynth.hgplayer.ui.AppRoot
import com.hacksynth.hgplayer.ui.HGTheme

class MainActivity : ComponentActivity() {
    /** 外部打开或分享进来的 huangguoai.com/video/{id} 链接。 */
    private val pendingLink = mutableStateOf<Pair<String, Int?>?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) handle(intent)
        setContent { HGTheme { AppRoot(pendingLink) } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    private fun handle(intent: Intent?) {
        val text = when (intent?.action) {
            Intent.ACTION_VIEW -> intent.dataString
            Intent.ACTION_SEND -> intent.getStringExtra(Intent.EXTRA_TEXT)
            else -> null
        } ?: return
        Api.matchLink(text)?.let { pendingLink.value = it }
    }
}
