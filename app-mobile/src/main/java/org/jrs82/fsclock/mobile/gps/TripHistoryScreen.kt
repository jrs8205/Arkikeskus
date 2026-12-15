package org.jrs82.fsclock.mobile.gps

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.text.format.DateFormat
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.ui.draw.clip
import org.jrs82.fsclock.mobile.map.MapFrame
import org.jrs82.fsclock.mobile.map.MapPath
import org.jrs82.fsclock.mobile.map.TripMap
import org.jrs82.fsclock.mobile.map.HistoryCamera
import org.jrs82.fsclock.mobile.map.HistoryMap
import org.jrs82.fsclock.mobile.map.routeBlue
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.mapSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.asFlow
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import org.json.JSONObject
import org.jrs82.fsclock.R
import org.jrs82.fsclock.db.FsClockDb
import org.jrs82.fsclock.db.TripEntity
import org.jrs82.fsclock.mobile.AppLocale
import org.jrs82.fsclock.mobile.HistoryGeocoding
import org.jrs82.fsclock.mobile.ArkiCard
import org.jrs82.fsclock.mobile.ArkiIconChip
import org.jrs82.fsclock.mobile.ArkiOutlinedButton
import org.jrs82.fsclock.mobile.ArkiPill
import org.jrs82.fsclock.mobile.SubHeader
import java.time.LocalDate
import java.time.ZoneId

internal enum class GpsPage { HISTORY, DASHBOARD, PERMISSION }

internal fun gpsPage(historyOpen: Boolean, fineGranted: Boolean): GpsPage = when {
    historyOpen -> GpsPage.HISTORY
    fineGranted -> GpsPage.DASHBOARD
    else -> GpsPage.PERMISSION
}

@Composable
private fun historyFormat(): HistoryFormat {
    val context = LocalContext.current
    val config = LocalConfiguration.current
    fun currentCalendar() = ZoneId.systemDefault().let { it to LocalDate.now(it) }
    var calendar by remember { mutableStateOf(currentCalendar()) }
    LifecycleStartEffect(context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, intent: Intent) { calendar = currentCalendar() }
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_DATE_CHANGED)
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
        }
        ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        calendar = currentCalendar()
        // Pysäytys ja sitä seuraava komposition purku voivat kutsua samaa siivousta.
        var registered = true
        onStopOrDispose {
            if (registered) {
                context.unregisterReceiver(receiver)
                registered = false
            }
        }
    }
    val use24h = DateFormat.is24HourFormat(context)
    return remember(context, config, calendar, use24h) {
        HistoryFormat(context, AppLocale.current(context), calendar.first, calendar.second, use24h)
    }
}

private val historySelectionSaver = mapSaver(
    save = { selection: HistorySelection -> mapOf("day" to selection.dayKey, "trip" to selection.tripId) },
    restore = { HistorySelection(it["day"] as String?, it["trip"] as String?) },
)

private val visitSaver = mapSaver(save = { visit: PlaceVisit -> visit.snapshot() }, restore = { PlaceVisit(it) })

