package local.youyu.xiaozhang

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.ComposeTestRule

internal fun ComposeTestRule.openHomePage(title: String) {
    val switch = hasText("月 / ", substring = true) and hasClickAction()
    val wanted = hasText("月 / $title", substring = true) and hasClickAction()
    waitUntil(20_000) { onAllNodes(isDialog()).fetchSemanticsNodes().isEmpty() &&
        onAllNodes(switch).fetchSemanticsNodes().size == 1 }
    repeat(2) {
        if (onAllNodes(wanted).fetchSemanticsNodes().isNotEmpty()) return
        onNode(switch).assertIsDisplayed().performClick()
    }
    onNode(wanted).assertIsDisplayed()
}

internal fun ComposeTestRule.selectWalletGroup(label: String) {
    val group = hasText(label) and isSelectable()
    waitUntil(20_000) {
        onAllNodes(isDialog()).fetchSemanticsNodes().isEmpty() &&
            onAllNodes(group).fetchSemanticsNodes().size == 1
    }
    onNode(group).performScrollTo().performClick().assertIsSelected()
}

internal fun ComposeTestRule.openAccountCards(label: String) {
    selectWalletGroup(label)
    val open = hasContentDescription("展开" + label)
    val close = hasContentDescription("收起" + label)
    waitUntil(20_000) { onAllNodes(open or close).fetchSemanticsNodes().size == 1 }
    if (onAllNodes(open).fetchSemanticsNodes().isNotEmpty()) onNode(open).performScrollTo().performClick()
    onNode(close).assertExists()
}
