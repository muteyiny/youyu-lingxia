package local.youyu.xiaozhang.store

import android.content.Context
import androidx.room.Room
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID
import java.util.concurrent.Callable
import local.youyu.xiaozhang.store.LedgerDb.*

const val MAX_CENTS = 99_999_999_999L
const val RECYCLE_MS = 30L * 24 * 60 * 60 * 1000
const val DAILY = "daily"
enum class Direction(val title: String, val role: String) {
    EXPENSE("支出","ordinary"), INCOME("收入","ordinary"), REFUND("退款","refund"),
    TRANSFER("转账","transfer"), REPAYMENT("还本金","repayment");
    companion object { val ordinary = listOf(EXPENSE, INCOME) }
}

object Money {
    private val decimal = Regex("[0-9]{1,9}(\\.[0-9]{1,2})?")
    fun preview(text:String): Long? = text.trim().takeIf(decimal::matches)?.let {BigDecimal(it).movePointRight(2).longValueExact()}
    fun parse(text: String, zeroAllowed: Boolean = false): Long {
        val input = text.trim()
        require(decimal.matches(input)) { "金额最多九位整数、两位小数" }
        val cents = BigDecimal(input).movePointRight(2).longValueExact()
        require(cents in (if (zeroAllowed) 0L else 1L)..MAX_CENTS) { "金额超出范围或为零" }
        return cents
    }
    fun decimal(cents: Long): String = BigDecimal.valueOf(cents, 2).toPlainString()
    fun display(cents: Long): String = format(BigDecimal.valueOf(cents, 2))
    fun magnitude(cents: Long): String = format(BigDecimal.valueOf(cents, 2).abs())
    private fun format(amount: BigDecimal): String = "¥" + java.text.DecimalFormat("#,##0.00",
        java.text.DecimalFormatSymbols(java.util.Locale.US)).format(amount)
}

fun businessDay(at: Long): LocalDate = Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault()).toLocalDate()
private fun uid() = UUID.randomUUID().toString()
private fun name(value: String) = value.trim().also { require(it.length in 1..64) { "名称须为 1 至 64 个字符" } }

data class Draft(val book: String, val direction: Direction, val category: String?, val account: String?,
    val cents: Long, val at: Long, val day: LocalDate = businessDay(at), val merchant: String = "",
    val memo: String = "", val media: String? = null, val original: String? = null,
    val otherAccount: String? = null, val fee: Long = 0)
data class LedgerView(val books: List<Book>, val accounts: List<Account>, val categories: List<Category>,
    val entries: List<Revision>, val balances: Map<String,Long?>, val profile: Profile, val budgets: List<BudgetPeriod>,
    val rules: List<Billing> = emptyList(), val terms: List<Term> = emptyList(), val allocations: List<Allocation> = emptyList(),
    val delivered: List<SentReminder> = emptyList(), val batches: List<ImportBatch> = emptyList(),
    val importItems: List<ImportItem> = emptyList(), val links: List<Link> = emptyList(),
    val notices: List<Observation> = emptyList(), val reviews: List<NoticeReview> = emptyList(),
    val merchantRules: List<MerchantRule> = emptyList(), val bookingHint: String? = null,
    val preferences: PortableSettings = PortableSettings(), val purgedTickets: Set<String> = emptySet(),
    val balanceChecks: List<BalanceCheck> = emptyList(), val latestChecks: Map<String,BalanceCheck> = emptyMap(), val calendarMarks: List<PlanDao.Mark> = emptyList()) {
    fun account(id: String?) = accounts.find { it.id == id }
    fun accountCaption(account: Account): String {
        val detail = if(account.tail.isEmpty()) account.kind else "尾号 " + account.tail
        val basic = account.name + " · " + detail
        val same = accounts.filter { it.name==account.name && it.tail==account.tail && (it.tail.isNotEmpty() || it.kind==account.kind) }
        return if(same.size==1) basic else basic + " · 账户 " + (same.indexOfFirst { it.id==account.id }+1)
    }
    fun book(id: String) = books.first { it.id == id }
    fun merchantCategory(book: String, merchant: String) =
        merchantRules.find { it.bookId == book && it.merchant == merchant.trim() }?.categoryId
    fun category(id: String) = categories.first { it.id == id }
    fun categoryChoices(book: String, type: Direction, retained: String? = null, inherited: String? = null) = categories.filter {
        it.bookId == book && it.direction == type.name && (!it.archived || it.id == retained || it.id == inherited)
    }
}

