package com.ccwatchdog.presentation

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.windowsizeclass.WindowWidthSizeClass
import androidx.compose.ui.Modifier
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.ccwatchdog.presentation.theme.WatchdogTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** Рендер экранов для визуальной проверки без устройства. Результат: app/build/screenshots. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class ScreenshotTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private fun shoot(name: String, width: WindowWidthSizeClass, d: Destination) {
        rule.setContent {
            WatchdogTheme {
                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                    AppScaffold(width, d)
                }
            }
        }
        rule.waitForIdle()
        val v = rule.activity.window.decorView
        val bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        v.draw(Canvas(bmp))
        val dir = File("build/screenshots").apply { mkdirs() }
        File(dir, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    // Teyes CC3 2K: 2000×1200 px; плотность не подтверждена — берём пессимистичную hdpi (≈833×500 dp).
    @Test @Config(qualifiers = "w833dp-h500dp-land-hdpi")
    fun teyesHome() = shoot("teyes_home", WindowWidthSizeClass.Expanded, Destination.Home)

    @Test @Config(qualifiers = "w833dp-h500dp-land-hdpi")
    fun teyesGauges() = shoot("teyes_gauges", WindowWidthSizeClass.Expanded, Destination.Gauges)

    @Test @Config(qualifiers = "w833dp-h500dp-land-hdpi")
    fun teyesConnection() = shoot("teyes_connection", WindowWidthSizeClass.Expanded, Destination.Connection)

    @Test @Config(qualifiers = "w1280dp-h800dp-land-mdpi")
    fun tabletDsg() = shoot("tablet_dsg", WindowWidthSizeClass.Expanded, Destination.Dsg)

    @Test @Config(qualifiers = "w411dp-h891dp-port-xxhdpi")
    fun phoneHome() = shoot("phone_home", WindowWidthSizeClass.Compact, Destination.Home)

    @Test @Config(qualifiers = "w411dp-h891dp-port-xxhdpi")
    fun phoneConnection() = shoot("phone_connection", WindowWidthSizeClass.Compact, Destination.Connection)
}
