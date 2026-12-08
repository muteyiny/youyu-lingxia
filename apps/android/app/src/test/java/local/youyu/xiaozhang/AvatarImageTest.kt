package local.youyu.xiaozhang

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Rect
import local.youyu.xiaozhang.store.AvatarCrop
import local.youyu.xiaozhang.store.Images
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.*
import java.io.ByteArrayOutputStream

internal fun markedPhoto(w: Int,h: Int,format: Bitmap.CompressFormat=Bitmap.CompressFormat.PNG):ByteArray {
    val bitmap=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888)
    for(y in 0 until h) for(x in 0 until w) {
        val lane = if(w>h) 3*x/w else 3*y/h
        bitmap.setPixel(x,y,if(x<5 && y<5) Color.WHITE else listOf(Color.RED,Color.GREEN,Color.BLUE)[lane])
    }
    return try { ByteArrayOutputStream().use { check(bitmap.compress(format,95,it)); it.toByteArray() } } finally {bitmap.recycle()}
}

@RunWith(RobolectricTestRunner::class) @Config(sdk=[35]) @GraphicsMode(GraphicsMode.Mode.NATIVE)
class AvatarImageTest {
    @Test fun tallAndHorizontalSourcesKeepEdgesAndReceiptStaysRectangular() {
        for((w,h) in listOf(300 to 100,100 to 300)) {
            val source=markedPhoto(w,h)
            val image=AvatarCrop.open(source.inputStream())
            val center=AvatarCrop.centered(w,h)
            val crop=center.move(w,h,.5f,.5f,-1f,-1f,2f).move(w,h,.5f,.5f,-8f,-8f,1f)
            assertEquals(Rect(w-50,h-50,w,h),crop.rect(w,h))
            val bytes=crop.encode(image); val saved=BitmapFactory.decodeByteArray(bytes,0,bytes.size)
            assertEquals(50,saved.width);assertEquals(50,saved.height)
            assertTrue(Color.blue(saved.getPixel(25,25))>235)
            val ticket=Images.import(source.inputStream())
            val full=BitmapFactory.decodeByteArray(ticket,0,ticket.size)
            assertEquals(w,full.width);assertEquals(h,full.height)
            assertTrue(Color.red(full.getPixel(10,10))>235);assertTrue(Color.blue(full.getPixel(w-10,h-10))>235)
            saved.recycle();full.recycle();image.recycle()
        }
    }
    @Test fun sidewaysJpegIsOrientedBeforeTheSquareIsSelected() {
        val jpeg=markedPhoto(300,100,Bitmap.CompressFormat.JPEG)
        // JPEG APP1 with little-endian TIFF orientation=6, clockwise 90 degrees.
        val exif=byteArrayOf(-1,-31,0,34,69,120,105,102,0,0,73,73,42,0,8,0,0,0,1,0,18,1,3,0,1,0,0,0,6,0,0,0,0,0,0,0)
        val oriented=AvatarCrop.open((jpeg.take(2).toByteArray()+exif+jpeg.copyOfRange(2,jpeg.size)).inputStream())
        assertEquals(100,oriented.width);assertEquals(300,oriented.height)
        assertTrue(Color.red(oriented.getPixel(50,20))>235);assertTrue(Color.blue(oriented.getPixel(50,280))>235)
        oriented.recycle()
    }
}
