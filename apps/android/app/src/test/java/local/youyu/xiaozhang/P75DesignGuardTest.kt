package local.youyu.xiaozhang

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 字体与动效一致性守护（v60 流光模组融合版）。纯 JVM 读源码，不启动应用。
 * 1. 按用户决定，应用统一采用系统默认无衬线字体（在 PaperType.kt 中集中定义为 FontFamily.Default），
 *    其余界面源码不得零散硬编码其他 FontFamily 或 Typeface。
 * 2. 动画规格只允许在 PaperMotion.kt 中写 tween()/spring()/keyframes()，以统一服从「减弱动画」。
 */
class P75DesignGuardTest {
    private val main = File("src/main")
    private val sources = main.walkTopDown().filter { it.isFile && (it.extension == "kt" || it.extension == "java") }.toList()

    @Test fun uiCodeUsesCentralizedSystemTypography() {
        val banned = Regex("""FontFamily\.(Serif|SansSerif|Monospace|Default|Cursive)\b|Typeface\.(DEFAULT|DEFAULT_BOLD|SERIF|SANS_SERIF|MONOSPACE)\b|Typeface\.create\(""")
        val hits = sources.filter { it.name != "PaperType.kt" }.flatMap { f ->
            f.readLines().mapIndexedNotNull { i, line ->
                if (banned.containsMatchIn(line)) "${f.path}:${i + 1}: ${line.trim()}" else null
            }
        }
        assertEquals("界面字体须统一通过 PaperType.kt 引用", emptyList<String>(), hits)
        val typeFile = sources.first { it.name == "PaperType.kt" }.readText()
        assertTrue("PaperType.kt 应按用户决定使用系统默认字体 FontFamily.Default", typeFile.contains("FontFamily.Default"))
    }

    @Test fun animationSpecsGoThroughPaperMotion() {
        val raw = Regex("""(?<![\w.])(tween|spring|keyframes)\s*(<[^>]*>)?\s*\(""")
        val hits = sources.filter { it.name != "PaperMotion.kt" }.flatMap { f ->
            f.readLines().mapIndexedNotNull { i, line -> if (raw.containsMatchIn(line)) "${f.path}:${i + 1}: ${line.trim()}" else null }
        }
        assertEquals("动画规格须使用 paperTween() / paperSpring()", emptyList<String>(), hits)
    }
}
