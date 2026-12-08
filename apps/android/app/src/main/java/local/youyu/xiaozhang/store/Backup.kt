package local.youyu.xiaozhang.store

import android.content.Context
import android.database.Cursor
import android.util.Base64
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.LocalDate
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

// The manifest has stable collection and field names. SQLite pages and computed balances are never exported.
private data class Collection(val key: String,val table: String,val fields: List<String>)
private fun collection(key: String,table: String,fields: String) = Collection(key,table,fields.split(' '))
private val legacyCollections = listOf(
    collection("ledgers","books","id name"),
    collection("fundingAccounts","accounts","id name kind tail anchorCents anchorAt"),
    collection("categories","categories","id name bookId direction"),
    collection("images","media","id jpeg"),
    collection("localProfile","profile","id nickname avatarId attachments"),
    collection("transactions","tickets","id role"),
    collection("history","revisions","ticketId version parentVersion bookId direction categoryId accountId cents occurredAt day merchant memo mediaId deletedAt modifiedAt"),
    collection("associations","links","id ticketId relation relatedId evidenceKey linkedCents")
)
private val budgetCollections = legacyCollections + listOf(
    collection("budgets","budgets","id bookId cycle startDay endDay totalCents"),
    collection("categoryLimits","budget_limits","budgetId categoryId cents")
)
private val moneyCollections = budgetCollections.map { c ->
    if (c.table=="revisions") c.copy(fields=c.fields+listOf("originalId","otherAccountId","feeCents")) else c
}
private val installmentCollections = listOf(
    collection("creditRules","credit_rules","accountId statementNumber dueNumber monthOffset reminders leadDays localTime"),
    collection("terms","installment_terms","ticketId version number statementDate dueDate principal fee"),
    collection("allocations","term_allocations","ticketId version purchaseId number principal fee"),
    collection("delivered","sent_reminders","accountId cycle lead")
)
private val formatFour = moneyCollections + installmentCollections
private val fileCollections = listOf(
    collection("importBatches","import_batches","id bookId source fileHash createdAt undoneAt skipped"),
    collection("importItems","import_items","batchId lineNumber ticketId evidenceKey channel added bound")
)
private val formatFive = formatFour + fileCollections
private val collections = formatFive.map {
    if (it.table == "profile") it.copy(fields=it.fields+"defaultBookId") else it
} + collection("merchantRules","merchant_rules","bookId merchant categoryId")
private val imageCollection = collections.single { it.table == "media" }
private val portableLedger = collections.filterNot { it == imageCollection }.map { c ->
    when (c.table) {
        "revisions" -> c.copy(fields=c.fields-"mediaId")
        "profile" -> c.copy(fields=c.fields-setOf("attachments","avatarId"))
        "tickets" -> c.copy(fields=c.fields+"purged")
        else -> c
    }
}
private val balanceChecks = collection("balanceChecks","balance_checks","id accountId day effectiveAt recordedAt beforeCents actualCents")
private val ledgerWithAccountDetails = portableLedger.map { c ->
    when (c.table) {
        "accounts" -> c.copy(fields=c.fields+listOf("institution","note"))
        "categories" -> c.copy(fields=c.fields+"archived")
        else -> c
    }
} + balanceChecks
private val ledgerWithCategoryIcons = ledgerWithAccountDetails.map { c ->
    if (c.table == "categories") c.copy(fields = c.fields + "expenseIcon") else c
}
private val ledgerWithRemovedAccounts = ledgerWithCategoryIcons.map { c ->
    if (c.table == "accounts") c.copy(fields = c.fields + "removed") else c
}
private val planCollections = listOf(
    collection("planRules","plan_rules","id startDay title reminderMinute active"),
    collection("planItems","plan_items","id ruleId day title reminderMinute state completedAt deletedAt revision"),
    collection("planReminderReceipts","plan_reminder_receipts","itemId minute")
)

private val markedPlans = planCollections + collection("calendarMarks","calendar_marks","day title icon")

