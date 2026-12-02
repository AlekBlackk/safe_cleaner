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
import java.util.List;

@Database(entities = {SafeCleanDatabase.Excluded.class, SafeCleanDatabase.Rules.class},
        version = 1, exportSchema = false)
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
    }

    public abstract PolicyDao policy();

    private static volatile SafeCleanDatabase instance;
    public static SafeCleanDatabase open(Context context) {
        SafeCleanDatabase current = instance;
        if (current != null) return current;
        synchronized (SafeCleanDatabase.class) {
            if (instance == null)
                instance = Room.databaseBuilder(context.getApplicationContext(), SafeCleanDatabase.class, "safeclean.db").build();
            return instance;
        }
    }
}