class Ledger(val db: LedgerDb, internal val now: () -> Long = System::currentTimeMillis) {
    internal var autoRecordNotifications: () -> Boolean = { true }
    internal var showBookingHint: (Direction) -> Boolean = { true }
    val dao = db.ledger()
    internal val vaultAccess = local.youyu.xiaozhang.vault.VaultAccess()
    fun <T> atomic(work: () -> T): T = db.runInTransaction(Callable { work() })

    fun initialize() = atomic {
        if (dao.books().isEmpty()) {
            createBook("日常账本", DAILY)
            createBook("旅行账本", TRAVEL)
            dao.insertProfile(Profile())
        }
        dao.sharedNumbers().forEach(::syncNumber)
        // Version 21 could persist both receipts and the refund without booking its earlier payment.
        dao.missingEarlierPayments(System.currentTimeMillis()-OBSERVATION_AGE).forEach(::bookEarlierPayment)
    }

    fun createBook(label: String, id: String = uid()): String = atomic {
        dao.insertBook(Book().apply { this.id = id; this.name = name(label) })
        listOf("餐饮","交通","购物","其他").forEach { createCategory(id, Direction.EXPENSE, it) }
        listOf("工资","其他收入").forEach { createCategory(id, Direction.INCOME, it) }
        id
    }

    fun defaultBook(id: String) = atomic {
        require(dao.books().any { it.id == id }) { "请选择有效账本" }
        val profile = dao.profile()
        profile.defaultBookId = id
        dao.updateProfile(profile)
    }

    @JvmOverloads
    fun createCategory(bookId: String, type: Direction, label: String, icon: ExpenseIcon? = null): String {
        require(type in Direction.ordinary) { "分类仅支持支出或收入" }
        require(icon == null || type == Direction.EXPENSE) { "收入分类不支持支出图标" }
        val row = Category().apply {
            expenseIcon = icon
            id = uid(); name = name(label); this.bookId = bookId; direction = type.name
        }
        dao.insertCategory(row)
        return row.id
    }
    internal fun resolveExpensePreset(book: String, preset: ExpenseIcon): String = atomic {
        val rows = dao.expenseCategoriesNamed(book, preset.title)
        rows.firstOrNull { !it.archived }?.id ?: run {
            require(rows.isEmpty()) { "该分类已移除，请重新选择" }
            createCategory(book, Direction.EXPENSE, preset.title)
        }
    }
    fun renameCategory(id: String, label: String) = editCategory(id, label) {}

    fun updateCategory(id: String, label: String, icon: ExpenseIcon?) = editCategory(id, label) { row ->
        require(icon == null || row.direction == Direction.EXPENSE.name) { "收入分类不支持支出图标" }
        row.expenseIcon = icon
    }

