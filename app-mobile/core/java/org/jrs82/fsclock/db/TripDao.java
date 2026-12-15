package org.jrs82.fsclock.db;

import androidx.lifecycle.LiveData;
import androidx.room.Dao;
import androidx.room.Insert;
import androidx.room.OnConflictStrategy;
import androidx.room.Query;
import androidx.room.RoomDatabase;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.function.Function;

@Dao
public abstract class TripDao {
    private final Function<Callable<TripEntity>, TripEntity> removalTransaction;

    // Sama tietokantatransaktio kattaa sekä version tarkistuksen että poiston.
    protected TripDao(RoomDatabase database) {
        this(database::runInTransaction);
    }

    protected TripDao(Function<Callable<TripEntity>, TripEntity> removalTransaction) {
        this.removalTransaction = removalTransaction;
    }

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    public abstract void save(TripEntity trip);

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    public abstract long insertMissing(TripEntity trip);

    @Query("SELECT * FROM trips")
    public abstract List<TripEntity> all();

    @Query("SELECT * FROM trips")
    public abstract LiveData<List<TripEntity>> observe();

    @Query("SELECT * FROM trips WHERE id = :id")
    protected abstract TripEntity find(String id);

    @Query("DELETE FROM trips WHERE id = :id")
    protected abstract void delete(String id);

    public TripEntity remove(TripEntity displayed) {
        return removalTransaction.apply(() -> {
            if (!displayed.sameFinish(find(displayed.id))) return null;
            delete(displayed.id);
            return displayed;
        });
    }
}
