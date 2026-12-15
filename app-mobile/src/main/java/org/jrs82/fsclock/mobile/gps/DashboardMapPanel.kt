package org.jrs82.fsclock.mobile.gps

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import org.jrs82.fsclock.mobile.ArkiCard
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import org.jrs82.fsclock.R
import org.jrs82.fsclock.mobile.map.DrivingMapInput
import org.jrs82.fsclock.mobile.map.MapFrame
import org.jrs82.fsclock.mobile.map.MapPath
import org.jrs82.fsclock.mobile.map.TripMap
import org.jrs82.fsclock.mobile.map.tripMapOrnaments
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DashboardMapPanel(
    reading: GpsReading, nowRtMs: Long, trip: TripSnapshot, locale: Locale, clock: String,
    landscape: Boolean, modifier: Modifier, paths: List<MapPath>, visible: Boolean,
    anchor: RouteAnchor? = null,
) {
    var recenter by remember { mutableIntStateOf(0) }
    val speed = if (GpsReadout.hasFreshFix(reading, nowRtMs)) GpsReadout.displaySpeedKmh(reading.fix, nowRtMs) else null
    var portraitCardHeightPx by remember { mutableIntStateOf(0) }
    val cardHeight = with(LocalDensity.current) { portraitCardHeightPx.toDp() }
    Box(modifier) {
        val ornaments = tripMapOrnaments(landscape, cardHeight)
        TripMap(MapFrame(paths, recenter = recenter, endpoints = false, ornaments = ornaments),
            stringResource(R.string.gps_view_map), visible, Modifier.fillMaxSize(),
            DrivingMapInput(reading, nowRtMs, trip.phase, anchor))
        // Vaakana palkki voi täyttää vasemman puolikkaan ja kompassi tarvitsee oikean yläkulman.
        val card = if (landscape) Modifier.align(Alignment.TopEnd).fillMaxWidth(0.5f)
            .padding(start = 8.dp, end = 48.dp).wrapContentWidth(Alignment.End)
        else Modifier.align(Alignment.TopCenter).onSizeChanged { portraitCardHeightPx = it.height }
        ArkiCard(modifier = card.padding(8.dp)) {
            FlowRow(Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.Center) {
                Text(clock, Modifier.align(Alignment.CenterVertically), style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold)
                MapFigure(stringResource(R.string.gps_label_distance), TripFormat.distance(trip.distanceM, locale).toString())
                MapFigure(stringResource(R.string.gps_label_total_time), TripFormat.clock(trip.totalMs))
            }
        }
        val label = speed?.let { "$it km/h" } ?: stringResource(R.string.gps_history_unavailable)
        Surface(modifier = Modifier.align(Alignment.BottomStart).padding(8.dp)
            .clearAndSetSemantics { contentDescription = label }, shape = CircleShape, shadowElevation = 3.dp) {
            Column(Modifier.sizeIn(minWidth = 76.dp, minHeight = 76.dp).padding(10.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                Text(speed?.toString() ?: TripFormat.EMPTY, style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold)
                Text("km/h", style = MaterialTheme.typography.labelMedium)
            }
        }
        FilledTonalIconButton(onClick = { recenter++ },
            modifier = Modifier.align(Alignment.BottomEnd).padding(end = 8.dp, bottom = 40.dp).size(48.dp)) {
            Icon(painterResource(R.drawable.mobile_ic_my_location_24), stringResource(R.string.gps_map_center))
        }
    }
}

@Composable
private fun MapFigure(label: String, value: String) {
    Column {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
    }
}