    private fun editCategory(id: String, label: String, change: (Category) -> Unit) = atomic {
        val row = requireNotNull(dao.category(id)) { "分类不存在" }
        require(!row.archived) { "该分类已移除" }
        row.name = name(label)
        change(row)
        dao.updateCategory(row)
    }
    fun archiveCategory(id: String) = atomic {
        val category = requireNotNull(dao.category(id)) { "分类不存在" }
        require(id != pendingCategory(category.bookId, Direction.valueOf(category.direction))) { "待分类用于接收未指定分类的账单" }
        category.archived = true
        dao.updateCategory(category)
        dao.removeMerchantRulesForCategory(id)
    }
    @JvmOverloads
    fun saveAccount(id: String?, label: String, kind: String, tail: String, balance: Long?,
                    institution: String? = null, note: String? = null): String = atomic {
        require(kind in assetKinds + creditKinds && (tail.isEmpty() || tail.matches(Regex("[0-9]{4}")))) { "请填写四位尾号或留空" }
        require(balance == null || balance in 0..MAX_CENTS) { "余额超出范围" }
        val account = if (id == null) Account().also { it.id = uid(); it.anchorAt = now() }
            else requireNotNull(dao.account(id)) { "账户不存在" }
        require(id == null || account.isCredit == (kind in creditKinds)) { "已有账户不能在资产与信用之间转换" }
        if (balance != null) {
            require(account.anchorCents == null) { "已有余额基准，仅可修改账户资料" }
            account.anchorCents = balance
            account.anchorAt = now()
        }
        account.name = name(label)
        account.kind = kind
        account.tail = tail
        institution?.trim()?.let {
            require(it.length <= 64) { "机构名称最多 64 个字符" }
            account.institution = it
        }
        note?.trim()?.let {
            require(it.length <= 1000) { "账户备注最多 1000 个字符" }
            account.note = it
        }
        if (id == null) dao.insertAccount(account) else dao.updateAccount(account)
        account.id
    }
    fun view() = atomic {
        val accounts = dao.accounts()
        val impacts = dao.impacts().groupBy { it.accountId }
        val balanceChecks = dao.balanceChecks()
        val currentTime = now()
        val latest = balanceChecks.filter { it.effectiveAt <= currentTime }.associateBy { it.accountId }
        val balances = accounts.associate { a -> a.id to a.balanceAt(latest[a.id], impacts[a.id].orEmpty()) }
        LedgerView(dao.books(), accounts, dao.categories(), dao.current(), balances, requireNotNull(dao.profile()), dao.budgetPeriods(),
            dao.billing(), dao.latestTerms(), dao.latestAllocations(),dao.sentReminders(),dao.batches(),dao.importItems(),dao.links(),
            dao.retainedNotices(System.currentTimeMillis()-OBSERVATION_AGE).also(::decorateCurrency), dao.reviews(), dao.merchantRules(), dao.bookingHint(),
            PortableSettings.read(this), dao.purgedTickets().toSet(), balanceChecks, latest, db.plans().marks())
    }
    private fun addMedia(bytes: ByteArray): String {
        require(bytes.size in 1..Images.MAX_BYTES && Images.valid(bytes)) { "图片格式或大小无效" }
        return Media().also { it.id = uid(); it.jpeg = bytes; dao.insertMedia(it) }.id
    }
    fun profile(label: String, enabled: Boolean, avatar: ByteArray? = null) = atomic {
        require(label.trim().length <= 40) { "昵称最多 40 个字符" }
        val p = dao.profile()
        p.nickname = label.trim()
        p.attachments = enabled
        if (avatar != null) p.avatarId = addMedia(avatar)
        dao.updateProfile(p)
    }
    private fun matches(id: String, version: Int): Revision {
        val old = dao.latest(id)
        require(old != null && old.version == version) { "账单已变更，请重新打开" }
        require(!dao.ticket(id).purged) { "账单已彻底删除" }
        return old
    }
    @JvmOverloads
    fun save(id: String, expected: Int, draft: Draft, picture: ByteArray? = null,
             schedule: List<Term>? = null, shares: List<Allocation>? = null, sourceKey: String? = null) = atomic {
        val previous = if (expected == 0) {
            require(dao.latest(id) == null) { "这笔账单已保存" }
            dao.insertTicket(Ticket().apply { this.id = id; role = draft.direction.role })
            null
        } else matches(id, expected).also { require(it.deletedAt == null) { "请先恢复账单" } }
        require(dao.ticket(id).role == draft.direction.role) { "不能更换这笔资金变动的类型" }
        require(draft.day.year in 1900..9999) { "账务日期须在 1900 至 9999 年之间" }
        val original = draft.original?.let { dao.latest(it) }
        if (draft.category != null && draft.category != previous?.categoryId && draft.category != original?.categoryId) {
            require(dao.category(draft.category)?.archived != true) { "该分类已移除，请重新选择" }
        }
        require(draft.merchant.length <= 128 && draft.memo.length <= 1000) { "金额、商家或备注超出范围" }
        val r = Revision().apply {
            ticketId = id; version = expected + 1; parentVersion = expected
            bookId = draft.book; direction = draft.direction.name; categoryId = draft.category; accountId = draft.account
            originalId = draft.original; otherAccountId = draft.otherAccount; feeCents = draft.fee
            cents = draft.cents; occurredAt = draft.at; day = draft.day.toString()
            merchant = draft.merchant.trim(); memo = draft.memo.trim()
            mediaId = picture?.let { require(dao.profile().attachments) { "附件入口已关闭" }; addMedia(it) } ?: draft.media
        }
        if (sourceKey != null) attachSource(id,sourceKey)
        append(r,expected,schedule,shares)
    }
    private fun append(r: Revision, source: Int, schedule: List<Term>?=null, shares: List<Allocation>?=null) {
        validateMovement(r, dao)
        val originalId = r.originalId
        if (r.deletedAt == null && originalId != null) {
            val previous = dao.latest(r.ticketId)
            // An edit to the purchase may have left a historical conflict. Reducing it remains possible.
            val addsRefund = previous == null || previous.deletedAt != null ||
                previous.originalId != originalId || r.cents > previous.cents
            if (addsRefund) {
                val purchase = dao.latest(originalId)
                require(purchase != null && purchase.deletedAt == null && purchase.type == Direction.EXPENSE) {
                    "关联的原支出已不可用，请先核对原单"
                }
                val remaining = purchase.cents - dao.otherRefundCents(originalId, r.ticketId)
                require(r.cents <= remaining) { "累计退款会超过原支出，请核对退款金额和其他关联退款" }
            }
        }
        r.modifiedAt = now()
        dao.insertRevision(r)
        if (r.version > 1) dao.dismissHint(r.ticketId)
        dao.removeImpact(r.ticketId)
        dao.clearRefundLink(r.ticketId)
        if (r.deletedAt == null) {
            if (r.originalId != null) dao.insertLink(Link().apply {
                id = r.ticketId; ticketId = r.ticketId; relation = "refund"
                relatedId = r.originalId; linkedCents = r.cents
            })
            writeEffects(r, dao)
        }
        writeScheduleVersion(r,source,schedule,shares)
    }
    internal fun unlinkOrdinaryAccount(row: Revision) {
        require(row.type in Direction.ordinary)
        val previous = row.version
        row.accountId = null
        row.parentVersion = previous
        row.version++
        append(row, previous)
    }

