package org.jrs82.fsclock.db;

import androidx.annotation.NonNull;
import androidx.room.Entity;
import androidx.room.Index;
import androidx.room.PrimaryKey;

@Entity(tableName = "trip_points", indices = @Index("tripId"))
public class TripPointEntity {
    @PrimaryKey(autoGenerate = true)
    public long id;
    @NonNull
    public String tripId = "";
    public long segment;
    public long runMs;
    public long wallMs;
    public double lat;
    public double lon;
    public float speed;
    public boolean eligible;
    // Skeeman 10 INTEGER-sarake. Aiemmat rivit sisältävät vain liikebitin (0/1).
    public static final int MOVING = 1;
    public static final int AFTER_GPS_GAP = 2;
    public int moving;
    public boolean compacted;
    public long leadMs;
    public long tailMs;
}
