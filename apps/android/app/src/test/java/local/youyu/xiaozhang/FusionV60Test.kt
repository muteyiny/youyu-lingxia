package local.youyu.xiaozhang

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import local.youyu.xiaozhang.store.*
import local.youyu.xiaozhang.ui.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class FusionV60Test {

    @Test fun lunarCalendarComputesFestivalsAndDatesOffline() {
        val cny2026 = LunarCalendar.labelOf(LocalDate.of(2026, 2, 17))
        assertEquals("春节", cny2026.text)
        assertTrue(cny2026.accent)

        val nationalDay = LunarCalendar.labelOf(LocalDate.of(2026, 10, 1))
        assertEquals("国庆", nationalDay.text)
        assertTrue(nationalDay.accent)

        val newYear = LunarCalendar.labelOf(LocalDate.of(2026, 1, 1))
        assertEquals("元旦", newYear.text)
        assertTrue(newYear.accent)

        val midAutumn = LunarCalendar.labelOf(LocalDate.of(2026, 9, 25))
        assertEquals("中秋", midAutumn.text)
        assertTrue(midAutumn.accent)
    }

    @Test fun solarTermsVaryByYearAndLunarDatesCoverBothEnds() {
        assertEquals("清明", LunarCalendar.labelOf(LocalDate.of(2025, 4, 4)).text)
        assertNotEquals("清明", LunarCalendar.labelOf(LocalDate.of(2026, 4, 4)).text)
        assertEquals("清明", LunarCalendar.labelOf(LocalDate.of(2026, 4, 5)).text)
        assertEquals("雨水", LunarCalendar.labelOf(LocalDate.of(2026, 2, 18)).text)
        assertEquals("春节", LunarCalendar.labelOf(LocalDate.of(2100, 2, 9)).text)
        assertEquals("春节", LunarCalendar.labelOf(LocalDate.of(1900, 1, 31)).text)
        for (year in 1900..2100) {
            val first = LocalDate.of(year, 1, 1)
            val terms = (0 until first.lengthOfYear()).mapNotNull { SolarTermDays.on(first.plusDays(it.toLong())) }
            assertEquals(24, terms.distinct().size)
            assertEquals(24, terms.size)
        }
    }

    @Test fun uiPreferencesPersistAccentPlanModeAndAutoUpdate() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        ctx.getSharedPreferences("youyu-ui-prefs", Context.MODE_PRIVATE).edit().clear().commit()

        val state1 = UiPreferencesState(ctx)
        assertEquals(FusionAccent.Ice, state1.accent)
        assertEquals(PlanViewMode.Calendar, state1.planViewMode)
        assertTrue(state1.calendarUpIsPrev)

        state1.selectAccent(FusionAccent.Coral)
        state1.selectPlanViewMode(PlanViewMode.Simple)
        state1.selectCalendarUpIsPrev(false)

        // 重新构造实例验证持久化恢复
        val state2 = UiPreferencesState(ctx)
        assertEquals(FusionAccent.Coral, state2.accent)
        assertEquals(PlanViewMode.Simple, state2.planViewMode)
        assertFalse(state2.calendarUpIsPrev)
    }

    @Test fun ecoChannelsReflectIndependentWechatReceiptWhenNotificationOff() {
        val notif = computeNotifChannel(
            enabled = true,
            sources = setOf(PaymentSource.WECHAT),
            access = false,
            connected = false,
        )
        val wx = computeWechatPageChannel(
            enabled = true,
            sources = setOf(PaymentSource.WECHAT),
            receiptPages = true,
            pageAccess = true,
            pageConnected = true,
        )
        assertEquals(ChannelCode.NO_PERM, notif.code)
        assertEquals(ChannelCode.CONNECTED, wx.code)

        val hero = computeHeroSummary(enabled = true, notif = notif, wxPage = wx)
        assertEquals("仅「页面采集」运行中", hero.title)
        assertTrue(hero.needFix)

        val formalCount = FORMAL_PAYMENT_SOURCES.count { it in setOf(PaymentSource.WECHAT, PaymentSource.SAMPLE) }
        assertEquals(1, formalCount)

        val (permText, permOk) = computePermissionSummary(
            enabled = true,
            sources = setOf(PaymentSource.WECHAT),
            receiptPages = true,
            access = false,
            connected = false,
            pageAccess = true,
            pageConnected = true,
        )
        assertEquals("待授权 (1/2)", permText)
        assertFalse(permOk)
    }

    @Test fun enablingAnotherNotificationSourceDoesNotEnablePageCapture() {
        val other = setOf(PaymentSource.ALIPAY)
        assertEquals(ChannelCode.CONNECTED, computeNotifChannel(true, other, true, true).code)
        assertEquals(ChannelCode.NO_SOURCE, computeWechatPageChannel(true, other, true, true, true).code)
        val checks = permissionChecks(true, other, true, true, true, true, true, false, false, false, false)
        assertFalse(checks.single { it.section == PermissionSection.Accessibility }.needed)
    }

    @Test fun latestCaptureTimeUsesSeenAtNotHistoricalReceivedAt() {
        val viewedAt = Instant.parse("2026-12-03T10:15:20Z").toEpochMilli()
        val historicalReceivedAt = Instant.parse("2025-01-01T00:00:00Z").toEpochMilli()
        val receipt = LedgerDb.WechatReceipt().apply {
            id = "wr-1"
            state = "PENDING"
            businessKey = "dig-1"
            cents = 8800L
            seenAt = viewedAt
            receivedAt = historicalReceivedAt
        }
        val expectedTime = DateTimeFormatter.ofPattern("MM-dd HH:mm:ss")
            .format(Instant.ofEpochMilli(viewedAt).atZone(ZoneId.systemDefault()))
        assertEquals("$expectedTime · 详情页面采集", latestCaptureLabel(emptyList(), listOf(receipt)))
        assertNull(latestCaptureLabel(emptyList(), emptyList()))
    }

    @Test fun pendingWechatReceiptsExcludeLinkedAndDismissed() {
        val rPending = LedgerDb.WechatReceipt().apply { id = "1"; state = "PENDING" }
        val rConflict = LedgerDb.WechatReceipt().apply { id = "2"; state = "CONFLICT" }
        val rLinked = LedgerDb.WechatReceipt().apply { id = "3"; state = "LINKED"; ticketId = "t-1" }
        val rDismissed = LedgerDb.WechatReceipt().apply { id = "4"; state = "DISMISSED" }
        val pending = pendingWechatReceipts(listOf(rPending, rConflict, rLinked, rDismissed))
        assertEquals(listOf("1", "2"), pending.map { it.id })
    }
}
