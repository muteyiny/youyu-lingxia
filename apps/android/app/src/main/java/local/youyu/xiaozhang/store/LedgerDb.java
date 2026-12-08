package local.youyu.xiaozhang.store;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.room.*;
import static local.youyu.xiaozhang.store.LedgerDb.*;

@Database(entities = {Book.class, Account.class, BalanceCheck.class, Category.class, Media.class, Profile.class,
        Ticket.class, Revision.class, Impact.class, Link.class, BudgetRow.class, LimitRow.class,
        Billing.class, Term.class, Allocation.class, SentReminder.class, ImportBatch.class, ImportItem.class, Observation.class, ObservationReceipt.class, NoticeReview.class, MerchantRule.class, BookingHint.class, NoticeWork.class, NoticeRepost.class, PlanDao.Rule.class, PlanDao.Item.class, PlanDao.ReminderReceipt.class, PlanDao.Generation.class, VaultRow.class, RecoveryRow.class, PortableSettingsRow.class, WechatReceipt.class, PlanDao.Mark.class}, version = 29, exportSchema = true)
public abstract class LedgerDb extends RoomDatabase {
    @Entity(tableName="local_recovery_point")
    public static class RecoveryRow {
        @PrimaryKey public int id;
        @NonNull public byte[] sealed = new byte[0];
    }

    /** Local, short-lived page observations. A source link on the ticket preserves numbered replay protection. */
    @Entity(tableName="wechat_receipts")
    public static class WechatReceipt {
        @PrimaryKey @NonNull public String id="";
        @NonNull public String state="PENDING";
        public String businessKey, ticketId;
        public long cents, seenAt;
        public Long receivedAt;
    }

    public abstract StoreDao ledger();
    public abstract PlanDao plans();

    @Entity(tableName="notice_reposts",foreignKeys=@ForeignKey(entity=NoticeWork.class,parentColumns="id",childColumns="workId",onDelete=ForeignKey.CASCADE),indices=@Index("workId"))
    public static class NoticeRepost {
        @PrimaryKey @NonNull public String id="";
        @NonNull public String workId="";
        public long posted;
    }

    @Entity(tableName="notice_work",indices={@Index("scope"),@Index("due"),@Index("replayKey")})
    public static class NoticeWork {
        @PrimaryKey @NonNull public String id="";
        @NonNull public String source="", stage="", state="";
        public String scope, payload, owner, replayKey;
        public long posted;
        public Long due;
        public int attempts;
    }

    @Entity(tableName="notice_reviews", primaryKeys={"observationId","stage"}, foreignKeys={
        @ForeignKey(entity=Observation.class,parentColumns="id",childColumns="observationId",onDelete=ForeignKey.CASCADE),
        @ForeignKey(entity=Account.class,parentColumns="id",childColumns="accountId",onDelete=ForeignKey.SET_NULL),
        @ForeignKey(entity=Ticket.class,parentColumns="id",childColumns="ticketId",onDelete=ForeignKey.SET_NULL)
    }, indices={@Index("ticketId"),@Index("accountId")})
    public static class NoticeReview {
        @NonNull public String observationId="", stage="";
        public String accountId, ticketId;
        public boolean manualMatch;
        public String decisionOriginalTicket, decisionNumberTicket;
        public Long historicalCents;
        public String historicalMerchant;
    }

    @Entity(tableName="booking_hints",foreignKeys=@ForeignKey(entity=Ticket.class,parentColumns="id",childColumns="ticketId",onDelete=ForeignKey.CASCADE))
    public static class BookingHint {
        @PrimaryKey @NonNull public String ticketId="";
    }

    @Entity(tableName="merchant_rules",primaryKeys={"bookId","merchant"},foreignKeys={
        @ForeignKey(entity=Book.class,parentColumns="id",childColumns="bookId"),
        @ForeignKey(entity=Category.class,parentColumns="id",childColumns="categoryId")
    }, indices=@Index("categoryId"))
    public static class MerchantRule {
        @NonNull public String bookId="", merchant="", categoryId="";
    }

