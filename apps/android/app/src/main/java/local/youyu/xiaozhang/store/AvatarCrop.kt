package local.youyu.xiaozhang.store

import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.Rect
import android.media.ExifInterface
import java.io.InputStream
import kotlin.math.roundToInt

/** A square in upright source pixels. The preview and JPEG use the same rounded rectangle. */
internal data class AvatarCrop(val left: Float, val top: Float, val side: Float) {
    fun rect(width: Int, height: Int): Rect {
        val edge = side.roundToInt().coerceIn(1, minOf(width, height))
        val x = left.roundToInt().coerceIn(0, width - edge)
        val y = top.roundToInt().coerceIn(0, height - edge)
        return Rect(x, y, x + edge, y + edge)
    }

    fun move(width: Int, height: Int, anchorX: Float, anchorY: Float, panX: Float, panY: Float, zoom: Float): AvatarCrop {
        val longest = minOf(width, height).toFloat()
        val next = (side / zoom).coerceIn(maxOf(1f, longest / 8f), longest)
        // anchor is the previous gesture centroid; pan is the centroid displacement in frame widths.
        return AvatarCrop(
            (left + anchorX * (side - next) - panX * next).coerceIn(0f, width - next),
            (top + anchorY * (side - next) - panY * next).coerceIn(0f, height - next), next)
    }

    fun encode(image: Bitmap): ByteArray {
        val area = rect(image.width, image.height)
        val square = Bitmap.createBitmap(image, area.left, area.top, area.width(), area.height())
        return try { Images.jpeg(square) } finally { if (square !== image) square.recycle() }
    }

    companion object {
        fun centered(width: Int, height: Int): AvatarCrop {
            val edge = minOf(width, height).toFloat()
            return AvatarCrop((width-edge)/2f,(height-edge)/2f,edge)
        }

        fun open(source: InputStream): Bitmap {
            val bytes = Images.readLimited(source, 16 * 1024 * 1024)
            val image = Images.sampled(bytes)
            // Android's JPEG decoder gives storage orientation. Normalize before choosing the frame.
            if (bytes.size < 2 || bytes[0] != 0xff.toByte() || bytes[1] != 0xd8.toByte()) return image
            val orientation = bytes.inputStream().use {
                ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION,ExifInterface.ORIENTATION_NORMAL)
            }
            val matrix = Matrix()
            when (orientation) {
                ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.setScale(-1f,1f)
                ExifInterface.ORIENTATION_ROTATE_180 -> matrix.setRotate(180f)
                ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.setScale(1f,-1f)
                ExifInterface.ORIENTATION_TRANSPOSE -> { matrix.setRotate(90f); matrix.postScale(-1f,1f) }
                ExifInterface.ORIENTATION_ROTATE_90 -> matrix.setRotate(90f)
                ExifInterface.ORIENTATION_TRANSVERSE -> { matrix.setRotate(-90f); matrix.postScale(-1f,1f) }
                ExifInterface.ORIENTATION_ROTATE_270 -> matrix.setRotate(-90f)
                else -> return image
            }
            return try { Bitmap.createBitmap(image,0,0,image.width,image.height,matrix,true) }
            finally { image.recycle() }
        }
    }
}
