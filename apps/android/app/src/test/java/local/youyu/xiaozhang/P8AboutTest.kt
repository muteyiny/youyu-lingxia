package local.youyu.xiaozhang

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.*

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35], qualifiers="zh-rCN-w390dp-h844dp-mdpi")
@SQLiteMode(SQLiteMode.Mode.NATIVE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class P8AboutTest {
    @get:Rule val ui=createEmptyComposeRule()

    @Test fun profileShowsInstalledVersionAndBundledLicenseTexts() {
        val app=RuntimeEnvironment.getApplication() as YouyuApplication
        val installed=app.packageManager.getPackageInfo(app.packageName,0)
        ActivityScenario.launch(MainActivity::class.java).use {
            ui.waitUntil(30_000){ui.onAllNodes(hasText("我的") and isSelectable()).fetchSemanticsNodes().isNotEmpty()}
            ui.onNode(hasText("我的") and isSelectable()).performClick()
            ui.onNodeWithText("设置").performScrollTo().performClick()
            ui.onNodeWithText("关于与开源许可").performScrollTo().performClick()
            ui.onNodeWithText(requireNotNull(installed.versionName)).assertExists()
            ui.onNodeWithText("应用包名").assertDoesNotExist()
            ui.onNodeWithText("${installed.versionName}（${installed.longVersionCode}）").assertDoesNotExist()
            ui.onNodeWithText("运行时组件与版本").performScrollTo().performClick()
            ui.onNodeWithText("androidx.room:room-runtime",substring=true).assertExists()
            ui.onNodeWithText("收起运行时组件与版本").performScrollTo().performClick()
            ui.onNodeWithText("项目许可证全文").performScrollTo().performClick()
            ui.onNodeWithText("TERMS AND CONDITIONS",substring=true).assertExists()
            ui.onNodeWithText("收起项目许可证全文").performScrollTo().performClick()
            ui.onNodeWithText("IconPark 图标许可证").performScrollTo().performClick()
            ui.onNodeWithText("Copyright 2019-present Bytedance Inc.",substring=true).assertExists()
        }
    }
}
