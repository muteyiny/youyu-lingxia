package local.youyu.xiaozhang.store;

import androidx.annotation.NonNull;
import androidx.room.*;
import java.util.List;

@Dao
public interface PlanDao {
    enum MarkIcon { Cake, Gift, Card, Coin, Plane, Health, Star }

    @Entity(tableName="calendar_marks")
    class Mark {
        @PrimaryKey public long day;
        @NonNull public String title="";
        @NonNull public MarkIcon icon=MarkIcon.Gift;
    }
    @Query("SELECT * FROM calendar_marks ORDER BY day") List<Mark> marks();
    @Insert(onConflict=OnConflictStrategy.REPLACE) void saveMark(Mark mark);
    @Query("DELETE FROM calendar_marks WHERE day=:day") void deleteMark(long day);

    enum State { PENDING, DONE, CANCELLED }

    @Entity(tableName="plan_rules")
    class Rule {
        @PrimaryKey(autoGenerate=true) public long id;
        public long startDay;
        @NonNull public String title="";
        public Integer reminderMinute;
        public boolean active=true;
    }

    @Entity(tableName="plan_items", foreignKeys=@ForeignKey(entity=Rule.class,parentColumns="id",childColumns="ruleId"),
            indices={@Index(value={"ruleId","day"},unique=true),@Index("day")})
    class Item {
        @PrimaryKey(autoGenerate=true) public long id;
        public Long ruleId;
        public long day;
        @NonNull public String title="";
        public Integer reminderMinute;
        @NonNull public State state=State.PENDING;
        public Long completedAt, deletedAt;
        @ColumnInfo(defaultValue="0") public long revision;
    }

    @Entity(tableName="plan_reminder_receipts",primaryKeys={"itemId","minute"},
            foreignKeys=@ForeignKey(entity=Item.class,parentColumns="id",childColumns="itemId",onDelete=ForeignKey.CASCADE))
    class ReminderReceipt {
        public long itemId;
        public int minute;
    }
    @Entity(tableName="plan_store_generation")
    class Generation {
        @PrimaryKey public int id;
        public long generation;
    }
    @Query("SELECT COALESCE((SELECT generation FROM plan_store_generation WHERE id=1),0)")
    long generation();

    class WidgetItem extends Item {
        public long generation;
    }
    @Query("SELECT i.*, COALESCE((SELECT generation FROM plan_store_generation WHERE id=1),0) AS generation " +
           "FROM plan_items i WHERE deletedAt IS NULL AND state='PENDING' AND day<=:today ORDER BY day,id")
    List<WidgetItem> widgetItems(long today);

    class Reminder {
        public long id, day;
        public int minute;
        public boolean delivered;
        @NonNull public String title="";
    }
    @Query("SELECT i.id,i.day,i.reminderMinute AS minute,i.title," +
           "EXISTS(SELECT 1 FROM plan_reminder_receipts s WHERE s.itemId=i.id AND s.minute=i.reminderMinute) AS delivered " +
           "FROM plan_items i LEFT JOIN plan_rules r ON i.ruleId=r.id " +
           "WHERE i.day>=:today AND i.reminderMinute IS NOT NULL AND i.state='PENDING' AND i.deletedAt IS NULL " +
           "AND (i.ruleId IS NULL OR r.active=1) ORDER BY i.day,i.reminderMinute,i.id")
    List<Reminder> reminders(long today);
    @Query("SELECT MIN(startDay) FROM plan_rules WHERE active=1 AND reminderMinute IS NOT NULL")
    Long firstTimedRuleDay();
    @Insert(onConflict=OnConflictStrategy.IGNORE) long claimReminder(ReminderReceipt row);

    @Insert long addRule(Rule rule);
    @Insert long addItem(Item item);

    @Query("INSERT INTO plan_items (ruleId,day,title,reminderMinute,state) " +
           "SELECT r.id,:day,r.title,r.reminderMinute,'PENDING' FROM plan_rules r WHERE active=1 AND startDay<=:day " +
           "AND NOT EXISTS (SELECT 1 FROM plan_items i WHERE i.ruleId=r.id AND i.day=:day)")
    void ensureDay(long day);

    @Query("SELECT * FROM plan_items WHERE day=:day AND deletedAt IS NULL AND state!='CANCELLED' ORDER BY id")
    List<Item> onDay(long day);
    // Mirror onDay plus the rows ensureDay would add, without materializing dates during a browse.
    @Query("WITH RECURSIVE days(d) AS (SELECT :first UNION ALL SELECT d+1 FROM days WHERE d<:last) " +
           "SELECT d FROM days WHERE EXISTS (SELECT 1 FROM plan_items i WHERE i.day=d " +
           "AND i.deletedAt IS NULL AND i.state!='CANCELLED') OR EXISTS (SELECT 1 FROM plan_rules r " +
           "WHERE r.active=1 AND r.startDay<=d AND NOT EXISTS " +
           "(SELECT 1 FROM plan_items i WHERE i.ruleId=r.id AND i.day=d)) ORDER BY d")
    List<Long> markedDays(long first,long last);
    @Query("SELECT * FROM plan_items WHERE deletedAt IS NULL AND ((day<:today AND state='PENDING') OR (day=:today AND state!='CANCELLED')) ORDER BY day,id")
    List<Item> agenda(long today);

