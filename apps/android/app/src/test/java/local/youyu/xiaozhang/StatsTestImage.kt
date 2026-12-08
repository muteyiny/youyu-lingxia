package local.youyu.xiaozhang

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.inspector.WindowInspector
import androidx.compose.ui.geometry.Rect
import androidx.test.core.app.ActivityScenario
import java.io.File
import kotlin.math.roundToInt

internal fun horizontalInkMargins(scene: ActivityScenario<MainActivity>, bounds: Rect, ink: Int): Pair<Int,Int> {
    var margins = -1 to -1
    scene.onActivity { a ->
        val image = Bitmap.createBitmap(bounds.width.roundToInt(),bounds.height.roundToInt(),Bitmap.Config.ARGB_8888)
        try {
            val canvas=Canvas(image)
            canvas.translate(-bounds.left,-bounds.top)
            a.window.decorView.draw(canvas)
            val columns=(0 until image.width).filter { x -> (0 until image.height).any { y -> image.getPixel(x,y)==ink } }
            if(columns.isNotEmpty()) margins=columns.first() to image.width-1-columns.last()
        } finally { image.recycle() }
    }
    return margins
}

internal fun writeStatsImage(scene: ActivityScenario<MainActivity>, name: String, dialog: Boolean = false) {
    val output = System.getProperty("youyu.stats.images") ?: return
    scene.onActivity { a ->
        val root = if (dialog) WindowInspector.getGlobalWindowViews().last { it !== a.window.decorView && it.isShown } else a.window.decorView
        val image = Bitmap.createBitmap(root.width,root.height,Bitmap.Config.ARGB_8888)
        try {
            root.draw(Canvas(image))
            val dir = File(output).apply { mkdirs() }
            File(dir,"$name.png").outputStream().use { check(image.compress(Bitmap.CompressFormat.PNG,100,it)) }
        } finally { image.recycle() }
    }
}
