package local.youyu.xiaozhang.store;

import androidx.room.*;
import java.util.List;
import static local.youyu.xiaozhang.store.LedgerDb.*;

@Dao public interface StoreDao {
    @Query("SELECT * FROM wechat_receipts WHERE id=:id") WechatReceipt wechatReceipt(String id);
    @Query("SELECT * FROM wechat_receipts WHERE seenAt>=:since ORDER BY seenAt DESC, id LIMIT :limit")
    List<WechatReceipt> recentWechatReceipts(long since,int limit);
    @Query("SELECT * FROM wechat_receipts WHERE seenAt>=:since ORDER BY seenAt DESC, id") List<WechatReceipt> retainedWechatReceipts(long since);
    @Insert void insertWechatReceipt(WechatReceipt receipt);
    @Update void updateWechatReceipt(WechatReceipt receipt);
    @Query("DELETE FROM wechat_receipts WHERE seenAt<:before") void expireWechatReceipts(long before);
    @Query("SELECT EXISTS(SELECT 1 FROM wechat_receipts WHERE id!=:id AND businessKey IS NULL AND cents=:amount AND state='PENDING' AND (receivedAt IS NULL OR receivedAt=:at))")
    boolean hasUnnumberedReceipt(String id,long amount,long at);
    @Query("SELECT * FROM balance_checks ORDER BY effectiveAt, recordedAt, id") List<BalanceCheck> balanceChecks();
    @Insert void insertBalanceCheck(BalanceCheck row);
    @Query("SELECT * FROM observations WHERE (lastSlot IS NULL AND slot=:slot) OR lastSlot=:slot ORDER BY lastPost DESC,rowid DESC LIMIT 1") Observation latestNotice(String slot);
    @Query("SELECT * FROM observations WHERE sourcePackage=:pkg AND businessKey=:key ORDER BY lastPost DESC,rowid DESC") List<Observation> noticesByBusiness(String pkg,String key);
    @Query("UPDATE observations SET conflictingEvidence=1,revision=revision+1 WHERE sourcePackage=:pkg AND businessKey=:key AND stage IS NOT NULL AND conflictingEvidence=0") void flagConflictingNotices(String pkg,String key);
    @Query("SELECT r.* FROM observation_receipts r JOIN observations o ON o.id=r.observationId " +
           "WHERE o.sourcePackage=:pkg AND (r.digest=:staged OR (r.digest=:unstaged AND o.stage IS NULL)) " +
           "ORDER BY (r.digest=:staged) DESC LIMIT 1")
    ObservationReceipt previousReceipt(String pkg,String staged,String unstaged);
    @Query("SELECT * FROM observation_receipts WHERE digest BETWEEN :prefix AND (:prefix || 'g')") ObservationReceipt inputReceipt(String prefix);
    @Query("SELECT EXISTS(SELECT 1 FROM observation_receipts WHERE observationId=:owner AND digest!=:key)")
    boolean hasOtherReceipt(String owner,String key);
    @Query("SELECT * FROM observation_receipts WHERE observationId IN " +
           "(SELECT id FROM observations WHERE sourcePackage=:pkg AND businessKey IS :business AND (:business IS NOT NULL OR slot=:slot OR lastSlot=:slot)) " +
           "AND (digest LIKE '%:' || :hash OR digest LIKE '%:' || :hash || '!%') LIMIT 1")
    ObservationReceipt boundPreviousReceipt(String pkg,String business,String slot,String hash);
    @Query("SELECT * FROM observation_receipts WHERE observationId=:owner AND digest LIKE '%:?' || :hash LIMIT 2")
    List<ObservationReceipt> confirmedCandidates(String owner,String hash);
    @Query("SELECT * FROM observation_receipts WHERE observationId IN (:owners) AND instr(digest,'!')>0 ORDER BY digest")
    List<ObservationReceipt> currencyNotes(List<String> owners);
    @Query("UPDATE observation_receipts SET readingStage=:stage, readingCents=:cents WHERE digest=:key")
    void recordReading(String key,String stage,Long cents);
    @Query("SELECT EXISTS(SELECT 1 FROM observation_receipts WHERE observationId=:owner AND instr(digest,'!')=0 AND readingStage=:stage AND readingCents=:cents)")
    boolean hasConfirmedReading(String owner,String stage,long cents);
    @Query("UPDATE observation_receipts SET confirmedCny=:cny,completedAt=:at WHERE observationId=:owner AND digest BETWEEN :prefix AND (:prefix || 'g') AND instr(digest,'!')=0")
    void recordBookingEvidence(String owner,String prefix,boolean cny,Long at);
    @Query("SELECT id FROM observations o WHERE id IN (:owners) AND cents IS NOT NULL " +
           "AND EXISTS(SELECT 1 FROM observation_receipts r WHERE r.observationId=o.id AND r.readingStage=o.stage AND r.completedAt IS NOT NULL) " +
           "AND NOT EXISTS(SELECT 1 FROM observation_receipts r WHERE r.observationId=o.id AND r.readingStage=o.stage AND r.readingCents=o.cents AND r.confirmedCny=1 AND instr(r.digest,'!')=0)")
    List<String> pendingCurrencies(List<String> owners);
    @Query("SELECT MIN(completedAt) FROM observation_receipts WHERE observationId=:owner AND readingStage='PAYMENT' " +
           "AND readingCents=:amount AND confirmedCny=1 AND instr(digest,'!')=0")
    Long confirmedPaymentAt(String owner,long amount);
    @Query("SELECT o.* FROM observations o JOIN notice_reviews p ON p.observationId=o.id AND p.stage='PAYMENT' " +
           "JOIN notice_reviews r ON r.observationId=o.id AND r.stage='REFUND' WHERE o.stage='REFUND' AND o.lastPost>=:since " +
           "AND p.historicalCents IS NOT NULL AND p.ticketId IS NULL AND r.ticketId GLOB 'auto-*' AND NOT o.conflictingEvidence " +
           "AND NOT EXISTS(SELECT 1 FROM links l WHERE l.evidenceKey=o.businessKey)")
    List<Observation> missingEarlierPayments(long since);
    @Query("SELECT EXISTS(SELECT 1 FROM revisions WHERE ticketId=:ticket AND originalId IS NOT NULL)")
    boolean hadRefundOriginal(String ticket);
    @Query("SELECT MIN(completedAt) FROM observation_receipts WHERE observationId=:owner AND readingStage=:stage AND instr(digest,'!')=0")
    Long completedAt(String owner,String stage);
    @Query("SELECT EXISTS(SELECT 1 FROM observation_receipts WHERE observationId=:owner AND readingStage=:stage AND readingCents=:amount AND confirmedCny=1 AND instr(digest,'!')=0)")
    boolean hasCny(String owner,String stage,long amount);
    @Query("DELETE FROM observation_receipts WHERE digest=:key") void removeReceipt(String key);
    @Query("UPDATE observation_receipts SET digest=:bound WHERE digest=:original") int bindNoticeInput(String original,String bound);
    @Query("SELECT * FROM observations ORDER BY lastPost DESC,rowid DESC LIMIT :limit") List<Observation> observations(int limit);
    @Query("SELECT * FROM observations WHERE id=:id") Observation receiptOwner(String id);
    @Query("SELECT * FROM observations WHERE lastPost>=:since ORDER BY lastPost DESC,rowid DESC") List<Observation> retainedNotices(long since);
    @Insert void insertNotice(Observation row);
    @Query("SELECT * FROM notice_reviews") List<NoticeReview> reviews();
    @Query("SELECT * FROM notice_reviews WHERE observationId=:id AND historicalCents IS NOT NULL") List<NoticeReview> historicalReviews(String id);
    @Query("SELECT EXISTS(SELECT 1 FROM observation_receipts WHERE observationId=:id AND " +
        "((readingStage=:stage AND (instr(digest,'!')>0 OR readingCents!=:cents)) OR (readingStage IS NULL AND instr(digest,'!')>0)))")
    boolean disputedReading(String id,String stage,long cents);
    @Query("SELECT * FROM notice_reviews WHERE observationId=:id AND stage=:stage") NoticeReview review(String id,String stage);
    @Upsert void saveReview(NoticeReview row);
    @Query("SELECT * FROM observations WHERE businessKey=:key") List<Observation> observationsForKey(String key);
    @Query("SELECT DISTINCT o.businessKey FROM observations o JOIN links l ON l.evidenceKey=o.businessKey WHERE l.relation='source'") List<String> sharedNumbers();
    @Update void updateNotice(Observation row);
    @Insert void rememberNotice(ObservationReceipt row);
    @Query("UPDATE observations SET active=0 WHERE ((lastSlot IS NULL AND slot=:slot) OR lastSlot=:slot) AND active=1 AND lastPost<=:posted") void closeNotices(String slot,long posted);
    @Query("DELETE FROM observations WHERE lastPost<:cutoff AND NOT EXISTS (SELECT 1 FROM notice_reviews r WHERE r.observationId=observations.id AND r.manualMatch=1 AND r.ticketId IS NOT NULL)") void expireNotices(long cutoff);
    @Query("SELECT * FROM observations WHERE source!='SAMPLE' AND lastPost>=:cutoff ORDER BY lastPost DESC,rowid DESC LIMIT :limit")
    List<Observation> businessObservations(long cutoff,int limit);
    @Query("SELECT * FROM observations WHERE source='SAMPLE' AND lastPost>=:cutoff ORDER BY lastPost DESC,rowid DESC")
    List<Observation> diagnosticObservations(long cutoff);
    @Query("SELECT * FROM observations WHERE lastPost>=:cutoff ORDER BY lastPost DESC,rowid DESC LIMIT :limit") List<Observation> recentNotices(long cutoff,int limit);
    @Insert void addWork(NoticeWork work);
    @Insert void addRepost(NoticeRepost repost);
    @Query("SELECT workId FROM notice_reposts WHERE id=:id") String repostOwner(String id);
    @Query("SELECT posted FROM notice_reposts WHERE workId=:workId ORDER BY posted") List<Long> repostTimes(String workId);
    @Query("SELECT * FROM notice_work WHERE replayKey=:key AND (due IS NOT NULL OR state IN ('BOOKED','REVIEW')) LIMIT 1") NoticeWork equivalentWork(String key);
    @Update void updateWork(NoticeWork work);
    @Query("SELECT * FROM notice_work WHERE id=:id") NoticeWork work(String id);
    @Query("SELECT * FROM notice_work WHERE scope=:scope AND state IN ('CANCELLED','REVOKED','EXHAUSTED','STOPPED') ORDER BY posted DESC LIMIT 1") NoticeWork blockedScope(String scope);
    @Query("SELECT * FROM notice_work WHERE due IS NOT NULL ORDER BY due,rowid LIMIT 1") NoticeWork nextWork();
    @Query("SELECT * FROM notice_work WHERE source!='SAMPLE' AND posted>=:cutoff ORDER BY posted DESC,rowid DESC LIMIT :limit")
    List<NoticeWork> businessWork(long cutoff,int limit);
    @Query("SELECT * FROM notice_work WHERE posted>=:cutoff ORDER BY posted DESC,rowid DESC LIMIT :limit") List<NoticeWork> recentWork(long cutoff,int limit);
    @Query("UPDATE notice_work SET state=:state,due=NULL,payload=NULL WHERE due IS NOT NULL AND (:source IS NULL OR source=:source) AND (:id IS NULL OR id=:id)") int stopWork(String state,String source,String id);
    @Query("DELETE FROM notice_work WHERE posted<:cutoff") void expireWork(long cutoff);

