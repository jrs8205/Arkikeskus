package org.jrs82.fsclock.mobile.gps

import android.content.SharedPreferences
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.preference.PreferenceManager

/**
 * Mittariston ja karttojen asetukset. Luku on tyyppiturvallinen: varmuuskopiosta voi palautua
 * avain eri tyyppisenä, ja silloin käytetään oletusta eikä kaaduta joka avauksella.
 */
object DashboardPrefs {
    fun view(prefs: SharedPreferences): DashboardView = try {
        DashboardView.fromPref(prefs.getString(GpsDashboardModel.KEY_VIEW, null))
    } catch (e: ClassCastException) {
        DashboardView.BASIC
    }

    fun keepScreenOn(prefs: SharedPreferences): Boolean = try {
        prefs.getBoolean(GpsDashboardModel.KEY_KEEP_SCREEN_ON, false)
    } catch (e: ClassCastException) {
        false
    }

    fun showScaleBar(prefs: SharedPreferences): Boolean = try {
        prefs.getBoolean(GpsDashboardModel.KEY_SHOW_SCALE_BAR, true)
    } catch (e: ClassCastException) {
        true
    }
}

@Composable
internal fun rememberDashboardPrefs(): SharedPreferences {
    val context = LocalContext.current
    return remember(context) { PreferenceManager.getDefaultSharedPreferences(context) }
}

/** Myös asetussivun alla auki pysyvä kartta seuraa kytkintä. */
@Composable
internal fun rememberShowScaleBar(prefs: SharedPreferences = rememberDashboardPrefs()): Boolean {
    var show by remember(prefs) { mutableStateOf(DashboardPrefs.showScaleBar(prefs)) }
    DisposableEffect(prefs) {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == null || key == GpsDashboardModel.KEY_SHOW_SCALE_BAR) show = DashboardPrefs.showScaleBar(prefs)
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        show = DashboardPrefs.showScaleBar(prefs)
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    return show
}
