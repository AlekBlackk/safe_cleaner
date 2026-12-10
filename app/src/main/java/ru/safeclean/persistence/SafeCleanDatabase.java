package ru.safeclean.persistence;

import android.content.Context;
import androidx.annotation.NonNull;
import androidx.room.Dao;
import androidx.room.Database;
import androidx.room.Entity;
import androidx.room.Insert;
import androidx.room.OnConflictStrategy;
import androidx.room.PrimaryKey;
import androidx.room.Query;
import androidx.room.Room;
import androidx.room.RoomDatabase;
import androidx.room.Transaction;
import androidx.room.migration.Migration;
import androidx.sqlite.db.SupportSQLiteDatabase;
import java.util.List;

@Database(entities = {SafeCleanDatabase.Excluded.class, SafeCleanDatabase.Rules.class,
        SafeCleanDatabase.Action.class}, version = 2, exportSchema = false)
public abstract class SafeCleanDatabase extends RoomDatabase {
    @Entity(tableName = "exclusions", primaryKeys = {"source", "uri"})
    public static class Excluded {
        @NonNull public String source = "";
        @NonNull public String uri = "";
        public String canonicalKey;
        public boolean directory;
    }

    @Entity(tableName = "rules")
    public static class Rules {
        @PrimaryKey public int version;
        public int oldDays;
        public long largeBytes;
    }

    @Dao
    public interface PolicyDao {
        @Query("SELECT * FROM exclusions ORDER BY source, uri") List<Excluded> exclusions();
        @Insert(onConflict = OnConflictStrategy.REPLACE) void protect(Excluded row);
        @Query("DELETE FROM exclusions WHERE source = :source AND uri = :uri")
        void unprotect(String source, String uri);
        @Query("SELECT * FROM rules ORDER BY version DESC LIMIT 1") Rules latestRules();
        @Insert(onConflict = OnConflictStrategy.IGNORE) void installRules(Rules row);
        @Insert(onConflict = OnConflictStrategy.REPLACE) void saveRules(Rules row);
    }

    public abstract PolicyDao policy();

    @Entity(tableName = "cleanup_actions")
    public static class Action {
        @PrimaryKey(autoGenerate = true) public long id;
        public long createdMillis;
        @NonNull public String kind = "";
        @NonNull public String source = "";
        @NonNull public String uri = "";
        @NonNull public String name = "";
        @NonNull public String status = "";
        public long sizeBytes;
        public String evidence;
        public Long expiresMillis;
    }

    @Dao
    public interface CleanupDao {
        @Insert List<Long> record(List<Action> actions);
        @Query("UPDATE cleanup_actions SET status = :status, evidence = :evidence, expiresMillis = :expiry WHERE id = :id")
        void finish(long id, String status, String evidence, Long expiry);
        @Query("SELECT * FROM cleanup_actions WHERE id = :id")
        Action find(long id);
        @Query("SELECT * FROM cleanup_actions ORDER BY id DESC")
        List<Action> history();
        @Query("SELECT * FROM cleanup_actions WHERE status IN ('WAITING', 'APPLYING', 'UNCERTAIN') ORDER BY id DESC")
        List<Action> unresolved();
        @Query("DELETE FROM cleanup_actions WHERE id IN (:ids)")
        void deleteByIdsChunk(List<Long> ids);

        @Transaction
        default void deleteByIds(List<Long> ids) {
            if (ids == null || ids.isEmpty()) return;
            final int chunkSize = 500;
            for (int start = 0; start < ids.size(); start += chunkSize) {
                deleteByIdsChunk(ids.subList(start, Math.min(ids.size(), start + chunkSize)));
            }
        }
    }

    public abstract CleanupDao cleanup();

    static final Migration MIGRATION_1_2 = new Migration(1, 2) {
        @Override public void migrate(@NonNull SupportSQLiteDatabase db) {
            db.execSQL("CREATE TABLE cleanup_actions (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, "
                    + "createdMillis INTEGER NOT NULL, kind TEXT NOT NULL, source TEXT NOT NULL, "
                    + "uri TEXT NOT NULL, name TEXT NOT NULL, status TEXT NOT NULL, sizeBytes INTEGER NOT NULL, "
                    + "evidence TEXT, expiresMillis INTEGER)");
        }
    };

    private static volatile SafeCleanDatabase instance;
    public static SafeCleanDatabase open(Context context) {
        SafeCleanDatabase current = instance;
        if (current != null) return current;
        synchronized (SafeCleanDatabase.class) {
            if (instance == null)
                instance = Room.databaseBuilder(context.getApplicationContext(), SafeCleanDatabase.class, "safeclean.db")
                        .addMigrations(MIGRATION_1_2).build();
            return instance;
        }
    }
}
