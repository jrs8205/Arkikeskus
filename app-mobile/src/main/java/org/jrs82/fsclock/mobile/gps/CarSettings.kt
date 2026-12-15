package org.jrs82.fsclock.mobile.gps

import android.Manifest
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import androidx.lifecycle.compose.LifecycleResumeEffect
import org.jrs82.fsclock.R
import org.jrs82.fsclock.mobile.GroupCard
import org.jrs82.fsclock.mobile.GroupDivider
import org.jrs82.fsclock.mobile.GroupRowClickable
import org.jrs82.fsclock.mobile.GroupRowSwitch
import org.jrs82.fsclock.mobile.SubHeader

internal enum class CarPermission(val label: Int, val permission: String?) {
    NEARBY(R.string.car_permission_nearby, if (Build.VERSION.SDK_INT >= 31) Manifest.permission.BLUETOOTH_CONNECT else null),
    FINE(R.string.car_permission_fine, Manifest.permission.ACCESS_FINE_LOCATION),
    BACKGROUND(R.string.car_permission_background, Manifest.permission.ACCESS_BACKGROUND_LOCATION),
    NOTIFICATIONS(R.string.car_permission_notifications, if (Build.VERSION.SDK_INT >= 33) Manifest.permission.POST_NOTIFICATIONS else null);

    fun missing(context: Context) = permission != null && !hasCarPermission(context, permission)
}

internal fun distinctCarNames(names: Map<String, String>): Map<String, String> {
    val counts = names.values.groupingBy { it }.eachCount()
    return names.mapValues { (address, name) ->
        if (counts.getValue(name) == 1) name else "$name (…${address.takeLast(5)})"
    }
}

@Composable
internal fun CarSettings() {
    val context = LocalContext.current
    val prefs = remember(context) { AutoTripPrefs(context) }
    var revision by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(context) {
        revision++
        val receiver = object : android.content.BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) { revision++ }
        }
        val filter = android.content.IntentFilter(android.bluetooth.BluetoothAdapter.ACTION_STATE_CHANGED).apply {
            addAction(android.bluetooth.BluetoothDevice.ACTION_BOND_STATE_CHANGED)
        }
        androidx.core.content.ContextCompat.registerReceiver(context, receiver, filter,
            androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED)
        var registered = true
        onPauseOrDispose {
            if (registered) {
                context.unregisterReceiver(receiver)
                registered = false
            }
        }
    }
    val missing = remember(revision) { CarPermission.entries.filter { it.missing(context) } }
    // Pika-asetukset voivat peittää ikkunan ilman uutta onResume-kutsua.
    val focused = androidx.compose.ui.platform.LocalWindowInfo.current.isWindowFocused
    val pairs = remember(revision, focused) { pairedCars(context) }
    var pending by rememberSaveable { mutableStateOf<String?>(null) }
    var askInOrder by rememberSaveable { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        val last = pending?.let(CarPermission::valueOf)
        val next = if (askInOrder && last != null && !last.missing(context))
            CarPermission.entries.firstOrNull { it.missing(context) } else null
        pending = next?.name
        if (next == null) askInOrder = false
        revision++
    }
    // Avainta vaihdetaan vain käyttäjän painalluksesta tai myönnetyn edellisen luvan jälkeen.
    var launched by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(pending) {
        val step = pending?.let(CarPermission::valueOf)
        if (step == null) { launched = null; return@LaunchedEffect }
        if (launched != step.name) {
            launched = step.name
            val permission = step.permission ?: return@LaunchedEffect
            val permissions = if (step == CarPermission.FINE)
                arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION, permission) else arrayOf(permission)
            launcher.launch(permissions)
        }
    }
    CarSettingsContent(prefs.enabled, pairs.cars, prefs.selected, pairs.issue, missing, { on ->
        prefs.enable(on)
        askInOrder = on
        pending = if (on) missing.firstOrNull()?.name else null
        revision++
    }, { address, on -> prefs.select(address, on, pairs.cars[address]); revision++ }, { step ->
        askInOrder = false
        // Tarkka sijainti pyydetään ennen taustasijaintia myös yksittäisestä korjauspainikkeesta.
        pending = if (step == CarPermission.BACKGROUND && CarPermission.FINE in missing) CarPermission.FINE.name else step.name
    }, {
        context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)))
    }, prefs.selectedNames())
}

@Composable
internal fun CarSettingsContent(enabled: Boolean, pairs: Map<String, String>, selected: Set<String>,
    issue: PairingIssue?, missing: List<CarPermission>, onEnable: (Boolean) -> Unit,
    onSelect: (String, Boolean) -> Unit, onRequest: (CarPermission) -> Unit, openSettings: () -> Unit,
    savedNames: Map<String, String> = emptyMap()) {
    Column(Modifier.fillMaxWidth()) {
        GroupCard {
            GroupRowSwitch(stringResource(R.string.car_switch), subtitle = stringResource(R.string.car_help),
                leadingIconRes = R.drawable.mobile_ic_car_24, checked = enabled, onCheckedChange = onEnable)
        }
        SubHeader(stringResource(R.string.car_cars))
        val names = distinctCarNames((pairs.keys + selected).associateWith { pairs[it] ?: savedNames[it] ?: it })
        if (names.isNotEmpty()) GroupCard {
            names.entries.sortedBy { it.value }.forEachIndexed { index, (address, label) ->
                if (index > 0) GroupDivider()
                val name = if (issue == null && address !in pairs) stringResource(R.string.car_unpaired, label) else label
                GroupRowSwitch(name, leadingIconRes = R.drawable.mobile_ic_car_24, checked = address in selected,
                    onCheckedChange = { onSelect(address, it) })
            }
        }
        val hint = when (issue) {
            PairingIssue.PERMISSION -> R.string.car_nearby_explanation
            PairingIssue.OFF -> R.string.car_bluetooth_off
            PairingIssue.NO_ADAPTER -> R.string.car_no_adapter
            PairingIssue.UNKNOWN -> R.string.car_paired_unknown
            null -> if (pairs.isEmpty()) R.string.car_pair else null
        }
        val hintPadding = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
        if (hint != null) GpsHint(stringResource(hint), hintPadding)
        if (enabled && selected.isEmpty()) GpsHint(stringResource(R.string.car_no_selection), hintPadding)
        val steps = if (enabled) missing else missing.filter { it == CarPermission.NEARBY }
        if (steps.isNotEmpty()) {
            SubHeader(stringResource(R.string.car_permissions))
            GroupCard {
                for (step in steps) {
                    GroupRowClickable(stringResource(step.label), leadingIconRes = R.drawable.mobile_ic_info_24,
                        showChevron = true, onClick = { onRequest(step) })
                    GroupDivider()
                }
                GroupRowClickable(stringResource(R.string.car_open_settings), leadingIconRes = R.drawable.mobile_ic_settings_24,
                    showChevron = true, onClick = openSettings)
            }
        }
        SubHeader(stringResource(R.string.gps_map_title))
        GroupCard {
            val prefs = rememberDashboardPrefs()
            GroupRowSwitch(stringResource(R.string.gps_show_scale_bar), subtitle = stringResource(R.string.gps_show_scale_bar_help),
                leadingIconRes = R.drawable.mobile_ic_location_24, checked = rememberShowScaleBar(prefs)) { show ->
                prefs.edit { putBoolean(GpsDashboardModel.KEY_SHOW_SCALE_BAR, show) }
            }
        }
    }
}