    @Entity(tableName="observations", indices={@Index("slot"), @Index("lastPost"), @Index("lastSlot"), @Index({"sourcePackage","businessKey"})})
    public static class Observation {
        @PrimaryKey @NonNull public String id="";
        @NonNull public String source="", sourcePackage="", slot="", status="";
        public String businessKey, numberTail, merchant, fundingHint, channel;
        public String amountIssue, lastSlot, stage;
        @Ignore public String replayCurrencyIssue;
        @Ignore public boolean unverifiedLegacyAmount, needsCurrencyConfirmation;
        @Ignore public java.util.List<ObservationReceipt> currencyHistory = java.util.Collections.emptyList();
        @ColumnInfo(defaultValue = "0") public boolean conflictingEvidence;
        public Long cents;
        public long firstPost, lastPost, eventTime;
        public int revision;
        public boolean active;
    }
    @Entity(tableName="observation_receipts", foreignKeys=@ForeignKey(entity=Observation.class,
        parentColumns="id", childColumns="observationId", onDelete=ForeignKey.CASCADE), indices=@Index("observationId"))
    public static class ObservationReceipt {
        @PrimaryKey @NonNull public String digest="";
        @NonNull public String observationId="";
        public String readingStage;
        public Long readingCents, completedAt;
        @ColumnInfo(defaultValue="0") public boolean confirmedCny;
    }

    @Entity(tableName="import_batches", foreignKeys=@ForeignKey(entity=Book.class,parentColumns="id",childColumns="bookId"), indices=@Index("bookId"))
    public static class ImportBatch {
        @PrimaryKey @NonNull public String id="";
        @NonNull public String bookId="", source="", fileHash="";
        public long createdAt;
        public Long undoneAt;
        public int skipped;
    }
    @Entity(tableName="import_items", primaryKeys={"batchId","lineNumber"}, foreignKeys={
        @ForeignKey(entity=ImportBatch.class,parentColumns="id",childColumns="batchId"),
        @ForeignKey(entity=Ticket.class,parentColumns="id",childColumns="ticketId")
    }, indices=@Index("ticketId"))
    public static class ImportItem {
        @NonNull public String batchId="", ticketId="", evidenceKey="", channel="";
        public int lineNumber;
        public boolean added, bound;
    }
    @Entity(tableName="credit_rules",foreignKeys=@ForeignKey(entity=Account.class,parentColumns="id",childColumns="accountId"))
    public static class Billing {
        @PrimaryKey @NonNull public String accountId="";
        public int statementNumber, dueNumber, monthOffset;
        public boolean reminders;
        @NonNull public String leadDays="3,1,0";
        @NonNull public String localTime="09:00";
    }
    @Entity(tableName="installment_terms",primaryKeys={"ticketId","version","number"},
        foreignKeys=@ForeignKey(entity=Revision.class,parentColumns={"ticketId","version"},childColumns={"ticketId","version"}))
    public static class Term {
        @NonNull public String ticketId="";
        public int version, number;
        @NonNull public String statementDate="", dueDate="";
        public long principal, fee;
    }
    @Entity(tableName="term_allocations",primaryKeys={"ticketId","version","purchaseId","number"},foreignKeys={
        @ForeignKey(entity=Revision.class,parentColumns={"ticketId","version"},childColumns={"ticketId","version"}),
        @ForeignKey(entity=Ticket.class,parentColumns="id",childColumns="purchaseId")},indices=@Index("purchaseId"))
    public static class Allocation {
        @NonNull public String ticketId="", purchaseId="";
        public int version, number;
        public long principal, fee;
    }
    @Entity(tableName="sent_reminders",primaryKeys={"accountId","cycle","lead"},
        foreignKeys=@ForeignKey(entity=Account.class,parentColumns="id",childColumns="accountId"))
    public static class SentReminder {
        @NonNull public String accountId="", cycle="";
        public int lead;
    }

