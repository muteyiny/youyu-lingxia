package local.youyu.xiaozhang

import android.graphics.Bitmap
import java.io.ByteArrayOutputStream
import java.time.LocalDate
import javax.crypto.KeyGenerator
import local.youyu.xiaozhang.store.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.*

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class P8AttachmentForkReviewTest {
    private fun image(color: Int): ByteArray {
        val b = Bitmap.createBitmap(12, 12, Bitmap.Config.ARGB_8888)
        return try {
            b.eraseColor(color)
            ByteArrayOutputStream().use { out ->
                assertTrue(b.compress(Bitmap.CompressFormat.JPEG, 90, out))
                out.toByteArray()
            }
        } finally { b.recycle() }
    }

    @Test fun ledgerOnlyCannotAttachTheOtherForksReceiptToADifferentAmount(): Unit = onDisk {
        val ctx = RuntimeEnvironment.getApplication() as YouyuApplication
        val source = Ledger(Ledger.open(ctx, "fork-source"))
        val target = Ledger(Ledger.open(ctx, "fork-target"))
        val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val checkpoint = RecoveryCopy(ctx, target) { key }
        val books = setOf(BackupModule.LEDGER)
        val photosAndBooks = books + BackupModule.ATTACHMENTS
        try {
            source.initialize()
            target.initialize()
            val category = source.dao.categories().first { it.bookId == DAILY && it.direction == "EXPENSE" }
            val base = Draft(DAILY, Direction.EXPENSE, category.id, null, 1000, 100,
                LocalDate.of(2026, 11, 20), "共同起点")
            source.save("shared-bill", 0, base)
            val shared = LedgerBackup.open(LedgerBackup.export(source, photosAndBooks))
            LedgerBackup.confirmedRestore(target, LedgerBackup.trial(ctx, shared, photosAndBooks, target=target), checkpoint)
            val myPhoto = image(0xffaa0000.toInt())
            val otherPhoto = image(0xff0000aa.toInt())
            target.save("shared-bill", 1, base.copy(cents=2200, merchant="修订乙"), myPhoto)
            source.save("shared-bill", 1, base.copy(cents=1200, merchant="修订甲"), otherPhoto)
            val oldPoint = checkpoint.read().toString()
            val file = LedgerBackup.open(LedgerBackup.export(source, books))
            var refused = false
            try {
                val trial = LedgerBackup.trial(ctx, file, books, target=target)
                LedgerBackup.confirmedRestore(target, trial, checkpoint)
            } catch (expected: IllegalArgumentException) {
                refused = true
            }
            val received = target.dao.latest("shared-bill")
            if (!refused) {
                assertEquals(1200L, received.cents)
                assertArrayEquals(myPhoto, target.dao.media(received.mediaId).jpeg)
            }
            assertTrue("Ledger-only restore attached the local receipt to the other branch", refused)
            assertEquals(2200L, received.cents)
            assertArrayEquals(myPhoto, target.dao.media(received.mediaId).jpeg)
            assertEquals(oldPoint, checkpoint.read().toString())
            // Restoring both from the same archive must replace them together.
            val both = LedgerBackup.open(LedgerBackup.export(source, photosAndBooks))
            LedgerBackup.confirmedRestore(target, LedgerBackup.trial(ctx, both, photosAndBooks, target=target), checkpoint)
            val replaced = target.dao.latest("shared-bill")
            assertEquals(1200L, replaced.cents)
            assertArrayEquals(otherPhoto, target.dao.media(replaced.mediaId).jpeg)
        } finally { source.db.close(); target.db.close() }
    }
}