    private fun canRecover(r: Revision) = r.deletedAt?.let { it >= now() - RECYCLE_MS } ?: true
    fun recycleBills(targets: List<Revision>, restore: Boolean = false) = atomic {
        // Installment allocations and linked refunds depend on the original expense.
        val ordered = targets.sortedBy { if (restore) it.type != Direction.EXPENSE else it.type == Direction.EXPENSE }
        ordered.forEach { recycle(it.ticketId, it.version, restore) }
    }
    fun recycle(id: String, version: Int, restore: Boolean) = atomic {
        val r = matches(id, version)
        require((r.deletedAt != null) == restore && canRecover(r)) { "账单状态已改变或已超过恢复期" }
        r.parentVersion = version; r.version++; r.deletedAt = if (restore) null else now()
        append(r,version)
    }
    fun undo(id: String, version: Int) = atomic {
        val current = matches(id, version)
        require(canRecover(current)) { "已超过恢复期" }
        val target = if (current.parentVersion == 0) {
            require(current.deletedAt == null) { "当前没有可撤销的修改" }
            current.apply { deletedAt = now() }
        } else requireNotNull(dao.revision(id, current.parentVersion))
        val source = target.version
        if (target.accountId != null && dao.account(target.accountId) == null) {
            require(target.type in Direction.ordinary && dao.terms(id, source).isEmpty()) { "此版本依赖已删除的账户，无法撤销到该版本" }
            target.accountId = null
        }
        target.version = version + 1
        append(target,source)
    }
    companion object {
        fun open(context: Context, filename: String = "personal-ledger.db"): LedgerDb =
            Room.databaseBuilder(context.applicationContext, LedgerDb::class.java, filename).addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8, MIGRATION_8_9, MIGRATION_9_10, MIGRATION_10_11, MIGRATION_11_12, MIGRATION_12_13, MIGRATION_13_14,MIGRATION_14_15, MIGRATION_15_16, MIGRATION_16_17, MIGRATION_17_18, MIGRATION_18_19, MIGRATION_19_20, local.youyu.xiaozhang.vault.MIGRATION_20_21, MIGRATION_21_22, MIGRATION_22_23, MIGRATION_23_24)
                .addMigrations(MIGRATION_24_25, MIGRATION_25_26, migrateCalendarMarks(context, filename), MIGRATION_27_28, MIGRATION_28_29)
                .addCallback(PortableSettings.onOpen(context.applicationContext)).build()

