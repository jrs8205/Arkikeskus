package org.jrs82.fsclock.mobile

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.ui.draw.rotate
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.delay
import org.jrs82.fsclock.R

// Jaettu formatter (vain pääsäie/kompositio → turvallinen jakaa; vrt. TransitScreen TR_CLOCK).
private val FLIGHT_HM = java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault()).apply {
    timeZone = java.util.TimeZone.getTimeZone("Europe/Helsinki")
}

private fun timeHm(ms: Long): String = FLIGHT_HM.format(java.util.Date(ms))

/** [FlightText] näkyväksi tekstiksi nykyisellä kielellä. */
@Composable
internal fun FlightText.text(): String = when (this) {
    is FlightText.Res -> stringResource(id, *args.toTypedArray())
    is FlightText.Raw -> text
}

/** Lennon tila näytettäväksi (suomeksi Finavian oma teksti, muilla kielillä käännös). Myös etusivun kortille. */
@Composable
internal fun flightStatusText(f: Flight): String =
    FlightDisplay.statusText(f, AppLocale.language(LocalContext.current)).text()

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
internal fun FlightsSection() {
    val refresh = LocalRefreshTick.current
    var tick by remember { mutableStateOf(0) }
    DisposableEffect(Unit) {
        val main = Handler(Looper.getMainLooper())
        val l = FlightsRepository.Listener { main.post { tick++ } }
        FlightsRepository.addListener(l)
        FlightsRepository.refreshIfStale()
        onDispose { FlightsRepository.removeListener(l) }
    }
    LaunchedEffect(refresh) { if (refresh > 0) FlightsRepository.refreshNow() }
    LaunchedEffect(Unit) { while (true) { delay(60_000); FlightsRepository.refreshIfStale() } }

    val data = remember(tick) { FlightsRepository.getLatest() }
    var airport by rememberSaveable { mutableStateOf("HEL") }
    var dir by rememberSaveable { mutableStateOf(FlightDir.DEP) }
    var query by rememberSaveable { mutableStateOf("") }
    var menuOpen by remember { mutableStateOf(false) }

    val list = remember(data, airport, dir, query, tick) {
        if (query.isNotBlank()) FlightsFilter.search(data, query)
        else FlightsFilter.board(data, airport, dir)
    }

    Column(modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Spacer(Modifier.height(12.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.main_section_flights), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            val updated = data?.updatedMs ?: 0L
            if (updated > 0L) {
                val stale = System.currentTimeMillis() - updated > 5 * 60_000L
                Text(
                    stringResource(R.string.common_updated_at, timeHm(updated)) +
                        if (stale) " · " + stringResource(R.string.common_stale) else "",
                    style = MaterialTheme.typography.labelMedium,
                    color = if (stale) Color(0xFFE08A00) else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            IconButton(onClick = { FlightsRepository.refreshNow() }) {
                Icon(painterResource(R.drawable.mobile_ic_refresh_24), contentDescription = stringResource(R.string.common_refresh))
            }
        }
        Text(
            stringResource(R.string.flights_auto_refresh),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(6.dp))
        if (query.isBlank()) {
            ExposedDropdownMenuBox(expanded = menuOpen, onExpandedChange = { menuOpen = it }) {
                OutlinedTextField(
                    value = "${FinaviaAirports.name(airport)} ($airport)",
                    onValueChange = {}, readOnly = true,
                    label = { Text(stringResource(R.string.flights_airport)) },
                    trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = menuOpen) },
                    modifier = Modifier.menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable).fillMaxWidth(),
                )
                ExposedDropdownMenu(
                    expanded = menuOpen, onDismissRequest = { menuOpen = false },
                    containerColor = MaterialTheme.colorScheme.surface, tonalElevation = 3.dp,
                ) {
                    FinaviaAirports.ALL.forEach { ap ->
                        DropdownMenuItem(text = { Text("${ap.name} (${ap.iata})") }, onClick = { airport = ap.iata; menuOpen = false })
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ArkiFilterChip(selected = dir == FlightDir.DEP, onClick = { dir = FlightDir.DEP }, label = { Text(stringResource(R.string.flights_departures)) })
                ArkiFilterChip(selected = dir == FlightDir.ARR, onClick = { dir = FlightDir.ARR }, label = { Text(stringResource(R.string.flights_arrivals)) })
            }
            Spacer(Modifier.height(8.dp))
        }
        SearchTextField(value = query, onValueChange = { query = it }, placeholder = stringResource(R.string.flights_search_hint), onClear = { query = "" })
        if (query.isNotBlank()) {
            Spacer(Modifier.height(4.dp))
            Text(stringResource(R.string.flights_search_scope), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.height(12.dp))
        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            when {
                data == null -> Text(stringResource(R.string.flights_loading), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                list.isEmpty() -> Text(
                    if (query.isNotBlank()) {
                        stringResource(R.string.flights_no_results, query)
                    } else {
                        stringResource(
                            if (dir == FlightDir.DEP) R.string.flights_none_departures else R.string.flights_none_arrivals,
                            FinaviaAirports.name(airport),
                        )
                    },
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                else -> LazyColumn(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    items(list, key = { it.dir.name + it.airport + it.flightNo + it.scheduledMs }) { fl -> FlightCard(fl, showAirport = query.isNotBlank()) }
                    item { Spacer(Modifier.height(8.dp)) }
                }
            }
        }
        Column(modifier = Modifier.padding(vertical = 6.dp)) {
            Text(
                stringResource(R.string.flights_source),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                stringResource(R.string.flights_disclaimer),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 3.dp),
            )
        }
    }
}

@Composable
private fun FlightCard(f: Flight, showAirport: Boolean) {
    var expanded by remember(f.dir, f.flightNo, f.scheduledMs) { mutableStateOf(false) }
    val cat = FlightDisplay.category(f)
    val color = when (cat) {
        FlightStatusCat.CANCELLED -> Color(0xFFD32F2F)
        FlightStatusCat.DELAYED -> Color(0xFFE08A00)
        FlightStatusCat.ATTENTION -> ArkiTheme.colors.weatherAccent
        FlightStatusCat.COMPLETED -> MaterialTheme.colorScheme.onSurfaceVariant
        FlightStatusCat.ON_TIME -> MaterialTheme.colorScheme.primary
    }
    val dimmed = cat == FlightStatusCat.COMPLETED
    ArkiCard(onClick = { expanded = !expanded }, modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(18.dp).alpha(if (dimmed) 0.6f else 1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column {
                    val timeChanged = f.delayMin != 0L && (f.actualMs != null || f.estimatedMs != null)
                    if (timeChanged) {
                        Text(timeHm(f.scheduledMs), style = MaterialTheme.typography.bodySmall,
                            textDecoration = TextDecoration.LineThrough, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Text(timeHm(f.effectiveMs), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold,
                        color = if (cat == FlightStatusCat.DELAYED) color else MaterialTheme.colorScheme.onSurface)
                }
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(f.flightNo, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    val place = if (f.city.isNotBlank()) "${f.city} (${f.otherAirport})" else f.otherAirport
                    Text(stringResource(if (f.dir == FlightDir.ARR) R.string.flights_from else R.string.flights_to, place),
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (showAirport) {
                        Text(stringResource(R.string.flights_airport_line, FinaviaAirports.name(f.airport), f.airport),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                if (f.status.isNotBlank()) FlightStatusPill(flightStatusText(f), cat)
            }
            Row(modifier = Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(if (expanded) R.string.flights_hide_details else R.string.flights_show_details),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary,
                )
                Icon(
                    painterResource(R.drawable.mobile_ic_chevron_down_24),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp).rotate(if (expanded) 180f else 0f),
                )
            }
            AnimatedVisibility(visible = expanded) {
                Column(modifier = Modifier.padding(top = 6.dp)) {
                    val gateVal = f.gate?.let {
                        if (!f.gatePrev.isNullOrBlank() && f.gatePrev != f.gate) {
                            stringResource(R.string.flights_gate_changed, it, f.gatePrev)
                        } else {
                            it
                        }
                    }
                    DetailRow(stringResource(R.string.flights_gate), gateVal)
                    DetailRow(stringResource(R.string.flights_terminal), f.terminal)
                    if (f.dir == FlightDir.ARR) {
                        val baggage = FlightDisplay.baggage(f)?.let { b ->
                            if (b.belt != null) {
                                stringResource(R.string.flights_belt, b.belt) +
                                    (b.beltStatusRes?.let { " — " + stringResource(it) } ?: "") +
                                    (b.area?.let { "\n" + stringResource(R.string.flights_area_paren, it) } ?: "")
                            } else {
                                stringResource(R.string.flights_area, b.area.orEmpty())
                            }
                        }
                        DetailRow(stringResource(R.string.flights_baggage), baggage)
                    } else {
                        DetailRow(stringResource(R.string.flights_checkin), f.checkin)
                    }
                    DetailRow(stringResource(FlightDisplay.viaLabelRes(f.dir)), f.via.takeIf { it.isNotEmpty() }?.joinToString(" → "))
                    DetailRow(stringResource(R.string.flights_aircraft), f.aircraft?.let { ac -> if (!f.aircraftReg.isNullOrBlank()) "$ac · ${f.aircraftReg}" else ac })
                    val calls = listOfNotNull(
                        f.callGateMs?.let { stringResource(R.string.flights_call_gate, timeHm(it)) },
                        f.callBoardingMs?.let { stringResource(R.string.flights_call_boarding, timeHm(it)) },
                        f.callFinalMs?.let { stringResource(R.string.flights_call_final, timeHm(it)) },
                        f.callClosedMs?.let { stringResource(R.string.flights_call_closed, timeHm(it)) },
                    )
                    DetailRow(stringResource(R.string.flights_calls), calls.takeIf { it.isNotEmpty() }?.joinToString("  ·  "))
                    DetailRow(stringResource(R.string.flights_scheduled), timeHm(f.scheduledMs))
                    DetailRow(stringResource(R.string.flights_estimated), f.estimatedMs?.let { timeHm(it) })
                    DetailRow(stringResource(R.string.flights_actual), f.actualMs?.let { timeHm(it) })
                    DetailRow(stringResource(R.string.flights_codeshare), f.codeshares.takeIf { it.isNotEmpty() }?.joinToString(", "))
                }
            }
        }
    }
}

@Composable
private fun FlightStatusPill(status: String, cat: FlightStatusCat) {
    val bg: Color
    val fg: Color
    when (cat) {
        FlightStatusCat.ATTENTION -> { bg = Color(0xFF2E7D32); fg = Color.White }      // vihreä = Portille/Koneeseen
        FlightStatusCat.DELAYED -> { bg = Color(0xFFD32F2F); fg = Color.White }         // punainen = Arvioitu aika/Myöhässä
        FlightStatusCat.CANCELLED -> { bg = Color(0xFFB71C1C); fg = Color.White }       // tumma punainen = Peruttu
        FlightStatusCat.COMPLETED -> { bg = MaterialTheme.colorScheme.surfaceVariant; fg = MaterialTheme.colorScheme.onSurfaceVariant }
        FlightStatusCat.ON_TIME -> { bg = MaterialTheme.colorScheme.surfaceVariant; fg = MaterialTheme.colorScheme.onSurfaceVariant }
    }
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(bg)
            .padding(horizontal = 11.dp, vertical = 6.dp),
    ) {
        Text(status, color = fg, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.ExtraBold)
    }
}

@Composable
private fun DetailRow(label: String, value: String?) {
    if (value.isNullOrBlank()) return
    Row(modifier = Modifier.fillMaxWidth().padding(top = 6.dp)) {
        Text(label, style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.width(132.dp))
        Text(value, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
    }
}