private fun planValue(field: String,value: Any): Any? {
    if (value === JSONObject.NULL) {
        require(field in setOf("ruleId","reminderMinute","completedAt","deletedAt")) { "计划缺少必填字段" }
        return null
    }
    if (field == "icon") return PlanDao.MarkIcon.valueOf(value as? String ?: throw IllegalArgumentException("标注图标无效")).name
    if (field == "title" || field == "state") {
        require(value is String) { "计划文本类型无效" }
        if (field == "title") require(value.isNotBlank() && value == value.trim()) { "计划标题无效" }
        else require(value in setOf("PENDING","DONE","CANCELLED")) { "计划状态无效" }
        return value
    }
    require(value is Int || value is Long) { "计划数值字段类型无效" }
    val n = (value as Number).toLong()
    val valid = when (field) {
        "id","ruleId","itemId" -> n in 1 until Long.MAX_VALUE
        "day","startDay" -> n in LocalDate.MIN.toEpochDay()..LocalDate.MAX.toEpochDay()
        "minute","reminderMinute" -> n in 0..1439
        "active" -> n in 0..1
        "completedAt","deletedAt" -> true // Device clock timestamps use signed epoch milliseconds.
        "revision" -> n in 0 until Long.MAX_VALUE
        else -> error("未知计划字段")
    }
    require(valid) { "计划数值超出范围" }
    return n
}
private fun digest(bytes: ByteArray) = Base64.encodeToString(MessageDigest.getInstance("SHA-256").digest(bytes),Base64.NO_WRAP)
private fun SupportSQLiteDatabase.scalar(sql: String): Long = query(sql).use { it.moveToFirst(); it.getLong(0) }

object LedgerBackup {
    const val CURRENT_FORMAT = 14
    const val MAX_FILE = 12 * 1024 * 1024
    private const val MAX_ROWS = 40_000
    private val magic = "YYBOOK01".toByteArray(Charsets.US_ASCII)
    private const val ROUNDS = 600_000
    private val random = SecureRandom()

    fun manifest(store: Ledger): JSONObject = store.atomic {
        require(!store.dao.hasRemovedAccounts()) { "此账本包含已删除账户的历史，请使用模块备份" }
        val doc = JSONObject().put("format",7).put("module","ordinary-ledger").put("createdAt",System.currentTimeMillis())
        writeRows(store,doc,collections + planCollections)
        doc
    }
    private fun writeRows(store: Ledger,doc: JSONObject,wanted: List<Collection>): Int {
        val db = store.db.openHelper.readableDatabase
        var remaining = MAX_FILE - 1024
        var rows = 0
        wanted.forEach { c ->
            val items = JSONArray()
            db.query("SELECT " + c.fields.joinToString() + " FROM " + c.table + " ORDER BY rowid").use { cursor ->
                while(cursor.moveToNext()) {
                    require(++rows<=MAX_ROWS) { "账本超过当前备份条数上限" }
                    val record=JSONObject()
                    c.fields.forEachIndexed { index,field ->
                        when(cursor.getType(index)) {
                            Cursor.FIELD_TYPE_NULL -> record.put(field,JSONObject.NULL)
                            Cursor.FIELD_TYPE_INTEGER -> record.put(field,cursor.getLong(index))
                            Cursor.FIELD_TYPE_STRING -> record.put(field,cursor.getString(index))
                            Cursor.FIELD_TYPE_BLOB -> {
                                val bytes=cursor.getBlob(index)
                                record.put("path","images/"+record.getString("id")+".jpg")
                                record.put("sha256",digest(bytes))
                                record.put("jpeg",Base64.encodeToString(bytes,Base64.NO_WRAP))
                            }
                            else -> error("账本字段类型异常")
                        }
                    }
                    remaining -= record.toString().toByteArray().size+1
                    require(remaining>=0) { "账本超过当前备份容量上限" }
                    items.put(record)
                }
            }
            doc.put(c.key,items)
        }
        return rows
    }

    internal fun checkCollections(module: BackupModule,doc: JSONObject,format: Int) {
        val required = when (module) {
            BackupModule.LEDGER -> when (format) {
                in 10..12 -> ledgerWithAccountDetails
                14 -> ledgerWithRemovedAccounts
                13 -> ledgerWithCategoryIcons
                9 -> portableLedger
                else -> collections
            }
            BackupModule.PLANS -> if (format >= 12) markedPlans else planCollections
            else -> error("此模块没有账务或计划集合")
        }
        require(doc.keys().asSequence().toSet() == required.map { it.key }.toSet()) { "备份模块字段与清单不符" }
    }

