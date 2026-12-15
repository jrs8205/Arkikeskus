package org.jrs82.fsclock.db;

import androidx.annotation.NonNull;
import androidx.room.Entity;
import androidx.room.ForeignKey;

@Entity(tableName = "trip_places", primaryKeys = {"tripId", "latE6", "lonE6"},
        foreignKeys = @ForeignKey(entity = TripRouteState.class, parentColumns = "tripId",
                childColumns = "tripId", onDelete = ForeignKey.CASCADE))
public class TripPlaceEntity {
    @NonNull public String tripId = "";
    public int latE6;
    public int lonE6;
    @NonNull public String displayName = "";
    @NonNull public String source = "";
    public long fetchedAtMs;
}
