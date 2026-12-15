package org.jrs82.fsclock.db;

import androidx.annotation.NonNull;
import androidx.room.Entity;
import androidx.room.Index;
import androidx.room.PrimaryKey;

@Entity(tableName = "trip_stops", indices = @Index("tripId"))
public class TripStopEntity {
    @PrimaryKey(autoGenerate = true)
    public long id;
    @NonNull
    public String tripId = "";
    public int number;
    @NonNull
    public String kind = "";
    public long startMs;
    public long endMs;
    public long durationMs;
    public double lat;
    public double lon;
}
