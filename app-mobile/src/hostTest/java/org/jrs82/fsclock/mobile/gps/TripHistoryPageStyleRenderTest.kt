package org.jrs82.fsclock.mobile.gps

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.font.FontWeight
import org.jrs82.fsclock.R
import org.junit.Assert.*
import org.junit.Test
import org.robolectric.Robolectric
import org.robolectric.RuntimeEnvironment

class TripHistoryPageStyleRenderTest : TripHistoryRenderFixture() {
    @Test fun historyHasNoBackArrowAndUsesPageTitle() {
        Robolectric.buildActivity(ComponentActivity::class.java).setup().use { controller ->
            val activity = controller.get()
            seed(activity)
            activity.showHistory()
            val view = activity.window.decorView
            described(view, "2 trips")
            val title = assertTextFits(view, "Trip history")
            assertEquals(FontWeight.Bold, title.layoutInput.style.fontWeight)
            assertTrue(text(view, "Trip history").config.contains(SemanticsProperties.Heading))
            assertFalse(nodes(view).any { it.description() == "Back" })
        }
    }

}

class TripHistoryDashboardStyleRenderTest : TripHistoryRenderFixture() {
    @Test fun dashboardLandscapeHasNoBackArrow() {
        RuntimeEnvironment.setQualifiers("en-rUS-w891dp-h411dp-land")
        Robolectric.buildActivity(ComponentActivity::class.java).setup().use { controller ->
            val activity = controller.get()
            activity.setContent { MaterialTheme { GpsDashboardScreen({}, visible = false) } }
            val view = activity.window.decorView
            text(view, activity.getString(R.string.home_gps_title))
            assertFalse(nodes(view).any { it.description() == "Back" })
        }
    }

    @Test fun viewSelectorIsChipRow() {
        Robolectric.buildActivity(ComponentActivity::class.java).setup().use { controller ->
            val activity = controller.get()
            activity.setContent { MaterialTheme { ViewSelector(DashboardView.FULL, {}) } }
            val view = activity.window.decorView
            val chips = listOf(R.string.gps_view_basic, R.string.gps_view_trip, R.string.gps_view_full,
                R.string.gps_view_map).map { text(view, activity.getString(it)) }
            assertTrue(chips.zipWithNext().all { (left, right) -> left.boundsInRoot.right < right.boundsInRoot.left })
            assertEquals(listOf(false, false, true, false), chips.map { it.config.getOrNull(SemanticsProperties.Selected) })
        }
    }

}

class TripHistorySpacingRenderTest : TripHistoryRenderFixture() {
    @Test fun deleteButtonClearsBottomBySixteenDp() {
        RuntimeEnvironment.setQualifiers("en-rUS-w640dp-h360dp-land")
        Robolectric.buildActivity(ComponentActivity::class.java).setup().use { controller ->
            val activity = controller.get()
            seed(activity)
            activity.showHistory()
            val view = activity.window.decorView
            click(described(view, "1 trip"))
            text(view, "Started automatically · Ended automatically")
            scrollToBottom(view)
            val button = text(view, "Delete trip")
            val bottom = nodes(view).first().boundsInRoot.bottom
            val gap = (bottom - button.boundsInRoot.bottom) / view.resources.displayMetrics.density
            assertTrue("Bottom gap $gap dp", gap >= 15.99f)
        }
    }

}

class TripHistoryDeleteStyleRenderTest : TripHistoryRenderFixture() {
    @Test fun deleteTripButtonUsesErrorStyleAndKeepsUndo() {
        Robolectric.buildActivity(ComponentActivity::class.java).setup().use { controller ->
            val activity = controller.get()
            seed(activity)
            var errorColor = androidx.compose.ui.graphics.Color.Unspecified
            activity.setContent { MaterialTheme {
                errorColor = MaterialTheme.colorScheme.error
                TripHistoryScreen(true, {})
            } }
            val view = activity.window.decorView
            click(described(view, "1 trip"))
            scrollToBottom(view)
            val label = "Delete trip"
            assertEquals(errorColor, assertTextFits(view, label).layoutInput.style.color)
            click(text(view, label))
            click(text(view, activity.getString(R.string.gps_history_undo)))
            described(view, "1 trip")
        }
    }

}

class TripHistoryCarStyleRenderTest : TripHistoryRenderFixture() {
    @Test fun carSettingsUsesSwitchRowsAndSubHeaders() {
        Robolectric.buildActivity(ComponentActivity::class.java).setup().use { controller ->
            val activity = controller.get()
            activity.setContent { MaterialTheme {
                CarSettingsContent(true, mapOf("aa" to "Golf"), emptySet(), null, listOf(CarPermission.FINE),
                    {}, { _, _ -> }, {}, {})
            } }
            val view = activity.window.decorView
            assertEquals(Role.Switch, text(view, "Golf").config.getOrNull(SemanticsProperties.Role))
            for (key in listOf(R.string.car_cars, R.string.car_permissions)) {
                text(view, activity.getString(key).uppercase(java.util.Locale.US))
            }
        }
    }
}