    @Query("DELETE FROM links WHERE ticketId=:ticket AND evidenceKey=:key AND relation='source'") void detachSource(String ticket,String key);
    @Insert void insertBatch(ImportBatch batch);
    @Update void updateBatch(ImportBatch batch);
    @Insert void insertItem(ImportItem row);
    @Query("SELECT * FROM import_batches ORDER BY createdAt DESC,rowid DESC") List<ImportBatch> batches();
    @Query("SELECT * FROM import_items ORDER BY batchId,lineNumber") List<ImportItem> importItems();
    @Query("SELECT EXISTS(SELECT 1 FROM links WHERE ticketId=:id AND relation='source')") boolean hasSource(String id);
    @Query("SELECT EXISTS(SELECT 1 FROM links WHERE ticketId=:ticket AND relation='source' AND evidenceKey GLOB :pattern)")
    boolean hasSourceNumber(String ticket,String pattern);
    @Query("SELECT * FROM links WHERE evidenceKey=:key") Link byEvidence(String key);
    @Query("SELECT * FROM credit_rules") List<Billing> billing();
    @Insert(onConflict=OnConflictStrategy.REPLACE) void saveBilling(Billing row);
    @Insert void addTerms(List<Term> rows);
    @Insert void addAllocations(List<Allocation> rows);
    @Query("SELECT * FROM installment_terms WHERE ticketId=:id AND version=:v ORDER BY number") List<Term> terms(String id,int v);
    @Query("SELECT * FROM term_allocations WHERE ticketId=:id AND version=:v ORDER BY purchaseId,number") List<Allocation> allocations(String id,int v);
    @Query("SELECT * FROM installment_terms WHERE (ticketId,version) IN (SELECT ticketId,MAX(version) FROM revisions GROUP BY ticketId)") List<Term> latestTerms();
    @Query("SELECT * FROM term_allocations WHERE (ticketId,version) IN (SELECT ticketId,MAX(version) FROM revisions GROUP BY ticketId)") List<Allocation> latestAllocations();
    @Query("SELECT * FROM installment_terms") List<Term> allTerms();
    @Query("SELECT * FROM term_allocations") List<Allocation> allAllocations();
    @Query("SELECT * FROM sent_reminders") List<SentReminder> sentReminders();
    @Insert(onConflict=OnConflictStrategy.IGNORE) long markSent(SentReminder row);
    @Query("SELECT * FROM budgets ORDER BY bookId,startDay") List<BudgetRow> budgets();
    @Query("SELECT * FROM budget_limits ORDER BY budgetId,categoryId") List<LimitRow> limits();
    @Insert void insertBudget(BudgetRow row);
    @Update void updateBudget(BudgetRow row);
    @Insert void insertLimit(LimitRow row);
    @Query("DELETE FROM budget_limits WHERE budgetId=:id") void clearLimits(String id);
    @Insert void insertHint(BookingHint hint);
    @Query("SELECT ticketId FROM booking_hints ORDER BY rowid DESC LIMIT 1") String bookingHint();
    @Query("DELETE FROM booking_hints WHERE ticketId=:ticket") void dismissHint(String ticket);
    @Query("SELECT * FROM merchant_rules") List<MerchantRule> merchantRules();
    @Upsert void saveMerchantRule(MerchantRule rule);
    @Query("DELETE FROM merchant_rules WHERE categoryId=:id") void removeMerchantRulesForCategory(String id);
    @Insert void insertBook(Book row);
    @Insert void insertCategory(Category row);
    @Insert void insertAccount(Account row);
    @Update void updateAccount(Account row);
    @Update void updateCategory(Category row);
    @Query("SELECT * FROM tickets WHERE id=:id") Ticket ticket(String id);
    @Query("SELECT id FROM tickets WHERE purged=1") List<String> purgedTickets();
    @Query("SELECT * FROM revisions ORDER BY ticketId,version") List<Revision> history();
    @Query("SELECT * FROM links") List<Link> links();
    @Query("SELECT COALESCE(SUM(r.cents),0) FROM revisions r WHERE r.originalId=:original AND r.ticketId!=:editing AND r.deletedAt IS NULL AND r.version=(SELECT MAX(v.version) FROM revisions v WHERE v.ticketId=r.ticketId)") long otherRefundCents(String original, String editing);
    @Query("DELETE FROM links WHERE ticketId=:id AND relation='refund'") void clearRefundLink(String id);
    @Insert void insertLink(Link row);
    @Insert void insertTicket(Ticket row);
    @Insert void insertRevision(Revision row);
    @Insert void insertImpact(Impact row);
    @Insert void insertMedia(Media row);
    @Insert void insertProfile(Profile row);
    @Update void updateProfile(Profile row);
    @Query("DELETE FROM impacts WHERE ticketId=:id") void removeImpact(String id);
    @Query("SELECT * FROM books ORDER BY rowid") List<Book> books();
    @Query("SELECT * FROM accounts WHERE removed=0 ORDER BY rowid") List<Account> accounts();
    @Query("SELECT * FROM categories WHERE bookId=:book AND direction='EXPENSE' AND name=:label ORDER BY rowid")
    List<Category> expenseCategoriesNamed(String book, String label);
    @Query("SELECT * FROM categories ORDER BY rowid") List<Category> categories();
    @Query("SELECT * FROM categories WHERE id=:id") Category category(String id);
    @Query("SELECT * FROM accounts WHERE id=:id AND removed=0") Account account(String id);
    @Query("SELECT * FROM accounts WHERE id=:id") Account historicalAccount(String id);
    @Query("SELECT EXISTS(SELECT 1 FROM accounts WHERE removed=1)") boolean hasRemovedAccounts();
    @Query("SELECT * FROM profile WHERE id=1") Profile profile();
    @Query("SELECT * FROM media WHERE id=:id") Media media(String id);
    @Query("SELECT * FROM revisions WHERE ticketId=:id ORDER BY version DESC LIMIT 1") Revision latest(String id);
    @Query("SELECT * FROM revisions WHERE ticketId=:id AND version=:v") Revision revision(String id, int v);
    @Query("SELECT r.* FROM revisions r WHERE NOT EXISTS (SELECT 1 FROM revisions s WHERE s.ticketId=r.ticketId AND s.version>r.version) ORDER BY r.occurredAt DESC,r.ticketId") List<Revision> current();
    @Query("SELECT * FROM impacts") List<Impact> impacts();
}
