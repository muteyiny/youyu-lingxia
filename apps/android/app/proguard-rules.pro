# 有余灵匣 (Youyu Lingxia) Release R8 / ProGuard 规则
# 保留精准的类与成员以防过度裁剪，确保 Room、系统服务、短信接收器、自动填充与枚举反射稳定运行。

-keepattributes SourceFile,LineNumberTable,*Annotation*,Signature,InnerClasses,EnclosingMethod

# 1. Room 数据库、实体、DAO 与生成实现
-keep class local.youyu.xiaozhang.store.LedgerDb { *; }
-keep class local.youyu.xiaozhang.store.LedgerDb$* { *; }
-keep class local.youyu.xiaozhang.store.LedgerDb_Impl { *; }
-keep class local.youyu.xiaozhang.store.StoreDao { *; }
-keep class local.youyu.xiaozhang.store.StoreDao_Impl { *; }
-keep class local.youyu.xiaozhang.store.PlanDao { *; }
-keep class local.youyu.xiaozhang.store.PlanDao_Impl { *; }
-keep class local.youyu.xiaozhang.store.PortableSettingsRow { *; }
-keep class local.youyu.xiaozhang.store.VaultRow { *; }
-keep @androidx.room.Entity class * { *; }
-keep @androidx.room.Dao interface * { *; }
-keep class * extends androidx.room.RoomDatabase { *; }

# 2. Android 四大组件与 Application / ViewModel
-keep public class local.youyu.xiaozhang.YouyuApplication { *; }
-keep public class local.youyu.xiaozhang.MainActivity { *; }
-keep public class local.youyu.xiaozhang.vault.VaultActivity { *; }
-keep public class local.youyu.xiaozhang.platform.** { *; }
-keep class * extends androidx.lifecycle.ViewModel {
    public <init>(...);
}
-keep class * extends androidx.lifecycle.AndroidViewModel {
    public <init>(...);
}

# 3. 领域与界面枚举（Room 持久化、备份与偏好广泛调用 valueOf / entries）
-keepclassmembers enum local.youyu.xiaozhang.** {
    public static **[] values();
    public static ** valueOf(java.lang.String);
    public static kotlin.enums.EnumEntries getEntries();
}

# 4. 密码库与安全加密类（保持字段与入口完整）
-keep class local.youyu.xiaozhang.vault.** { *; }
