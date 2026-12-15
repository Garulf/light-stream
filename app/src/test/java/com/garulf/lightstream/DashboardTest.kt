package com.garulf.lightstream

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.garulf.lightstream.sync.Phase
import com.garulf.lightstream.sync.SyncState
import com.garulf.lightstream.update.UpdateState
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w960dp-h540dp-land-television-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@OptIn(ExperimentalTestApi::class)
class DashboardTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private fun open(sync: SyncState = SyncState(), stop: () -> Unit = {}) {
        val model = StreamModel(compose.activity.application)
        compose.setContent {
            Dashboard(model, sync, UpdateState(false, true), {}, stop, {}, {}, {})
        }
        compose.waitForIdle()
    }

    private fun press(key: Key) = compose.onRoot().performKeyInput { pressKey(key) }

    @Test fun remoteCanReachManualSetupAndEnterAnAddress() {
        open()
        compose.onNodeWithText("Find bridge").assertIsFocused()
        if (System.getenv("LIGHT_STREAM_SCREENSHOT") == "1") {
            val file = File("build/screenshots/setup.png")
            file.parentFile?.mkdirs()
            val bitmap = compose.onRoot().captureToImage().asAndroidBitmap()
            file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        press(Key.DirectionRight)
        compose.onNodeWithText("Enter IP address").assertIsFocused()
        press(Key.DirectionCenter)
        compose.onNodeWithText("1").assertIsFocused()
        compose.onNodeWithText("Continue").assertIsNotEnabled()
        "192.168.1.8".forEach { compose.onNodeWithText(it.toString()).performClick() }
        compose.onNodeWithText("Continue").assertIsEnabled().performClick()
        compose.onNodeWithText("192.168.1.8", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Connect").assertIsFocused()
    }

    @Test fun remoteReachesUpdaterAndActiveSessionCanBeStopped() {
        var stops = 0
        open(SyncState(Phase.LIVE)) { stops++ }
        compose.onNodeWithText("Stop sync").assertIsFocused()
        press(Key.DirectionCenter)
        assertEquals(1, stops)
        press(Key.DirectionDown)
        press(Key.DirectionLeft)
        compose.onNodeWithText("75%", substring = true).assertIsDisplayed()
        press(Key.DirectionUp)
        press(Key.DirectionUp)
        press(Key.DirectionRight)
        press(Key.DirectionRight)
        compose.onNodeWithText("Updates").assertIsFocused()
        press(Key.DirectionCenter)
        compose.onNodeWithText("Check for updates").assertIsFocused()
        compose.onNodeWithText("Stable").assertIsDisplayed()
    }
}
