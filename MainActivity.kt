package com.jarvis.ai

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import java.io.File
import java.util.Date

class MainActivity : ComponentActivity() {
    private val vm: ChatViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val logs = File(filesDir, "logs").apply { mkdirs() }
        val old = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            try { File(logs, "crash.txt").appendText("${Date()}\n${e.stackTraceToString()}\n\n") } catch (_: Throwable) {}
            old?.uncaughtException(t, e)
        }
        setContent { JarvisApp(vm) }
    }

    // Arka planda zorla çalışmasın.
    override fun onStop() { super.onStop(); vm.stop() }
}
