package local.youyu.xiaozhang.store;

import androidx.annotation.NonNull;
import androidx.room.Entity;
import androidx.room.PrimaryKey;

@Entity(tableName = "vault_state")
public final class VaultRow {
    @PrimaryKey public int id;
    public long generation;
    @NonNull public byte[] envelope = new byte[0];
    public String bioAlias;
    public byte[] bioWrap;
}
