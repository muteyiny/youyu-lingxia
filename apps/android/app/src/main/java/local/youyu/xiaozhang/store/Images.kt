package local.youyu.xiaozhang.store

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.ByteArrayOutputStream
import java.io.InputStream

object Images {
    const val MAX_BYTES = 512 * 1024
    fun readLimited(source: InputStream, limit: Int): ByteArray {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(16384)
        while (true) {
            val count = source.read(buffer)
            if (count < 0) break
            require(output.size() + count <= limit) { "文件超过大小限制" }
            output.write(buffer, 0, count)
        }
        return output.toByteArray()
    }
    private fun bounds(bytes: ByteArray) = BitmapFactory.Options().apply {
        inJustDecodeBounds = true
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, this)
    }
    fun valid(bytes: ByteArray): Boolean {
        val size = bounds(bytes)
        return size.outMimeType == "image/jpeg" && size.outWidth in 1..1200 && size.outHeight in 1..1200 &&
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.let { it.recycle(); true } == true
    }
    internal fun sampled(bytes: ByteArray): Bitmap {
        val options = bounds(bytes)
        require(options.outWidth > 0 && options.outHeight > 0) { "无法读取图片" }
        options.inJustDecodeBounds = false
        options.inSampleSize = 1
        while (maxOf(options.outWidth, options.outHeight) / options.inSampleSize > 1199) options.inSampleSize *= 2
        return requireNotNull(BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)) { "图片解码失败" }
    }
    internal fun jpeg(bitmap: Bitmap): ByteArray {
        val output = ByteArrayOutputStream()
        require(bitmap.compress(Bitmap.CompressFormat.JPEG, 78, output) && output.size() <= MAX_BYTES) { "图片过大，请另选一张" }
        return output.toByteArray()
    }
    fun import(source: InputStream): ByteArray {
        val bitmap = sampled(readLimited(source, 16 * 1024 * 1024))
        try {
            return jpeg(bitmap)
        } finally { bitmap.recycle() }
    }
}