    class Gap {
        public long ruleId, firstDay, lastDay;
        @NonNull public String title="";
        public Integer reminderMinute;
    }
    @Query("SELECT r.id AS ruleId,r.title,r.reminderMinute,i.day+1 AS firstDay," +
           "COALESCE((SELECT MIN(n.day)-1 FROM plan_items n WHERE n.ruleId=r.id AND n.day>i.day AND n.day<=:today),:today) AS lastDay " +
           "FROM plan_rules r JOIN plan_items i ON i.ruleId=r.id WHERE r.active=1 AND i.day<:today " +
           "AND NOT EXISTS (SELECT 1 FROM plan_items n WHERE n.ruleId=r.id AND n.day=i.day+1) ORDER BY r.id,i.day")
    List<Gap> gaps(long today);
    @Query("SELECT * FROM plan_rules WHERE id=:id AND active=1")
    Rule activeRule(long id);
    @Query("UPDATE plan_items SET title=:title,reminderMinute=:minute,revision=revision+1 WHERE id=:id AND state!='CANCELLED' AND deletedAt IS NULL")
    int editItem(long id,String title,Integer minute);
    @Query("UPDATE plan_rules SET title=:title,reminderMinute=:minute WHERE id=:id AND active=1")
    int editRule(long id,String title,Integer minute);
    @Query("UPDATE plan_items SET title=:title,reminderMinute=:minute,revision=revision+1 WHERE ruleId=:id AND day>=:today AND state='PENDING' AND deletedAt IS NULL")
    void editPending(long id,long today,String title,Integer minute);
    @Query("UPDATE plan_items SET state=:state, completedAt=:completedAt,revision=revision+1 WHERE id=:id AND state=:expected AND deletedAt IS NULL")
    int transition(long id, State expected, State state, Long completedAt);
    @Query("UPDATE plan_items SET state='DONE',completedAt=:completedAt,revision=revision+1 " +
           "WHERE id=:id AND day=:day AND day<=:today AND revision=:revision AND state='PENDING' AND deletedAt IS NULL " +
           "AND :generation=COALESCE((SELECT generation FROM plan_store_generation WHERE id=1),0)")
    int completeFromWidget(long id,long day,long revision,long generation,long today,long completedAt);

    @Query("UPDATE plan_items SET deletedAt=:at,revision=revision+1 WHERE id=:id AND state!='CANCELLED' AND deletedAt IS NULL")
    int recycle(long id,long at);
    @Query("SELECT i.*,COALESCE((SELECT generation FROM plan_store_generation WHERE id=1),0) AS generation " +
           "FROM plan_items i WHERE i.deletedAt IS NOT NULL ORDER BY i.deletedAt DESC,i.id")
    List<WidgetItem> allDeleted();
    @Query("DELETE FROM plan_reminder_receipts WHERE itemId=:id")
    void clearReceipts(long id);
    @Query("DELETE FROM plan_items WHERE id=:id AND revision=:revision AND deletedAt=:at AND ruleId IS NULL")
    int purgeSingle(long id,long revision,long at);
    @Query("UPDATE plan_items SET title='已清理的日期',reminderMinute=NULL,completedAt=NULL,deletedAt=NULL," +
           "state='CANCELLED',revision=revision+1 WHERE id=:id AND revision=:revision AND deletedAt=:at AND ruleId IS NOT NULL")
    int clearDailyOccurrence(long id,long revision,long at);
    @Query("SELECT * FROM plan_items WHERE deletedAt>=:since ORDER BY deletedAt DESC,id")
    List<Item> trash(long since);
    @Query("UPDATE plan_items SET deletedAt=NULL,revision=revision+1 WHERE id=:id AND deletedAt>=:since")
    int restore(long id,long since);
    @Query("UPDATE plan_items SET deletedAt=NULL,revision=revision+1 WHERE id=:id AND revision=:revision AND " +
           "deletedAt=:at AND deletedAt>=:since AND :generation=COALESCE((SELECT generation FROM plan_store_generation WHERE id=1),0)")
    int restoreSeen(long id,long revision,long at,long since,long generation);
    @Query("UPDATE plan_rules SET active=0 WHERE id=:id")
    void stop(long id);
    @Query("SELECT * FROM plan_rules WHERE active=1 ORDER BY startDay,id")
    List<Rule> activeRules();
}
