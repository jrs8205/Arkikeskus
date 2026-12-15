package org.jrs82.fsclock.db;

import androidx.room.Dao;
import androidx.room.Insert;
import androidx.room.OnConflictStrategy;
import androidx.room.Query;
import java.util.List;

@Dao
public interface TripRouteDao {
    @Query("SELECT tripId FROM trip_route_state WHERE tripId IN (:ids)")
    androidx.lifecycle.LiveData<List<String>> observeRoutes(List<String> ids);

    @Query("SELECT * FROM trip_points WHERE tripId = :id ORDER BY id")
    List<TripPointEntity> points(String id);

    @Query("SELECT * FROM trip_points WHERE id IN (SELECT MIN(id) FROM trip_points WHERE tripId = :id "
            + "UNION ALL SELECT MAX(id) FROM trip_points WHERE tripId = :id) ORDER BY id")
    List<TripPointEntity> endpoints(String id);

    @Query("SELECT * FROM trip_stops WHERE tripId = :id ORDER BY id")
    List<TripStopEntity> stops(String id);

    @Query("SELECT * FROM trip_places WHERE tripId IN (:ids)")
    androidx.lifecycle.LiveData<List<TripPlaceEntity>> observePlaces(List<String> ids);

    @Query("SELECT * FROM trip_places WHERE tripId = :id")
    List<TripPlaceEntity> places(String id);

    @Query("SELECT EXISTS(SELECT 1 FROM trip_places WHERE tripId = :id AND latE6 = :lat AND lonE6 = :lon)")
    boolean hasPlace(String id, int lat, int lon);

    @Query("SELECT trips.* FROM trips JOIN trip_route_state ON trips.id = trip_route_state.tripId "
            + "WHERE trips.id = :id AND deleted = 0")
    TripEntity currentTrip(String id);

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    long addPlace(TripPlaceEntity place);

    @Query("DELETE FROM trip_places WHERE tripId = :id")
    void clearPlaces(String id);

    @Query("SELECT EXISTS(SELECT 1 FROM trips WHERE id = :id)")
    boolean hasTrip(String id);

    @Insert
    void append(List<TripPointEntity> points);

    @Insert
    void addStops(List<TripStopEntity> stops);

    @Query("UPDATE trip_points SET tailMs = :duration WHERE id = (SELECT MAX(id) FROM trip_points WHERE tripId = :id AND segment = :segment)")
    void endSegment(String id, long segment, long duration);

    @Query("DELETE FROM trip_points WHERE tripId = :id")
    void clearPoints(String id);

    @Query("DELETE FROM trip_stops WHERE tripId = :id")
    void clearStops(String id);

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    void ensureState(TripRouteState state);

    @Query("UPDATE trip_route_state SET needsFinish = :value WHERE tripId = :id")
    void finishPending(String id, boolean value);

    @Query("UPDATE trip_route_state SET deleted = :value WHERE tripId = :id")
    void deleted(String id, boolean value);

    @Query("UPDATE trip_route_state SET notified = 1 WHERE tripId = :id AND notified = 0")
    int claimSavedNotification(String id);

    @Query("SELECT tripId FROM trip_route_state WHERE needsFinish = 1 AND deleted = 0")
    List<String> pending();

    @Query("SELECT tripId FROM trip_route_state WHERE deleted = 1")
    List<String> removed();

    @Query("DELETE FROM trip_route_state WHERE tripId = :id")
    void clearState(String id);
}
