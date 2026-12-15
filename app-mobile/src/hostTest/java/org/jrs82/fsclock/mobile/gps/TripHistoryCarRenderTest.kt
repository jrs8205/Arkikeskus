package org.jrs82.fsclock.mobile.gps

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import org.jrs82.fsclock.R
import org.junit.Assert.*
import org.junit.Test
import org.robolectric.Robolectric

class TripHistoryCarRenderTest : TripHistoryRenderFixture() {
    @Test fun duplicateCarNamesShowAddressSuffix() {
        Robolectric.buildActivity(ComponentActivity::class.java).setup().use { controller ->
            val activity = controller.get()
            var chosen = ""
            activity.setContent { MaterialTheme {
                CarSettingsContent(false, mapOf("00:11:22:33:E0:EC" to "Golf", "00:11:22:33:FE:ED" to "Golf"),
                    emptySet(), null, emptyList(), {}, { address, _ -> chosen = address }, {}, {})
            } }
            val view = activity.window.decorView
            click(text(view, "Golf (…E0:EC)"))
            assertEquals("00:11:22:33:E0:EC", chosen)
            click(text(view, "Golf (…FE:ED)"))
            assertEquals("00:11:22:33:FE:ED", chosen)
        }
    }

    @Test fun pairingUnavailableShowsReason() {
        val reasons = mapOf(PairingIssue.PERMISSION to R.string.car_nearby_explanation,
            PairingIssue.OFF to R.string.car_bluetooth_off, PairingIssue.NO_ADAPTER to R.string.car_no_adapter,
            PairingIssue.UNKNOWN to R.string.car_paired_unknown)
        for ((reason, res) in reasons) {
            Robolectric.buildActivity(ComponentActivity::class.java).setup().use { controller ->
                val activity = controller.get()
                var requested: CarPermission? = null
                activity.setContent { MaterialTheme {
                    CarSettingsContent(false, emptyMap(), emptySet(), reason,
                        if (reason == PairingIssue.PERMISSION) listOf(CarPermission.NEARBY) else emptyList(),
                        {}, { _, _ -> }, { requested = it }, {})
                } }
                val view = activity.window.decorView
                text(view, activity.getString(res))
                if (reason == PairingIssue.PERMISSION) {
                    click(text(view, activity.getString(R.string.car_permission_nearby)))
                    assertEquals(CarPermission.NEARBY, requested)
                }
            }
        }
    }

    @Test fun selectedCarKeepsNameWhenPairingUnknown() {
        Robolectric.buildActivity(ComponentActivity::class.java).setup().use { controller ->
            val activity = controller.get()
            AutoTripPrefs(activity).apply { select("old", true); select("saved", true, "Volvo") }
            val prefs = AutoTripPrefs(activity)
            activity.setContent { MaterialTheme {
                CarSettingsContent(false, emptyMap(), prefs.selected, PairingIssue.OFF, emptyList(), {},
                    { _, _ -> }, {}, {}, prefs.selectedNames())
            } }
            text(activity.window.decorView, "Volvo")
            text(activity.window.decorView, "old")
        }
    }
}