    public static class Named {
        @PrimaryKey @NonNull public String id = "";
        @NonNull public String name = "";
    }
    @Entity(tableName="books") public static class Book extends Named {}
    @Entity(tableName="budgets", foreignKeys=@ForeignKey(entity=Book.class,parentColumns="id",childColumns="bookId"),
            indices=@Index(value={"bookId","startDay"}, unique=true))
    public static class BudgetRow {
        @PrimaryKey @NonNull public String id = "";
        @NonNull public String bookId = "";
        @NonNull public String cycle = "";
        @NonNull public String startDay = "";
        @NonNull public String endDay = "";
        public long totalCents;
    }
    @Entity(tableName="budget_limits", primaryKeys={"budgetId","categoryId"}, foreignKeys={
        @ForeignKey(entity=BudgetRow.class,parentColumns="id",childColumns="budgetId"),
        @ForeignKey(entity=Category.class,parentColumns="id",childColumns="categoryId")
    }, indices=@Index("categoryId"))
    public static class LimitRow {
        @NonNull public String budgetId = "";
        @NonNull public String categoryId = "";
        public long cents;
    }
    @Entity(tableName="accounts") public static class Account extends Named {
        @ColumnInfo(defaultValue="0") public boolean removed;
        @NonNull public String kind = "";
        @NonNull public String tail = "";
        @NonNull @ColumnInfo(defaultValue="''") public String institution = "";
        @NonNull @ColumnInfo(defaultValue="''") public String note = "";
        public Long anchorCents;
        public long anchorAt;
    }
    @Entity(tableName="balance_checks",
        foreignKeys=@ForeignKey(entity=Account.class,parentColumns="id",childColumns="accountId"),
        indices=@Index(value={"accountId","effectiveAt","recordedAt"},unique=true))
    public static class BalanceCheck {
        @PrimaryKey @NonNull public String id = "";
        @NonNull public String accountId = "";
        @NonNull public String day = "";
        public long effectiveAt;
        public long recordedAt;
        public long beforeCents;
        public long actualCents;
    }
    @Entity(tableName="categories", foreignKeys=@ForeignKey(entity=Book.class,parentColumns="id",childColumns="bookId"),
            indices=@Index("bookId"))
    public static class Category extends Named {
        @Nullable public ExpenseIcon expenseIcon;
        @NonNull public String bookId = "";
        @NonNull public String direction = "";
        @ColumnInfo(defaultValue="0") public boolean archived;
    }
    @Entity(tableName="media") public static class Media {
        @PrimaryKey @NonNull public String id = "";
        @NonNull public byte[] jpeg = new byte[0];
    }
    @Entity(tableName="profile", foreignKeys=@ForeignKey(entity=Media.class,parentColumns="id",childColumns="avatarId"),indices=@Index("avatarId"))
    public static class Profile {
        @PrimaryKey public int id = 1;
        @NonNull public String nickname = "";
        public String avatarId;
        @ColumnInfo(defaultValue="'daily'") @NonNull public String defaultBookId="daily";
        public boolean attachments = true;
    }
    @Entity(tableName="tickets") public static class Ticket {
        @PrimaryKey @NonNull public String id = "";
        @ColumnInfo(defaultValue="'ordinary'") @NonNull public String role = "ordinary";
        @ColumnInfo(defaultValue="0") public boolean purged;
    }
    @Entity(tableName="links",foreignKeys={
        @ForeignKey(entity=Ticket.class,parentColumns="id",childColumns="ticketId"),
        @ForeignKey(entity=Ticket.class,parentColumns="id",childColumns="relatedId")
    },indices={@Index("ticketId"),@Index("relatedId"),@Index(value="evidenceKey",unique=true)})
    public static class Link {
        @PrimaryKey @NonNull public String id = "";
        @NonNull public String ticketId = "";
        @NonNull public String relation = "";
        public String relatedId;
        public String evidenceKey;
        public Long linkedCents;
    }
    @Entity(tableName="revisions", primaryKeys={"ticketId","version"},foreignKeys={
        @ForeignKey(entity=Ticket.class,parentColumns="id",childColumns="ticketId"),
        @ForeignKey(entity=Book.class,parentColumns="id",childColumns="bookId"),
        @ForeignKey(entity=Category.class,parentColumns="id",childColumns="categoryId"),
        @ForeignKey(entity=Account.class,parentColumns="id",childColumns="accountId"),
        @ForeignKey(entity=Media.class,parentColumns="id",childColumns="mediaId"),
        @ForeignKey(entity=Account.class,parentColumns="id",childColumns="otherAccountId"),
        @ForeignKey(entity=Ticket.class,parentColumns="id",childColumns="originalId")
    }, indices={@Index("bookId"),@Index("categoryId"),@Index("accountId"),@Index("mediaId"),@Index("otherAccountId"),@Index("originalId")})
    public static class Revision {
        @NonNull public String ticketId = "";
        public int version;
        public int parentVersion;
        @NonNull public String bookId = "";
        @NonNull public String direction = "";
        public String categoryId;
        public String originalId;
        public String otherAccountId;
        @ColumnInfo(defaultValue="0") public long feeCents;
        public String accountId;
        public long cents;
        public long occurredAt;
        @NonNull public String day = "";
        @NonNull public String merchant = "";
        @NonNull public String memo = "";
        public String mediaId;
        public Long deletedAt;
        public long modifiedAt;
    }
    @Entity(tableName="impacts",primaryKeys={"ticketId","accountId"},foreignKeys={
        @ForeignKey(entity=Ticket.class,parentColumns="id",childColumns="ticketId"),
        @ForeignKey(entity=Account.class,parentColumns="id",childColumns="accountId")
    },indices=@Index("accountId"))
    public static class Impact {
        @NonNull public String ticketId = "";
        @NonNull public String accountId = "";
        public long delta;
        public long occurredAt;
    }
}