    internal fun modulesManifest(store: Ledger, selected: Set<BackupModule>, localPoint: Boolean): JSONObject {
        require(selected.isNotEmpty()) { "请选择至少一个备份模块" }
        val modules = JSONObject()
        var rows = 0
        val includeRemoved = BackupModule.LEDGER in selected && store.dao.hasRemovedAccounts()
        val includeIcons = BackupModule.LEDGER in selected && store.dao.categories().any { it.expenseIcon != null }
        if (BackupModule.LEDGER in selected) modules.put("ledger",JSONObject().also {
            rows += writeRows(store,it,when {
                includeRemoved -> ledgerWithRemovedAccounts
                includeIcons -> ledgerWithCategoryIcons
                else -> ledgerWithAccountDetails
            })
        })
        if (BackupModule.PLANS in selected) modules.put("plans",JSONObject().also { rows += writeRows(store,it,markedPlans) })
        if (BackupModule.ATTACHMENTS in selected) modules.put("attachments",JSONObject().also {
            rows += writeRows(store,it,listOf(imageCollection))
            val links = AttachmentLinks.capture(store)
            links.write(it)
            rows += links.count
        })
        if (BackupModule.SETTINGS in selected) modules.put("settings",BackupSettings.capture(store).document())
        require(rows <= MAX_ROWS) { "所选模块超过当前备份条数上限" }
        if (BackupModule.VAULT in selected) {
            val vault = local.youyu.xiaozhang.vault.VaultStore(store)
            if (vault.exists()) {
                val bytes = vault.snapshot().second
                val sealed = Base64.encodeToString(bytes,Base64.NO_WRAP)
                modules.put("vault",JSONObject().put("envelope",sealed))
            } else if (localPoint) modules.put("vault",JSONObject().put("absent",true))
        }
        require(modules.length() > 0) { "所选模块中没有可导出的密码库" }
        val format = when {
            includeRemoved -> CURRENT_FORMAT
            includeIcons -> 13
            modules.has("plans") -> 12
            modules.optJSONObject("settings")?.has("lightStyle") == true -> 11
            else -> 10
        }
        if (format >= 12) modules.optJSONObject("settings")?.let { if (!it.has("lightStyle")) it.put("lightStyle",LightStyle.Paper.name) }
        return JSONObject().put("format",format).put("createdAt",System.currentTimeMillis()).put("modules",modules).also {
            require(it.toString().toByteArray(Charsets.UTF_8).size <= MAX_FILE - 64) { "备份超出容量限制" }
        }
    }

    fun export(store: Ledger,selected: Set<BackupModule>): JSONObject = store.atomic { modulesManifest(store,selected,false) }
    fun open(doc: JSONObject) = BackupArchive.external(doc)
    fun openLocal(recovery: RecoveryCopy) = BackupArchive.localPoint(recovery)
    fun trial(context: Context,archive: BackupArchive,selected: Set<BackupModule>,credential: CharArray? = null,
              useRecovery: Boolean = false, target: Ledger? = null) =
        BackupTrial.verify(context,archive,selected,credential,useRecovery,target)
    fun confirmedRestore(store: Ledger,trial: BackupTrial,recovery: RecoveryCopy,clearLocalAbsence: Boolean = false,
                         currentCredential: CharArray? = null,useRecovery: Boolean = false): Boolean {
        require(recovery.store === store) { "本机还原点必须与接收数据一起提交" }
        return trial.commit(store,recovery,clearLocalAbsence,currentCredential,useRecovery)
    }

