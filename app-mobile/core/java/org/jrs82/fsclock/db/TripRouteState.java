package org.jrs82.fsclock.db;

import androidx.annotation.NonNull;
import androidx.room.Entity;
import androidx.room.PrimaryKey;

@Entity(tableName = "trip_route_state")
public class TripRouteState {
    @PrimaryKey
    @NonNull
    public String tripId = "";
    public boolean deleted;
    public boolean needsFinish;
    public boolean notified;
}