        internal fun migrateCalendarMarks(context: Context, filename: String) = object : androidx.room.migration.Migration(26,27) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE calendar_marks (day INTEGER NOT NULL PRIMARY KEY, title TEXT NOT NULL, icon TEXT NOT NULL)")
                if (filename != "personal-ledger.db") return
                val raw = context.getSharedPreferences("youyu-ui-prefs", Context.MODE_PRIVATE).getString("dayMarks", null) ?: return
                val marks = org.json.JSONObject(raw)
                for (iso in marks.keys()) {
                    val value = marks.getJSONObject(iso)
                    val title = value.getString("t")
                    require(title.isNotBlank()) { "日历标注缺少标题" }
                    val icon = PlanDao.MarkIcon.valueOf(value.getString("i"))
                    db.execSQL("INSERT INTO calendar_marks(day,title,icon) VALUES(?,?,?)",
                        arrayOf<Any>(LocalDate.parse(iso).toEpochDay(),title,icon.name))
                }
            }
        }

        val MIGRATION_28_29 = object : androidx.room.migration.Migration(28,29) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE accounts ADD COLUMN removed INTEGER NOT NULL DEFAULT 0")
            }
        }

        val MIGRATION_27_28 = object : androidx.room.migration.Migration(27,28) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE categories ADD COLUMN expenseIcon TEXT")
            }
        }

        val MIGRATION_25_26 = object : androidx.room.migration.Migration(25,26) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS wechat_receipts (id TEXT NOT NULL PRIMARY KEY, state TEXT NOT NULL, businessKey TEXT, ticketId TEXT, cents INTEGER NOT NULL, seenAt INTEGER NOT NULL, receivedAt INTEGER)")
            }
        }

        val MIGRATION_24_25 = object : androidx.room.migration.Migration(24,25) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE portable_settings ADD COLUMN lightStyle TEXT NOT NULL DEFAULT 'Paper'")
            }
        }

        val MIGRATION_23_24 = object : androidx.room.migration.Migration(23,24) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE accounts ADD COLUMN institution TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE accounts ADD COLUMN note TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE categories ADD COLUMN archived INTEGER NOT NULL DEFAULT 0")
                db.execSQL("CREATE TABLE balance_checks (id TEXT NOT NULL PRIMARY KEY, accountId TEXT NOT NULL, day TEXT NOT NULL, effectiveAt INTEGER NOT NULL, recordedAt INTEGER NOT NULL, beforeCents INTEGER NOT NULL, actualCents INTEGER NOT NULL, FOREIGN KEY(accountId) REFERENCES accounts(id) ON UPDATE NO ACTION ON DELETE NO ACTION)")
                db.execSQL("CREATE UNIQUE INDEX index_balance_checks_accountId_effectiveAt_recordedAt ON balance_checks(accountId,effectiveAt,recordedAt)")
            }
        }

        val MIGRATION_22_23 = object : androidx.room.migration.Migration(22,23) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS portable_settings (id INTEGER NOT NULL PRIMARY KEY, appearance TEXT NOT NULL, reduceMotion INTEGER NOT NULL DEFAULT 0)")
                db.execSQL("ALTER TABLE tickets ADD COLUMN purged INTEGER NOT NULL DEFAULT 0")
            }
        }
        val MIGRATION_14_15 = object : androidx.room.migration.Migration(14,15) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE notice_work (id TEXT NOT NULL PRIMARY KEY, source TEXT NOT NULL, stage TEXT NOT NULL, state TEXT NOT NULL, scope TEXT, payload TEXT, owner TEXT, posted INTEGER NOT NULL, due INTEGER, attempts INTEGER NOT NULL)")
                db.execSQL("CREATE INDEX index_notice_work_scope ON notice_work(scope)")
                db.execSQL("CREATE INDEX index_notice_work_due ON notice_work(due)")
            }
        }
        val MIGRATION_13_14 = object : androidx.room.migration.Migration(13,14) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("""CREATE TABLE booking_hints (ticketId TEXT NOT NULL PRIMARY KEY,
                    FOREIGN KEY(ticketId) REFERENCES tickets(id) ON DELETE CASCADE)""")
                db.execSQL("ALTER TABLE observation_receipts ADD COLUMN completedAt INTEGER")
                db.execSQL("ALTER TABLE observation_receipts ADD COLUMN confirmedCny INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE profile ADD COLUMN defaultBookId TEXT NOT NULL DEFAULT 'daily'")
                db.execSQL("""CREATE TABLE merchant_rules (bookId TEXT NOT NULL, merchant TEXT NOT NULL,
                    categoryId TEXT NOT NULL, PRIMARY KEY(bookId,merchant),
                    FOREIGN KEY(bookId) REFERENCES books(id), FOREIGN KEY(categoryId) REFERENCES categories(id))""")
                db.execSQL("CREATE INDEX index_merchant_rules_categoryId ON merchant_rules(categoryId)")
            }
        }
        val MIGRATION_12_13 = object : androidx.room.migration.Migration(12,13) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE notice_reviews ADD COLUMN decisionOriginalTicket TEXT")
                db.execSQL("ALTER TABLE notice_reviews ADD COLUMN decisionNumberTicket TEXT")
            }
        }
        val MIGRATION_11_12 = object : androidx.room.migration.Migration(11,12) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("""CREATE TABLE notice_reviews (observationId TEXT NOT NULL, stage TEXT NOT NULL,
                    accountId TEXT, ticketId TEXT, manualMatch INTEGER NOT NULL, historicalCents INTEGER, historicalMerchant TEXT,
                    PRIMARY KEY(observationId,stage),
                    FOREIGN KEY(observationId) REFERENCES observations(id) ON DELETE CASCADE,
                    FOREIGN KEY(accountId) REFERENCES accounts(id) ON DELETE SET NULL,
                    FOREIGN KEY(ticketId) REFERENCES tickets(id) ON DELETE SET NULL)""")
                db.execSQL("CREATE INDEX index_notice_reviews_accountId ON notice_reviews(accountId)")
                db.execSQL("CREATE INDEX index_notice_reviews_ticketId ON notice_reviews(ticketId)")
            }
        }
        val MIGRATION_10_11 = object : androidx.room.migration.Migration(10,11) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE observation_receipts ADD COLUMN readingStage TEXT")
                db.execSQL("ALTER TABLE observation_receipts ADD COLUMN readingCents INTEGER")
                // The first observation revision has never changed stage or amount. An
                // advanced row cannot supply a historical reading for its old receipts.
                db.execSQL("""UPDATE observation_receipts SET
                    readingStage=(SELECT stage FROM observations WHERE id=observationId),
                    readingCents=(SELECT cents FROM observations WHERE id=observationId)
                    WHERE observationId IN (SELECT id FROM observations WHERE revision=1 AND stage IS NOT NULL)
                    AND (instr(digest,'!')>0 OR observationId IN
                         (SELECT observationId FROM observation_receipts GROUP BY observationId HAVING count(*)=1))""")
            }
        }
        val MIGRATION_9_10 = object : androidx.room.migration.Migration(9,10) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE observations ADD COLUMN stage TEXT")
            }
        }
        val MIGRATION_8_9 = object : androidx.room.migration.Migration(8,9) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE observations ADD COLUMN amountIssue TEXT")
                db.execSQL("ALTER TABLE observations ADD COLUMN lastSlot TEXT")
                db.execSQL("CREATE INDEX index_observations_lastSlot ON observations(lastSlot)")
                db.execSQL("CREATE INDEX index_observations_sourcePackage_businessKey ON observations(sourcePackage,businessKey)")
                db.execSQL("ALTER TABLE observations ADD COLUMN conflictingEvidence INTEGER NOT NULL DEFAULT 0")
            }
        }
        val MIGRATION_7_8 = object : androidx.room.migration.Migration(7,8) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE observations ADD COLUMN channel TEXT")
            }
        }
        val MIGRATION_6_7 = object : androidx.room.migration.Migration(6,7) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("""CREATE TABLE observations (id TEXT NOT NULL PRIMARY KEY, source TEXT NOT NULL,
                    sourcePackage TEXT NOT NULL, slot TEXT NOT NULL, status TEXT NOT NULL, businessKey TEXT,
                    numberTail TEXT, merchant TEXT, fundingHint TEXT, cents INTEGER, firstPost INTEGER NOT NULL,
                    lastPost INTEGER NOT NULL, eventTime INTEGER NOT NULL, revision INTEGER NOT NULL, active INTEGER NOT NULL)""")
                db.execSQL("CREATE INDEX index_observations_slot ON observations(slot)")
                db.execSQL("CREATE INDEX index_observations_lastPost ON observations(lastPost)")
                db.execSQL("""CREATE TABLE observation_receipts (digest TEXT NOT NULL PRIMARY KEY, observationId TEXT NOT NULL,
                    FOREIGN KEY(observationId) REFERENCES observations(id) ON UPDATE NO ACTION ON DELETE CASCADE)""")
                db.execSQL("CREATE INDEX index_observation_receipts_observationId ON observation_receipts(observationId)")
            }
        }
        val MIGRATION_5_6 = object : androidx.room.migration.Migration(5,6) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("""CREATE TABLE import_batches (id TEXT NOT NULL PRIMARY KEY, bookId TEXT NOT NULL REFERENCES books(id),
                    source TEXT NOT NULL, fileHash TEXT NOT NULL, createdAt INTEGER NOT NULL, undoneAt INTEGER, skipped INTEGER NOT NULL)""")
                db.execSQL("CREATE INDEX index_import_batches_bookId ON import_batches(bookId)")
                db.execSQL("""CREATE TABLE import_items (batchId TEXT NOT NULL REFERENCES import_batches(id), lineNumber INTEGER NOT NULL,
                    ticketId TEXT NOT NULL REFERENCES tickets(id), evidenceKey TEXT NOT NULL, channel TEXT NOT NULL,
                    added INTEGER NOT NULL, bound INTEGER NOT NULL, PRIMARY KEY(batchId,lineNumber))""")
                db.execSQL("CREATE INDEX index_import_items_ticketId ON import_items(ticketId)")
            }
        }
        val MIGRATION_4_5 = object : androidx.room.migration.Migration(4,5) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("""CREATE TABLE credit_rules (accountId TEXT NOT NULL PRIMARY KEY REFERENCES accounts(id),
                    statementNumber INTEGER NOT NULL,dueNumber INTEGER NOT NULL,monthOffset INTEGER NOT NULL,
                    reminders INTEGER NOT NULL,leadDays TEXT NOT NULL,localTime TEXT NOT NULL)""")
                db.execSQL("""CREATE TABLE installment_terms (ticketId TEXT NOT NULL,version INTEGER NOT NULL,number INTEGER NOT NULL,
                    statementDate TEXT NOT NULL,dueDate TEXT NOT NULL,principal INTEGER NOT NULL,fee INTEGER NOT NULL,
                    PRIMARY KEY(ticketId,version,number),FOREIGN KEY(ticketId,version) REFERENCES revisions(ticketId,version))""")
                db.execSQL("""CREATE TABLE term_allocations (ticketId TEXT NOT NULL,version INTEGER NOT NULL,purchaseId TEXT NOT NULL REFERENCES tickets(id),
                    number INTEGER NOT NULL,principal INTEGER NOT NULL,fee INTEGER NOT NULL,PRIMARY KEY(ticketId,version,purchaseId,number),
                    FOREIGN KEY(ticketId,version) REFERENCES revisions(ticketId,version))""")
                db.execSQL("CREATE INDEX index_term_allocations_purchaseId ON term_allocations(purchaseId)")
                db.execSQL("""CREATE TABLE sent_reminders (accountId TEXT NOT NULL REFERENCES accounts(id),cycle TEXT NOT NULL,lead INTEGER NOT NULL,
                    PRIMARY KEY(accountId,cycle,lead))""")
            }
        }
        val MIGRATION_3_4 = object : androidx.room.migration.Migration(3, 4) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("""CREATE TABLE revisions_v4 (ticketId TEXT NOT NULL REFERENCES tickets(id),
                    version INTEGER NOT NULL,parentVersion INTEGER NOT NULL,bookId TEXT NOT NULL REFERENCES books(id),
                    direction TEXT NOT NULL,categoryId TEXT REFERENCES categories(id),accountId TEXT REFERENCES accounts(id),
                    cents INTEGER NOT NULL,occurredAt INTEGER NOT NULL,day TEXT NOT NULL,merchant TEXT NOT NULL,
                    memo TEXT NOT NULL,mediaId TEXT REFERENCES media(id),deletedAt INTEGER,modifiedAt INTEGER NOT NULL,
                    originalId TEXT REFERENCES tickets(id),otherAccountId TEXT REFERENCES accounts(id),
                    feeCents INTEGER NOT NULL DEFAULT 0,PRIMARY KEY(ticketId,version))""")
                val fields = "ticketId,version,parentVersion,bookId,direction,categoryId,accountId,cents,occurredAt,day,merchant,memo,mediaId,deletedAt,modifiedAt"
                db.execSQL("INSERT INTO revisions_v4 ($fields) SELECT $fields FROM revisions ORDER BY rowid")
                db.execSQL("DROP TABLE revisions")
                db.execSQL("ALTER TABLE revisions_v4 RENAME TO revisions")
                for (column in listOf("bookId","categoryId","accountId","mediaId","originalId","otherAccountId"))
                    db.execSQL("CREATE INDEX index_revisions_$column ON revisions($column)")
            }
        }
        val MIGRATION_2_3 = object : androidx.room.migration.Migration(2, 3) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("""CREATE TABLE budgets (id TEXT NOT NULL PRIMARY KEY, bookId TEXT NOT NULL,
                    cycle TEXT NOT NULL, startDay TEXT NOT NULL, endDay TEXT NOT NULL, totalCents INTEGER NOT NULL,
                    FOREIGN KEY(bookId) REFERENCES books(id))""")
                db.execSQL("CREATE UNIQUE INDEX index_budgets_bookId_startDay ON budgets(bookId,startDay)")
                db.execSQL("""CREATE TABLE budget_limits (budgetId TEXT NOT NULL, categoryId TEXT NOT NULL,
                    cents INTEGER NOT NULL, PRIMARY KEY(budgetId,categoryId),
                    FOREIGN KEY(budgetId) REFERENCES budgets(id), FOREIGN KEY(categoryId) REFERENCES categories(id))""")
                db.execSQL("CREATE INDEX index_budget_limits_categoryId ON budget_limits(categoryId)")
            }
        }
        val MIGRATION_1_2 = object : androidx.room.migration.Migration(1, 2) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("""CREATE TABLE new_impacts (ticketId TEXT NOT NULL, accountId TEXT NOT NULL,
                    delta INTEGER NOT NULL, occurredAt INTEGER NOT NULL, PRIMARY KEY(ticketId,accountId),
                    FOREIGN KEY(ticketId) REFERENCES tickets(id) ON UPDATE NO ACTION ON DELETE NO ACTION,
                    FOREIGN KEY(accountId) REFERENCES accounts(id) ON UPDATE NO ACTION ON DELETE NO ACTION)""")
                db.execSQL("INSERT INTO new_impacts SELECT ticketId,accountId,delta,occurredAt FROM impacts")
                db.execSQL("DROP TABLE impacts")
                db.execSQL("ALTER TABLE new_impacts RENAME TO impacts")
                db.execSQL("CREATE INDEX index_impacts_accountId ON impacts(accountId)")
                db.execSQL("ALTER TABLE tickets ADD COLUMN role TEXT NOT NULL DEFAULT 'ordinary'")
                db.execSQL("""CREATE TABLE links (id TEXT NOT NULL PRIMARY KEY, ticketId TEXT NOT NULL,
                    relation TEXT NOT NULL, relatedId TEXT, evidenceKey TEXT, linkedCents INTEGER,
                    FOREIGN KEY(ticketId) REFERENCES tickets(id) ON UPDATE NO ACTION ON DELETE NO ACTION,
                    FOREIGN KEY(relatedId) REFERENCES tickets(id) ON UPDATE NO ACTION ON DELETE NO ACTION)""")
                db.execSQL("CREATE INDEX index_links_ticketId ON links(ticketId)")
                db.execSQL("CREATE INDEX index_links_relatedId ON links(relatedId)")
                db.execSQL("CREATE UNIQUE INDEX index_links_evidenceKey ON links(evidenceKey)")
            }
        }
    }
}
