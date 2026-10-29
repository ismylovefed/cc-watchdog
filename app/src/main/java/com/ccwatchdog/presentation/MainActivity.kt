package com.ccwatchdog.presentation

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.windowsizeclass.ExperimentalMaterial3WindowSizeClassApi
import androidx.compose.material3.windowsizeclass.calculateWindowSizeClass
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ccwatchdog.presentation.theme.WatchdogTheme

class MainActivity : ComponentActivity() {
    @OptIn(ExperimentalMaterial3WindowSizeClassApi::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // Только при первом запуске Activity, не при повороте экрана.
        if (savedInstanceState == null) (application as com.ccwatchdog.WatchdogApp).autoConnect()
        val themes = (application as com.ccwatchdog.WatchdogApp).theme
        setContent {
            val palette by themes.palette.collectAsStateWithLifecycle()
            WatchdogTheme(palette) {
                val size = calculateWindowSizeClass(this)
                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                    AppScaffold(size.widthSizeClass)
                }
            }
        }
    }
}
