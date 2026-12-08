package local.youyu.xiaozhang.vault

import android.os.Handler
import android.os.Looper
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import local.youyu.xiaozhang.R
import local.youyu.xiaozhang.store.RECYCLE_MS
import java.time.Instant
import java.time.format.DateTimeFormatter

private fun retained(deletedAt: Long, now: Long): Boolean =
    now <= deletedAt || now - deletedAt <= RECYCLE_MS

fun VaultStore.deleteEntry(session: VaultSession, entry: VaultEntry, deletedAt: Long) {
    if (entry.deletedAt != null) throw VaultFault(VaultError.CONFLICT)
    saveEntry(session, entry, entry.copy(deletedAt = deletedAt))
}

private fun checkedRows(session: VaultSession, entry: VaultEntry): List<VaultEntry> {
    val rows = session.entries
    if (entry.deletedAt == null || rows.none { it == entry }) throw VaultFault(VaultError.CONFLICT)
    return rows
}

fun VaultStore.restoreEntry(session: VaultSession, entry: VaultEntry, now: () -> Long): Boolean = synchronized(session) {
    val rows = checkedRows(session, entry)
    val restored = rows.map { if (it.id == entry.id) it.copy(deletedAt = null) else it }
    saveWhen(session, restored) { retained(requireNotNull(entry.deletedAt), now()) }
}

fun VaultStore.purgeEntry(session: VaultSession, entry: VaultEntry) = synchronized(session) {
    val rows = checkedRows(session, entry)
    save(session, rows.filterNot { it.id == entry.id })
}

private fun VaultStore.purgeExpired(session: VaultSession, selected: List<VaultEntry>, now: () -> Long): Boolean = synchronized(session) {
    val rows = session.entries
    val expected = selected.associateBy { it.id }
    if (!rows.containsAll(selected) || selected.any { it.deletedAt == null }) throw VaultFault(VaultError.CONFLICT)
    saveWhen(session, rows.filterNot { it.id in expected }) {
        val at = now()
        selected.none { retained(requireNotNull(it.deletedAt), at) }
    }
}

internal fun VaultActivity.confirmSoftDelete(session: VaultSession, entry: VaultEntry) {
    clearPage()
    vaultTopBar("移入回收站", "30 天保留") { detail(entry) }
    vaultHeroCard(entry.title, "可在删除后的 30 天内重新认证并恢复。", R.drawable.ic_fn_trash)
    val card = vaultGlassCard(strong = true)
    val status = label("移入回收站后将暂停该条目的系统自动填充，30 天内可随时完整还原。", 13f, card, muted = true)
    action("确认移入回收站", card, danger = true) {
        entryWork(status, { store.deleteEntry(session, entry, clock.millis()) }) { showOpen("已移入密码回收站") }
    }
    action("取消", card) { detail(entry) }
}

internal fun VaultActivity.trashPage(session: VaultSession, message: String = "") {
    clearPage()
    val now = clock.millis()
    val deleted = session.entries.filter { it.deletedAt != null }.sortedByDescending { it.deletedAt }
    val expired = deleted.filterNot { retained(requireNotNull(it.deletedAt), now) }

    vaultTopBar("密码回收站", "${deleted.size} 条") { showOpen() }
    vaultHeroCard(
        title = "密码 30 天回收站",
        subtitle = "已删除的凭据会在 30 天内保留于本地密文区，到期后仅可彻底清理。",
        iconRes = R.drawable.ic_fn_trash,
    ).vaultStaggerIn(0, palette.reduceMotion)

    val status = label(message, 13f, muted = message.isEmpty(), bold = message.isNotEmpty()).apply {
        if (message.isNotEmpty()) setTextColor(palette.income)
    }
    if (deleted.isEmpty()) {
        val emptyCard = vaultGlassCard(strong = false)
        label("密码回收站为空", 14.5f, emptyCard, bold = true)
        label("删除的密码条目会在此保留 30 天以防误删。", 12f, emptyCard, muted = true)
    }

    val format = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(clock.zone)
    deleted.forEachIndexed { idx, entry ->
        val row = vaultGlassCard(strong = true).apply { tag = entry.id }
        row.vaultStaggerIn(idx + 1, palette.reduceMotion)
        val time = requireNotNull(entry.deletedAt)
        label(entry.title, 15.5f, row, bold = true)
        if (entry.username.isNotEmpty()) label(entry.username, 12.5f, row, muted = true)
        label("删除于 " + format.format(Instant.ofEpochMilli(time)), 12f, row, muted = true)

        val btnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        if (retained(time, now)) {
            action("恢复", btnRow, tonal = true) {
                entryWork(status, { store.restoreEntry(session, entry, clock::millis) }) { restored ->
                    trashPage(session, if (restored) "已恢复原条目" else "已超过 30 天，无法恢复")
                }
            }.apply {
                tag = "restore:" + entry.id
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(6f) }
            }
        } else {
            label("已超过 30 天，无法恢复", 12f, row).setTextColor(palette.warn)
        }
        action("彻底删除", btnRow, danger = true) { confirmPurge(session, listOf(entry), false) }.apply {
            tag = "purge:" + entry.id
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                if (retained(time, now)) marginStart = dp(6f)
            }
        }
        row.addView(btnRow)
    }
    if (expired.isNotEmpty()) {
        action("清理过期条目", danger = true) { confirmPurge(session, expired, true) }
    }
    action("返回密码库") { showOpen() }

    // Refresh a still-visible page when its earliest remaining deadline passes.
    val next = deleted.map { requireNotNull(it.deletedAt) }.filter { retained(it, now) }.minOrNull() ?: return
    val elapsed = (now - next).coerceAtLeast(0)
    val until = (RECYCLE_MS - elapsed + 1).coerceAtLeast(1)
    val handler = Handler(Looper.getMainLooper())
    val refresh = object : Runnable {
        override fun run() {
            if (busy) handler.postDelayed(this, 250) else trashPage(session, message)
        }
    }
    handler.postDelayed(refresh, until)
    onPageCleared = { handler.removeCallbacks(refresh) }
}

private fun VaultActivity.confirmPurge(session: VaultSession, entries: List<VaultEntry>, expiredOnly: Boolean) {
    clearPage()
    val heading = if (expiredOnly) "清理过期条目" else "彻底删除"
    vaultTopBar(heading, "不可撤销") { trashPage(session) }
    vaultHeroCard(
        title = if (expiredOnly) "将清理 ${entries.size} 条过期条目。" else entries.single().title,
        subtitle = "确认后将从当前密码库中彻底删除。旧备份可能仍保留副本。",
        iconRes = R.drawable.ic_fn_alert,
    )
    val card = vaultGlassCard(strong = true)
    val status = label("", 12.5f, card, muted = true)
    action(if (expiredOnly) "确认清理过期条目" else "确认彻底删除", card, danger = true) {
        entryWork(status, {
            if (expiredOnly) store.purgeExpired(session, entries, clock::millis)
            else { store.purgeEntry(session, entries.single()); true }
        }) { deleted -> trashPage(session, if (deleted) "已彻底删除" else "可恢复期限已变化，请重新核对") }
    }
    action("取消", card) { trashPage(session) }
}
