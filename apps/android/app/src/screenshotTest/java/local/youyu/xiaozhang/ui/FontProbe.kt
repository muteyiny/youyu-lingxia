package local.youyu.xiaozhang.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight

import androidx.compose.ui.unit.dp

/** P7.5-A 字体探针：每个随包字重各一行，含金额、生僻常用字与标点。截图变化即提示字体丢失或回退。 */

@Composable fun FontProbe() {
    PaperTheme(isSystemInDarkTheme()) {
        Surface(color = colors.background) {
            Column(Modifier.fillMaxSize().padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("早上好，有余", style = PaperType.pageTitle)
                Text("¥12,680.50 · 预算剩余", style = PaperType.budgetNum)
                Text("思源宋体 常规：本月净支出 ¥29.20", style = PaperType.display.copy(fontWeight = FontWeight.Normal))
                Text("思源黑体 常规：咖啡 ¥22.00 · 尾号 1234", style = PaperType.body)
                Text("思源黑体 中等：资产 预算 分类", style = PaperType.body.copy(fontWeight = FontWeight.Medium))
                Text("思源黑体 粗体：账单 统计 计划 我的", style = PaperType.body.copy(fontWeight = FontWeight.SemiBold))
                Text("0123456789 / 1111111111 / 8888888888", style = PaperType.amount)
                Text("喆珺昇赟堃 〔用户输入覆盖〕「」『』——……", style = PaperType.body)
                TextButton({}) { Text("Material 按钮继承字体") }
            }
        }
    }
}
