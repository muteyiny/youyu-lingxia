package local.youyu.xiaozhang

import androidx.activity.compose.setContent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import local.youyu.xiaozhang.ui.LocalPaperMotionReduced
import local.youyu.xiaozhang.ui.PaperTheme
import local.youyu.xiaozhang.ui.PaperToastHost
import local.youyu.xiaozhang.ui.PaperToastState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ToastTimingTest {
    @get:Rule val ui = createEmptyComposeRule()

    @Test fun toastPausesWhileActivityIsBackgroundedAndExpiresAfterResume() {
        ActivityScenario.launch(MainActivity::class.java).use { scene ->
            ui.mainClock.autoAdvance = false
            try {
                for (reduced in listOf(false, true)) {
                    val messages = PaperToastState()
                    scene.onActivity { activity ->
                        activity.setContent {
                            PaperTheme(false) {
                                CompositionLocalProvider(LocalPaperMotionReduced provides reduced) { PaperToastHost(messages) }
                            }
                        }
                        messages.show("分类已筛选", millis = 1200)
                    }
                    ui.mainClock.advanceTimeBy(300)
                    ui.waitForIdle()
                    scene.moveToState(Lifecycle.State.STARTED)
                    ui.mainClock.advanceTimeBy(1800)
                    assertEquals(1, messages.items.size)
                    scene.moveToState(Lifecycle.State.RESUMED)
                    ui.mainClock.advanceTimeBy(100)
                    ui.waitForIdle()
                    assertEquals(1, messages.items.size)
                    ui.mainClock.advanceTimeBy(1500)
                    ui.waitForIdle()
                    assertTrue("reduced=$reduced", messages.items.isEmpty())
                }
            } finally { ui.mainClock.autoAdvance = true }
        }
    }
}