    private fun key(password: CharArray,salt: ByteArray): SecretKeySpec {
        require(password.size in 8..256) { "请输入 8 至 256 个字符的独立备份密码" }
        val spec=PBEKeySpec(password,salt,ROUNDS,256)
        return try {
            val material=SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
            try {SecretKeySpec(material,"AES")} finally {material.fill(0)}
        } finally {spec.clearPassword()}
    }
    fun encrypt(doc: JSONObject,password: CharArray): ByteArray {
        val salt=ByteArray(16).also(random::nextBytes)
        val iv=ByteArray(12).also(random::nextBytes)
        val header=magic+salt+iv
        val cipher=Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE,key(password,salt),GCMParameterSpec(128,iv))
        cipher.updateAAD(header)
        return (header+cipher.doFinal(doc.toString().toByteArray(Charsets.UTF_8))).also {require(it.size<=MAX_FILE){"备份超出容量限制"}}
    }
    fun decrypt(bytes: ByteArray,password: CharArray): JSONObject {
        val n=magic.size
        require(bytes.size in (n+44)..MAX_FILE && bytes.copyOfRange(0,n).contentEquals(magic)) { "无法识别备份文件" }
        val cipher=Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE,key(password,bytes.copyOfRange(n,n+16)),GCMParameterSpec(128,bytes.copyOfRange(n+16,n+28)))
        cipher.updateAAD(bytes,0,n+28)
        return JSONObject(String(cipher.doFinal(bytes,n+28,bytes.size-n-28),Charsets.UTF_8))
    }
    fun trial(context: Context,doc: JSONObject): String {
        val db=Room.inMemoryDatabaseBuilder(context.applicationContext,LedgerDb::class.java).build()
        return try {
            val test=Ledger(db)
            restore(test,doc)
            val view=test.view()
            val plans = if (replacesPlans(doc)) "；将替换本机计划，共 " + doc.getJSONArray("planRules").length() +
                " 条每日规则、" + doc.getJSONArray("planItems").length() + " 条日期计划" else "；旧备份保留本机计划和提醒记录"
            "共 " + view.books.size + " 个账本、" + view.accounts.size + " 个账户、" + view.entries.count {it.deletedAt==null} + " 笔有效账单、" + view.budgets.size + " 个预算期间、" + view.dues().size + " 个有效分期期次" + plans
        } finally {db.close()}
    }

    fun replacesPlans(doc: JSONObject) = doc.get("format") == 7

    fun confirmedRestore(store: Ledger,doc: JSONObject,savePrevious: (JSONObject) -> Unit) = store.atomic {
        savePrevious(manifest(store))
        restore(store,doc)
    }

    fun restore(store: Ledger,doc: JSONObject) = store.atomic {
        val format = legacyFormat(doc)
        restoreRows(store,doc,format,doc.takeIf { format == 7 })
    }

    internal fun legacyFormat(doc: JSONObject): Int {
        val format = doc.get("format")
        require(format is Int) { "备份版本无效" }
        require(format != 1 || (!doc.has("budgets") && !doc.has("categoryLimits"))) { "预算数据与备份版本不符" }
        require(format in 1..7 && doc.getString("module")=="ordinary-ledger") {"备份版本或模块不支持"}
        require(format>=6 || !doc.has("merchantRules")) { "商家规则与备份版本不符" }
        require(format>=5 || fileCollections.none {doc.has(it.key)}) {"导入记录与清单版本不符"}
        require(format>=4 || installmentCollections.none {doc.has(it.key)}) {"账期数据与清单版本不符"}
        val plansIncluded = replacesPlans(doc)
        require(plansIncluded || planCollections.none {doc.has(it.key)}) { "计划数据与备份版本不符" }
        return format
    }

    internal fun restoreRows(store: Ledger,ledgerDoc: JSONObject?,format: Int,planDoc: JSONObject?) {
        val plansIncluded = planDoc != null
        val incomingPlans = if (format >= 12) markedPlans else planCollections
        val db=store.db.openHelper.writableDatabase
        val confirmations = if (ledgerDoc != null) store.dao.reviews() else emptyList()
        if (ledgerDoc != null) db.execSQL("DELETE FROM impacts")
        if (plansIncluded) incomingPlans.asReversed().forEach {db.execSQL("DELETE FROM "+it.table)}
        val oldAttachmentOption = if (ledgerDoc != null && format >= 9) store.dao.profile()?.attachments ?: true else true
        val cleared = if (format >= 9) ledgerWithAccountDetails else collections + balanceChecks
        if (ledgerDoc != null) cleared.asReversed().forEach {db.execSQL("DELETE FROM "+it.table)}
        var total=0
        val ledgerRows = if (ledgerDoc == null) emptyList() else when(format) {
            1 -> legacyCollections; 2 -> budgetCollections; 3 -> moneyCollections
            4 -> formatFour; 5 -> formatFive; 9 -> portableLedger; in 10..12 -> ledgerWithAccountDetails
                14 -> ledgerWithRemovedAccounts
                13 -> ledgerWithCategoryIcons; else -> collections
        }
        val incoming = ledgerRows + if (plansIncluded) incomingPlans else emptyList()
        for(c in incoming) {
            val array=requireNotNull(if (c in incomingPlans) planDoc else ledgerDoc).getJSONArray(c.key)
            total+=array.length()
            require(total<=MAX_ROWS) {"备份记录过多"}
            val preserveSwitch = format >= 9 && c.table == "profile"
            val columns = if (preserveSwitch) c.fields+"attachments" else c.fields
            val sql="INSERT INTO "+c.table+" ("+columns.joinToString()+") VALUES ("+columns.joinToString { "?" }+")"
            for(i in 0 until array.length()) {
                val item=array.getJSONObject(i)
                if(format<3 && c.table=="revisions") require(!item.has("otherAccountId") && !item.has("originalId") && !item.has("feeCents")) { "交易字段与备份版本不符" }
                if (c in incomingPlans || format >= 9) require(item.keys().asSequence().toSet() == c.fields.toSet()) { "备份字段与清单不符" }
                val values=c.fields.map { field ->
                    val value=item.get(field)
                    when {
                        c in incomingPlans -> planValue(field,value)
                        value===JSONObject.NULL -> null
                        field=="expenseIcon" -> {
                            require(value is String && ExpenseIcon.entries.any { it.name == value } &&
                                item.getString("direction") == Direction.EXPENSE.name) { "支出分类图标无效" }
                            value
                        }
                        field=="jpeg" -> decodeImage(item)
                        field=="purged" || field=="archived" || field=="removed" -> {
                            require((value is Int || value is Long) && (value as Number).toLong() in 0..1) { "备份中的状态标记无效" }
                            value
                        }
                        field in listOf("effectiveAt","recordedAt","beforeCents","actualCents") -> {
                            require(value is Int || value is Long) { "余额校准数值格式无效" }
                            value
                        }
                        field in listOf("version","parentVersion","anchorCents","anchorAt","attachments","cents","occurredAt","deletedAt","modifiedAt","linkedCents","totalCents","feeCents","statementNumber","dueNumber","monthOffset","reminders","lead","number","principal","fee","lineNumber","createdAt","undoneAt","skipped","added","bound") ||
                            c.table=="profile" && field=="id" -> {
                            require(value is Int || value is Long) {"数值字段格式无效"}
                            if(field=="added" || field=="bound") require((value as Number).toLong() in 0..1) {"导入标记无效"}
                            if(field in listOf("lineNumber","skipped")) require((value as Number).toLong() in 0..Int.MAX_VALUE.toLong()) {"行号无效"}
                            if(field in listOf("number","statementNumber","dueNumber","monthOffset","lead","reminders")){
                                val n=(value as Number).toLong()
                                require(n in 0..120 && (field!="reminders" || n<=1)) {"账期整数字段超出范围"}
                            }
                            value
                        }
                        else -> {
                            require(value is String && value.length<=1000) {"文本字段格式无效"}
                            if(field=="day") require(runCatching { LocalDate.parse(value).year in 1900..9999 }.getOrDefault(false)) {"业务日期无效"}
                            if(field=="id" || field.endsWith("Id")) require(value.matches(Regex("[A-Za-z0-9_-]{1,80}"))) {"记录标识无效"}
                            value
                        }
                    }
                }
                val bindings = if (preserveSwitch) values+if (oldAttachmentOption) 1 else 0 else values
                db.execSQL(sql,bindings.toTypedArray())
            }
        }
        if (ledgerDoc != null) {
            validateLedger(store,db,format,confirmations)
            if (format >= 9) P8Trash.validate(store)
        }
        if (plansIncluded) {
            require(db.scalar("SELECT COUNT(*) FROM plan_items WHERE (state='DONE') != (completedAt IS NOT NULL)")==0L) { "计划完成状态与时间不一致" }
            require(db.scalar("SELECT COUNT(*) FROM plan_items i JOIN plan_rules r ON r.id=i.ruleId WHERE i.day<r.startDay")==0L &&
                db.scalar("SELECT COUNT(*) FROM plan_rules r WHERE NOT EXISTS (SELECT 1 FROM plan_items i WHERE i.ruleId=r.id AND i.day=r.startDay)")==0L) { "每日计划与开始日期不一致" }
            // Device-local counter stays outside archives, including the local restore point.
            db.execSQL("INSERT OR REPLACE INTO plan_store_generation(id,generation) VALUES(1,COALESCE((SELECT generation FROM plan_store_generation WHERE id=1),0)+1)")
        }
    }
    internal fun decodeImage(item: JSONObject): ByteArray {
        val encoded = item.get("jpeg")
        require(encoded is String && encoded.length<=Images.MAX_BYTES*4/3+8) { "图片超过限制" }
        val bytes = Base64.decode(encoded,Base64.NO_WRAP)
        require(item.getString("path")=="images/"+item.getString("id")+".jpg" && bytes.size<=Images.MAX_BYTES &&
            digest(bytes)==item.getString("sha256") && Images.valid(bytes)) { "图片校验失败" }
        return bytes
    }
    private fun validateLedger(store: Ledger,db: SupportSQLiteDatabase,format: Int,confirmations: List<LedgerDb.NoticeReview>) {
        require(db.scalar("SELECT COUNT(*) FROM profile WHERE id=1 AND attachments IN(0,1) AND length(nickname)<=40")==1L &&
            db.scalar("SELECT COUNT(*) FROM profile")==1L && db.scalar("SELECT COUNT(*) FROM books")>0) {"账本或资料缺失"}
        require(db.scalar("SELECT COUNT(*) FROM accounts WHERE anchorCents NOT BETWEEN 0 AND "+MAX_CENTS+
            " OR kind NOT IN ('零钱','现金','储蓄卡','其他','信用卡','白条','月付','其他信用') OR (tail<>'' AND tail NOT GLOB '[0-9][0-9][0-9][0-9]')")==0L) {"账户资料无效"}
        require(listOf("books","accounts","categories").all {db.scalar("SELECT COUNT(*) FROM "+it+" WHERE length(trim(name)) NOT BETWEEN 1 AND 64")==0L}) {"名称无效"}
        if (format >= 10) {
            require(store.dao.accounts().all { it.institution.length <= 64 && it.note.length <= 1000 }) { "账户机构或备注过长" }
            require(db.scalar("""SELECT COUNT(*) FROM balance_checks c JOIN accounts a ON a.id=c.accountId
                WHERE a.anchorCents IS NULL OR c.effectiveAt<a.anchorAt OR c.effectiveAt>c.recordedAt
                OR c.actualCents NOT BETWEEN -$MAX_CENTS AND $MAX_CENTS""")==0L) { "余额校准记录无效" }
            require(store.dao.categories().none { it.archived && it.id==pendingCategory(it.bookId,Direction.valueOf(it.direction)) }) { "待分类不能移除" }
        }
        require(db.scalar("SELECT COUNT(*) FROM categories WHERE direction NOT IN ('EXPENSE','INCOME')")==0L &&
            db.scalar("SELECT COUNT(*) FROM tickets WHERE NOT EXISTS (SELECT 1 FROM revisions r WHERE r.ticketId=tickets.id)")==0L) { "交易或分类无效" }
        require(db.scalar("""SELECT COUNT(*) FROM revisions r WHERE r.version NOT BETWEEN 1 AND 40000
            OR r.parentVersion<0 OR r.parentVersion>=r.version OR length(r.merchant)>128
            OR (r.version>1 AND NOT EXISTS(SELECT 1 FROM revisions p WHERE p.ticketId=r.ticketId AND p.version=r.version-1))""")==0L) { "交易版本链无效" }
        if(format<3) require(store.dao.accounts().none {it.isCredit} && store.dao.links().isEmpty()) { "旧清单包含不支持的账户或关联" }
        val revisions=store.dao.history()
        val purchaseIds=revisions.filter {it.direction==Direction.EXPENSE.name}.mapTo(hashSetOf()) {it.ticketId}
        for ((id, versions) in revisions.groupBy {it.ticketId}) {
            val role=store.dao.ticket(id).role
            require(format>=3 || role=="ordinary") { "旧格式包含新交易类型" }
            for(r in versions) {
                require(r.type.role==role && (r.originalId==null || r.originalId in purchaseIds)) { "交易类型或原支出关联无效" }
                validateMovement(r,store.dao,historical=true)
            }
        }
        val current = store.dao.current()
        if (format >= 14) {
            val available = store.dao.accounts().mapTo(hashSetOf()) { it.id }
            val purged = store.dao.purgedTickets().toSet()
            require(current.all { it.ticketId in purged ||
                ((it.accountId == null || it.accountId in available) && (it.otherAccountId == null || it.otherAccountId in available)) }) {
                "账单仍引用已删除账户"
            }
        }
        val active=current.filter {it.deletedAt==null}
        val refunds=active.filter {it.originalId!=null}.associateBy {it.ticketId}
        val allLinks=store.dao.links()
        val links=allLinks.filter {it.relation=="refund"}
        val sources=allLinks.filter {it.relation=="source"}
        require(allLinks.size==links.size+sources.size && (format>=5 || sources.isEmpty())) {"清单来源关联无效"}
        require(sources.all {it.relatedId==null && it.linkedCents==null && sourceKeyPattern.matches(it.evidenceKey.orEmpty())}) {"来源标识或关联无效"}
        if (format >= 6) {
            require(store.dao.books().any { it.id == store.dao.profile().defaultBookId }) { "默认账本无效" }
            require(store.dao.merchantRules().all { rule ->
                val category = store.dao.category(rule.categoryId)
                rule.merchant.isNotBlank() && rule.merchant.length <= 128 && rule.merchant == rule.merchant.trim() &&
                    category?.bookId == rule.bookId && category.direction == Direction.EXPENSE.name && !category.archived
            }) { "商家分类规则无效" }
        }
        if(format>=5) store.validateImportHistory(sources)
        require(links.size==refunds.size && links.all { link ->
            val r=refunds[link.ticketId]
            r!=null && link.id==r.ticketId && link.relation=="refund" && link.relatedId==r.originalId &&
                link.linkedCents==r.cents && link.evidenceKey==null
        }) { "退款关联与有效账单不一致" }
        validateBudgetSet(store.dao.budgetPeriods(), store.dao.categories())
        active.forEach { writeEffects(it,store.dao) }
        if(format>=4) store.validateInstallmentBackup(revisions)
        // Observations stay on this device. Retain only references present in the restored ledger.
        db.execSQL("UPDATE wechat_receipts SET state='DISMISSED',ticketId=NULL WHERE ticketId IS NOT NULL " +
            "AND (NOT EXISTS(SELECT 1 FROM tickets WHERE id=wechat_receipts.ticketId) OR " +
            "(businessKey IS NOT NULL AND NOT EXISTS(SELECT 1 FROM links WHERE evidenceKey=wechat_receipts.businessKey AND links.ticketId=wechat_receipts.ticketId)))")
        for (saved in confirmations) {
            saved.accountId = saved.accountId?.takeIf { store.dao.account(it) != null }
            val key = store.dao.receiptOwner(saved.observationId).businessKey
            saved.ticketId = saved.ticketId?.takeIf {
                store.dao.ticket(it) != null && (saved.manualMatch || key == null || !sourceKeyPattern.matches(key) || store.dao.byEvidence(key)?.ticketId == it || saved.stage=="REFUND" && store.dao.byEvidence(key.refundKey())?.ticketId==it)
            }
            if (saved.ticketId == null) {
                saved.manualMatch = false
                saved.decisionOriginalTicket = null
                saved.decisionNumberTicket = null
            }
            store.dao.saveReview(saved)
        }
        store.dao.sharedNumbers().forEach(store::syncNumber)
    }

}
