package com.nuvio.app.core.ui

import android.app.Application
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals

/** A real click moves a pixel or two between press and release (every Mac click does). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class BlockTouchesBelowTest {
    @get:Rule val compose = createComposeRule()

    private var button = 0
    private var below = 0

    private fun show() = compose.setContent {
        Box(Modifier.size(300.dp).testTag("page")) {
            Box(Modifier.fillMaxSize().clickable { below++ })
            Box(Modifier.fillMaxSize().nuvioConsumePointerEvents()) {
                Box(Modifier.size(100.dp).testTag("button").clickable { button++ })
            }
        }
    }

    @Test fun clickThatMovesSlightlyStillCounts() {
        show()
        compose.onNodeWithTag("button").performTouchInput {
            down(center)
            moveBy(Offset(1f, 1f))
            up()
        }
        compose.runOnIdle { assertEquals(1, button) }
    }

    @Test fun pageBelowNeverGetsTheClick() {
        show()
        compose.onNodeWithTag("page").performTouchInput {
            down(Offset(width * 0.8f, height * 0.8f))
            up()
        }
        compose.runOnIdle { assertEquals(0, below) }
    }
}
