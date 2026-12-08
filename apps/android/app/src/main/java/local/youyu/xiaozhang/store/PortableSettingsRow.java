package local.youyu.xiaozhang.store;

import androidx.annotation.NonNull;
import androidx.room.ColumnInfo;
import androidx.room.Entity;
import androidx.room.PrimaryKey;

@Entity(tableName = "portable_settings")
public class PortableSettingsRow {
    @PrimaryKey public int id = 1;
    @NonNull public String appearance = "System";
    @ColumnInfo(defaultValue = "0") public boolean reduceMotion;
    @NonNull @ColumnInfo(defaultValue = "'Paper'") public String lightStyle = "Paper";
}
