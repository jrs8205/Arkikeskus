package org.jrs82.fsclock.mobile.gps

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.state.ToggleableState
import androidx.preference.PreferenceManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.jrs82.fsclock.R
import org.jrs82.fsclock.mobile.BackupManager
import org.junit.Assert.*
import org.junit.Test
import org.robolectric.Robolectric
import org.robolectric.RuntimeEnvironment
import java.io.ByteArrayOutputStream

// Varmuuskopion avaimen pitää säilyä myös myöhemmissä versioissa.
internal const val SCALE_BAR_KEY = "gps_show_scale_bar"

class TripHistoryScaleBarSettingsRenderTest : TripHistoryRenderFixture() {
    @Test fun switchHasNameAndStateAndPersistsAcrossVisits() {
        val labels = listOf(
            Triple("fi-rFI", "Näytä mittakaava kartalla", "Näkyy GPS-nopeuden kartalla ja matkahistorian kartoilla."),
            Triple("sv-rSE", "Visa skala på kartan", "Visas på kartan i GPS-hastighet och på kartorna i Resehistorik."),
            Triple("en-rUS", "Show map scale", "Shown on the GPS speed map and the maps in Trip history."),
        )
        for ((language, title, help) in labels) {
            RuntimeEnvironment.setQualifiers("$language-w360dp-h800dp-port")
            RuntimeEnvironment.setFontScale(1.5f)
            Robolectric.buildActivity(ComponentActivity::class.java).setup().use { controller ->
                val activity = controller.get()
                val view = activity.window.decorView
                val prefs = PreferenceManager.getDefaultSharedPreferences(activity)
                prefs.edit().remove(SCALE_BAR_KEY).apply()
                var visit by mutableIntStateOf(0)
                activity.setContent {
                    MaterialTheme {
                        Column(Modifier.verticalScroll(rememberScrollState())) {
                            key(visit) {
                                CarSettingsContent(false, emptyMap(), emptySet(), null, emptyList(),
                                    { fail() }, { _, _ -> fail() }, { fail() }, { fail() })
                            }
                        }
                    }
                }
                text(view, activity.getString(R.string.car_switch))
                scrollToBottom(view)
                fun row(state: ToggleableState) = text(view, title).also {
                    assertEquals(Role.Switch, it.config[SemanticsProperties.Role])
                    assertEquals(state, it.config[SemanticsProperties.ToggleableState])
                    assertEquals(listOf(title, help), it.config[SemanticsProperties.Text].map { line -> line.text })
                }
                val initial = row(ToggleableState.On)
                text(view, activity.getString(R.string.gps_map_title).uppercase())
                assertTextFits(view, title)
                assertTextFits(view, help)
                click(initial)
                assertFalse(prefs.getBoolean(SCALE_BAR_KEY, true))
                row(ToggleableState.Off)
                visit++
                val reopened = row(ToggleableState.Off)
                assertNotEquals(initial.id, reopened.id)
                click(reopened)
                assertTrue(prefs.getBoolean(SCALE_BAR_KEY, false))
                row(ToggleableState.On)
            }
        }
    }
}

class TripHistoryScaleBarBackupRenderTest : TripHistoryRenderFixture() {
    @Test fun backupAndRestoreBothBooleanValues() {
        Robolectric.buildActivity(ComponentActivity::class.java).setup().use { controller ->
            val activity = controller.get()
            val prefs = PreferenceManager.getDefaultSharedPreferences(activity)
            for (show in listOf(false, true)) {
                prefs.edit().putBoolean(SCALE_BAR_KEY, show).apply()
                val bytes = ByteArrayOutputStream()
                runBlocking(Dispatchers.IO) { BackupManager.export(activity, bytes) }
                val saved = JSONObject(bytes.toString("UTF-8")).getJSONObject("prefs").getJSONObject(SCALE_BAR_KEY)
                assertEquals("bool", saved.getString("t"))
                assertEquals(show, saved.getBoolean("v"))
                prefs.edit().putBoolean(SCALE_BAR_KEY, !show).apply()
                runBlocking(Dispatchers.IO) { BackupManager.restore(activity, bytes.toByteArray().inputStream()) }
                assertEquals(show, prefs.getBoolean(SCALE_BAR_KEY, !show))
            }
        }
    }
}