@Composable
internal fun TripHistoryScreen(visible: Boolean, onBack: () -> Unit, requestedTrip: String? = null, onTripOpened: () -> Unit = {}) {
    val context = LocalContext.current
    val format = historyFormat()
    val history = remember(context, format.zone) {
        flow {
            emitAll(FsClockDb.get(context).tripDao().observe().asFlow())
        }.map { tripDays(it, format.zone) }.flowOn(Dispatchers.IO)
    }
    val days by history.collectAsStateWithLifecycle(initialValue = null)
    var selection by rememberSaveable(stateSaver = historySelectionSaver) { mutableStateOf(HistorySelection()) }
    LaunchedEffect(requestedTrip) {
        if (requestedTrip != null) {
            selection = HistorySelection(tripId = requestedTrip)
            onTripOpened()
        }
    }
    var undoRow by rememberSaveable { mutableStateOf<String?>(null) }
    val listState = rememberLazyListState()
    val dayState = key(selection.dayKey) { rememberLazyListState() }
    val scroll = key(selection.tripId) { rememberScrollState() }
    var expanded by rememberSaveable(selection) { mutableStateOf(false) }
    var chosen by rememberSaveable(selection) { mutableStateOf<MarkerKey?>(null) }
    val camera = rememberSaveable(selection, saver = HistoryCamera.Saver) { HistoryCamera() }
    val snack = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val back = {
        if (expanded) expanded = false
        else if (selection == HistorySelection()) onBack() else selection = selection.parent()
    }
    BackHandler(enabled = visible, onBack = back)
    val error = stringResource(R.string.gps_history_error)
    val deleted = stringResource(R.string.gps_history_deleted)
    val undo = stringResource(R.string.gps_history_undo)
    LaunchedEffect(undoRow) {
        val entry = undoRow?.let { JSONObject(it).tripOrNull() } ?: return@LaunchedEffect
        val result = snack.showSnackbar(deleted, actionLabel = undo, duration = SnackbarDuration.Long)
        if (result == SnackbarResult.ActionPerformed) {
            try {
                TripTracker.archive.undo(entry).await()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                snack.showSnackbar(error)
            }
        }
        undoRow = null
    }

    val detail = remember(days, selection) { historyDetail(days, selection.dayKey, selection.tripId) }
    LaunchedEffect(days, selection, requestedTrip) {
        if (requestedTrip == null && days != null) {
            when (detail) {
                null -> selection = HistorySelection()
                is HistoryDetail.Day -> selection = selection.copy(tripId = null)
                is HistoryDetail.Trip -> Unit
            }
        }
    }
    val visit = rememberSaveable(selection, saver = visitSaver) { PlaceVisit() }
    val routes = selectedRoutes(detail, visible, visit)
    val day = detail is HistoryDetail.Day
    val tracks = remember(detail, routes) {
        val rows = when (detail) {
            is HistoryDetail.Day -> detail.rows
            is HistoryDetail.Trip -> listOf(detail.row)
            null -> emptyList()
        }
        rows.mapIndexedNotNull { i, row ->
            val route = routes?.get(row.id)?.takeUnless { it.points.isEmpty() } ?: return@mapIndexedNotNull null
            val color = if (day) dayRouteColor(i) else routeBlue
            MapPath(route.points, color) to historyMarkers(row, route, color)
        }
    }
    val markers = remember(tracks) { tracks.flatMap { it.second } }
    var dayTail by rememberSaveable(selection) { mutableIntStateOf(0) }
    val map = HistoryMap(markers, chosen, camera, expanded, { expanded = true }) { key ->
        // Kun kortti poistuu, lyhytkin päivä tarvitsee tilaa alkuperäiselle vierityskohdalle.
        dayTail = if (key == null && day && chosen != null && dayState.firstVisibleItemIndex == 0)
            dayState.firstVisibleItemScrollOffset else 0
        chosen = key
    }
    val frame = MapFrame(tracks.map { it.first }, map)
    val count = markers.count { it.kind == StopKind.STOP }
    val description = pluralStringResource(if (day) R.plurals.gps_route_day else R.plurals.gps_route_description, count, count)
    LaunchedEffect(routes, chosen) {
        if (routes != null) {
            if (tracks.isEmpty()) expanded = false
            if (map.selection == null) chosen = null
        }
    }
    var touchingMap by remember(selection) { mutableStateOf(false) }
    val windowHeight = androidx.compose.ui.platform.LocalWindowInfo.current.containerSize.height
    val mapHeight = with(androidx.compose.ui.platform.LocalDensity.current) { windowHeight.toDp() / 3 }
    val mapArea = Modifier.fillMaxWidth().height(mapHeight.coerceIn(120.dp, 340.dp))
        .clip(MaterialTheme.shapes.large)
    val title = when (detail) {
        is HistoryDetail.Trip -> {
            val start = java.time.Instant.ofEpochMilli(detail.row.startedAtMs).atZone(format.zone)
            format.dateAndInterval(start.toLocalDate(), detail.row.historyInterval())
        }
        is HistoryDetail.Day -> {
            val interval = remember(detail) { dayInterval(detail.rows) }
            "${stringResource(R.string.gps_history_day)} · ${format.dateAndInterval(detail.date, interval)}"
        }
        null -> stringResource(R.string.gps_history)
    }

    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)
        .consumeWindowInsets(WindowInsets.systemBars)
        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))) {
        if (expanded && tracks.isNotEmpty()) {
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val cardLimit = maxHeight * 0.6f
                val closeSize = 48.dp
                val closeMargin = 8.dp
                TripMap(frame, description, visible, Modifier.fillMaxSize(),
                    bottomOverlayTopInset = closeMargin + closeSize,
                    bottomCard = {
                        map.selection?.let { marker ->
                            val cardScroll = key(marker.key) { rememberScrollState() }
                            // Jätä reunat vieritysalueen ulkopuolelle, jotta napautukset osuvat karttaan.
                            Box(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp)
                                .heightIn(max = cardLimit).verticalScroll(cardScroll)) {
                                MarkerCard(marker, format, day)
                            }
                        }
                    }
                )
                FilledTonalIconButton(onClick = back, modifier = Modifier.align(Alignment.TopEnd)
                    .padding(top = closeMargin, end = closeMargin).size(closeSize)) {
                    Icon(painterResource(R.drawable.mobile_ic_close_24), stringResource(R.string.gps_route_close))
                }
            }
        } else if (detail != null && routes == null && visible) {
            // Odota reittiä ennen vierityskohdan palautusta, jotta keskeneräinen sisältö ei rajaa sitä.
            GpsHint(stringResource(R.string.common_loading))
        } else Column(Modifier.fillMaxSize().padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold,
                modifier = Modifier.semantics { heading() })
            val body = Modifier.weight(1f).fillMaxWidth()
            val groups = days
            when {
                groups == null -> GpsHint(stringResource(R.string.common_loading), body)
                detail is HistoryDetail.Day -> {
                    val extra = with(androidx.compose.ui.platform.LocalDensity.current) { dayTail.toDp() }
                    LaunchedEffect(dayState, dayTail) {
                        if (dayTail > 0) {
                            snapshotFlow { dayState.canScrollBackward }.first { !it }
                            dayTail = 0
                        }
                    }
                    LazyColumn(body, state = dayState, userScrollEnabled = !touchingMap, verticalArrangement = Arrangement.spacedBy(12.dp),
                        contentPadding = PaddingValues(top = 8.dp, bottom = 8.dp + extra)) {
                        if (tracks.isNotEmpty()) item(key = "day-map") {
                            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                TripMap(frame, description, visible, mapArea) { touchingMap = it }
                                map.selection?.let { MarkerCard(it, format, day) }
                            }
                        }
                        item {
                            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                GpsHint(tripCount(detail.rows.size))
                                FullTiles(remember(detail) { daySnapshot(detail.rows) }, format.locale)
                            }
                        }
                        itemsIndexed(detail.rows, key = { _, row -> row.id }) { index, trip ->
                            val hasRoute = routes?.get(trip.id)?.points?.isNotEmpty() == true
                            val color = if (hasRoute) dayRouteColor(index) else null
                            TripCard(detail.date, trip, format, color) { selection = selection.copy(tripId = trip.id) }
                        }
                    }
                }
                detail is HistoryDetail.Trip -> {
                    val selected = detail.row
                    val route = routes?.get(selected.id)
                    // Suljettu kortti voi lyhentää sivua yli jäljellä olevan vieritysvaran.
                    // Varaa vain puuttuva tila. Se häviää, kun käyttäjä vierittää takaisin ylös.
                    Column(body.verticalScroll(scroll, enabled = !touchingMap).layout { measurable, constraints ->
                        val content = measurable.measure(constraints)
                        layout(content.width, maxOf(content.height, scroll.viewportSize + scroll.value)) {
                            content.place(0, 0)
                        }
                    }.padding(bottom = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        if (tracks.isNotEmpty()) {
                            TripMap(frame, description, visible, mapArea) { touchingMap = it }
                            map.selection?.let { MarkerCard(it, format, day) }
                        }
                        val origins = listOfNotNull(
                            if (selected.startedAutomatically) stringResource(R.string.car_started) else null,
                            if (selected.endedAutomatically) stringResource(R.string.car_ended) else null,
                        )
                        if (origins.isNotEmpty()) GpsHint(origins.joinToString(" · "))
                        FullTiles(selected.snapshot(), format.locale)
                        if (route != null) {
                            if (route.points.isEmpty()) GpsHint(stringResource(R.string.gps_route_missing))
                            else TripStopsCard(markers, format, chosen) {
                                chosen = it.key
                                camera.center(it)
                                scope.launch { scroll.animateScrollTo(0) }
                            }
                        }
                        ArkiOutlinedButton(onClick = {
                            val removal = TripTracker.archive.remove(selected)
                            scope.launch {
                                try {
                                    val removed = removal.await() ?: return@launch
                                    if (selection.tripId == selected.id) selection = selection.parent()
                                    undoRow = removed.toJson().toString()
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (e: Exception) {
                                    snack.showSnackbar(error)
                                }
                            }
                        }, modifier = Modifier.heightIn(min = 48.dp)) {
                            Text(stringResource(R.string.gps_history_delete), color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
                groups.isEmpty() -> GpsHint(stringResource(R.string.gps_history_empty, stringResource(R.string.gps_action_finish)), body)
                else -> {
                    val months = remember(groups) { historyMonths(groups) }
                    LazyColumn(body, state = listState, verticalArrangement = Arrangement.spacedBy(12.dp),
                        contentPadding = PaddingValues(vertical = 8.dp)) {
                        for ((month, dates) in months) {
                            item(key = "month:$month", contentType = "month") {
                                SubHeader(format.month(month))
                            }
                            items(dates, key = { "day:$it" }, contentType = { "day" }) { date ->
                                val rows = groups.getValue(date)
                                DayCard(date, rows, format) { selection = openHistoryDay(date, rows) }
                            }
                        }
                    }
                }
            }
        }
        SnackbarHost(snack, Modifier.align(Alignment.BottomCenter))
    }
}

@Composable
internal fun GpsHint(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier, style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant)
}

private val dayRouteColors = listOf(Color(0xFF2873BE), Color(0xFFAD570E), Color(0xFF17806C),
    Color(0xFF8760B0), Color(0xFFBF4273), Color(0xFF667D3C))
internal fun dayRouteColor(index: Int) = dayRouteColors[index % dayRouteColors.size]

internal val LocalHistoryRouteSource = staticCompositionLocalOf<((Context, List<TripEntity>) -> Flow<Map<String, TripRoute>>)?> { null }
internal val LocalHistoryLookup = staticCompositionLocalOf<suspend (Context, PlaceKey, String) -> PlaceLookup> { HistoryGeocoding::find }

private fun observeHistoryRoutes(context: Context, rows: List<TripEntity>, visit: PlaceVisit,
                                 lookup: suspend (Context, PlaceKey, String) -> PlaceLookup): Flow<Map<String, TripRoute>> {
    val ids = rows.map { it.id }
    val lang = if (AppLocale.current(context).language == "sv") "sv" else "fi"
    return channelFlow {
        val db = FsClockDb.get(context)
        val storage = RouteStorage { db }
        val routes = db.tripRouteDao().observeRoutes(ids).asFlow().map {
            rows.associate { it.id to storage.read(it.id, includePlaces = false).atFinish(it.totalMs) }
        }
        val places = db.tripRouteDao().observePlaces(ids).asFlow()
        val updates = Channel<List<PlaceRequest>>(Channel.CONFLATED)
        launch {
            for (requests in updates) {
                visit.fetch(HistoryGeocoding.queue, requests, lang, storage::hasPlace,
                    { key, language -> lookup(context, key, language) },
                    { trip, place ->
                        try {
                            storage.savePlace(trip, place)
                        } catch (_: android.database.sqlite.SQLiteException) {
                            // Nimi voidaan hakea uudestaan seuraavalla avauksella.
                        }
                    })
            }
        }
        routes.combine(places) { base, names ->
            val byTrip = names.groupBy({ it.tripId }, { it.place() })
            base.mapValues { (id, route) -> route.copy(places = byTrip[id].orEmpty()) }
        }.collect { result ->
            send(result)
            updates.trySend(rows.flatMap { trip ->
                val route = result.getValue(trip.id)
                val missing = route.placeKeys() - route.places.map { it.key }.toSet()
                missing.map { PlaceRequest(trip, it) }
            })
        }
    }.flowOn(Dispatchers.IO)
}

@Composable
private fun selectedRoutes(detail: HistoryDetail?, visible: Boolean, visit: PlaceVisit): Map<String, TripRoute>? {
    if (detail == null) return null
    val rows = remember(detail) {
        when (detail) {
            is HistoryDetail.Trip -> listOf(detail.row)
            is HistoryDetail.Day -> detail.rows
        }
    }
    val context = LocalContext.current
    return key(rows) {
        val read = LocalHistoryRouteSource.current
        val lookup = LocalHistoryLookup.current
        val source = remember(rows, context, read, lookup, visit) {
            read?.invoke(context, rows) ?: observeHistoryRoutes(context, rows, visit, lookup)
        }
        val routes by (if (visible) source else emptyFlow()).collectAsStateWithLifecycle(initialValue = null)
        routes
    }
}

@Composable
private fun tripCount(count: Int) = pluralStringResource(R.plurals.gps_history_count, count, count)

@Composable
private fun DayCard(date: LocalDate, rows: List<TripEntity>, format: HistoryFormat, onClick: () -> Unit) {
    val total = remember(rows) { daySnapshot(rows) }
    val interval = remember(rows) { dayInterval(rows) }
    val count = tripCount(rows.size)
    val distance = TripFormat.distance(total.distanceM, format.locale)
    val spoken = listOf(format.date(date, true), format.interval(interval, true), count, format.spokenQuantity(distance),
        format.spokenDuration(total.totalMs)).joinToString(", ")
    HistoryCard(description = spoken, title = format.date(date), subtitle = format.interval(interval),
        pills = listOf(count, distance.toString(), TripFormat.clock(total.totalMs)), onClick = onClick,
        leadingIcon = {
            ArkiIconChip(painterResource(R.drawable.mobile_ic_car_24), MaterialTheme.colorScheme.primary)
        })
}

@Composable
private fun TripCard(date: LocalDate, trip: TripEntity, format: HistoryFormat, color: Color?, onClick: () -> Unit) {
    val distance = TripFormat.distance(trip.distanceM, format.locale)
    val average = TripFormat.avgKmh(trip.snapshot().avgTotalKmh, format.locale)
    val top = TripFormat.wholeKmh(trip.maxSpeedMps)
    val spoken = listOf(format.date(date, true), format.interval(trip, true), format.spokenQuantity(distance),
        format.spokenDuration(trip.totalMs), stringResource(R.string.gps_label_avg) + " " + format.spokenQuantity(average),
        stringResource(R.string.gps_label_top_speed) + " " + format.spokenQuantity(top)).joinToString(", ")
    HistoryCard(description = spoken, title = format.interval(trip), onClick = onClick,
        leadingIcon = color?.let { { Spacer(Modifier.width(5.dp).height(40.dp).background(it, CircleShape)) } },
        pills = listOf(distance.toString(), TripFormat.clock(trip.totalMs),
            stringResource(R.string.gps_history_pill_avg, average), stringResource(R.string.gps_history_pill_top, top)))
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HistoryCard(
    description: String,
    title: String,
    pills: List<String>,
    onClick: () -> Unit,
    subtitle: String? = null,
    leadingIcon: (@Composable () -> Unit)? = null,
) {
    ArkiCard(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick)
                .clearAndSetSemantics { contentDescription = description }
                .heightIn(min = 48.dp).padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            leadingIcon?.invoke()
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                if (subtitle != null) {
                    Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                FlowRow(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    for (pill in pills) {
                        ArkiPill(pill, MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            Icon(painterResource(R.drawable.mobile_ic_chevron_right_24), contentDescription = null,
                modifier = Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
