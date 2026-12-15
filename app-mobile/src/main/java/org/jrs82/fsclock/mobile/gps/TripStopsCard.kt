package org.jrs82.fsclock.mobile.gps

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import org.jrs82.fsclock.R
import org.jrs82.fsclock.mobile.ArkiCard

@Composable
private fun HistoryMarker.title() = when (kind) {
    StopKind.BEFORE -> stringResource(R.string.gps_route_start)
    StopKind.AFTER -> stringResource(R.string.gps_route_end)
    StopKind.STOP -> stringResource(R.string.gps_route_stop_title, number)
}

private fun HistoryMarker.time(format: HistoryFormat, spoken: Boolean = false) = when (kind) {
    StopKind.BEFORE -> format.start(interval, spoken)
    StopKind.AFTER -> format.end(interval, spoken)
    StopKind.STOP -> format.interval(interval, spoken)
}

@Composable
private fun HistoryMarker.standing(format: HistoryFormat, spoken: Boolean): String? {
    if (kind == StopKind.STOP || durationMs == 0L) return null
    return stringResource(if (kind == StopKind.BEFORE) R.string.gps_route_before else R.string.gps_route_after,
        if (spoken) format.spokenDuration(durationMs) else format.stopDuration(durationMs))
}

private fun HistoryMarker.details(format: HistoryFormat) = if (kind == StopKind.STOP) {
    "${time(format)} · ${format.stopDuration(durationMs)}"
} else time(format)

@Composable
internal fun TripStopsCard(markers: List<HistoryMarker>, format: HistoryFormat, selectedKey: MarkerKey?,
                           onSelect: (HistoryMarker) -> Unit) {
    val count = markers.count { it.kind == StopKind.STOP }
    ArkiCard(Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(stringResource(R.string.gps_route_stops, count), style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold, modifier = Modifier.semantics { heading() })
            for (marker in markers) {
                if (marker.kind == StopKind.AFTER && count == 0) GpsHint(stringResource(R.string.gps_route_no_stops))
                val stop = marker.kind == StopKind.STOP
                val label = if (stop) marker.number.toString() else marker.title()
                val spoken = if (stop) stringResource(R.string.gps_route_spoken_stop, marker.number,
                    marker.time(format, true), format.spokenDuration(marker.durationMs))
                else "$label, ${marker.time(format, true)}"
                val description = listOfNotNull(spoken, marker.standing(format, true), marker.place).joinToString(", ")
                val chosen = marker.key == selectedKey
                Surface(shape = MaterialTheme.shapes.small, color = if (chosen) MaterialTheme.colorScheme.primaryContainer
                    else MaterialTheme.colorScheme.surfaceContainer) {
                    Column(Modifier.fillMaxWidth().heightIn(min = 48.dp)
                        .clickable(role = Role.Button) { onSelect(marker) }.clearAndSetSemantics {
                            contentDescription = description
                            selected = chosen
                        }.padding(8.dp), verticalArrangement = Arrangement.Center) {
                        Text("$label · ${marker.details(format)}")
                        marker.place?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
                        marker.standing(format, false)?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                    }
                }
            }
        }
    }
}

@Composable
internal fun MarkerCard(marker: HistoryMarker, format: HistoryFormat, day: Boolean, modifier: Modifier = Modifier) {
    ArkiCard(modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (day) Spacer(Modifier.padding(end = 8.dp).size(6.dp, 20.dp).background(marker.color))
                Text(marker.title(), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            }
            if (day) Text("${stringResource(R.string.gps_view_trip)} ${format.interval(marker.trip)}",
                style = MaterialTheme.typography.bodyMedium)
            Text(marker.details(format), style = MaterialTheme.typography.bodyMedium)
            marker.place?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        }
    }
}
