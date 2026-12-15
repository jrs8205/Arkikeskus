package org.jrs82.fsclock.mobile.gps

import android.os.PowerManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import org.jrs82.fsclock.mobile.map.*
import org.junit.Assert.*
import org.junit.Test
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf

class TripHistoryMapVisibilityRenderTest : TripHistoryRenderFixture() {
    @Test fun rendererIsDisposedWhenScreenOffOrHiddenAndStopsWithActivity() {
        Robolectric.buildActivity(ComponentActivity::class.java).setup().use { controller ->
            val activity = controller.get()
            val power = shadowOf(activity.getSystemService(PowerManager::class.java))
            power.turnScreenOn(true)
            var visible by mutableStateOf(true)
            var gate: MapLifecycleGate? = null
            var creates = 0
            var disposals = 0
            activity.setContent { CompositionLocalProvider(LocalTripMap provides { _, modifier ->
                val owner = rememberMapLifecycleGate()
                SideEffect { gate = owner }
                DestroyMapOnDispose(owner)
                DisposableEffect(Unit) { creates++; onDispose { disposals++ } }
                Box(modifier)
                noMapScale
            }) { TripMap(MapFrame(emptyList()), "Route", visible, Modifier.fillMaxSize()) } }
            val view = activity.window.decorView
            fun awaitCounts(expectedCreates: Int, expectedDisposals: Int) {
                awaitNode(view, "map creates=$expectedCreates disposals=$expectedDisposals") {
                    creates == expectedCreates && disposals == expectedDisposals
                }
            }
            awaitCounts(1, 0)
            power.turnScreenOn(false)
            awaitCounts(1, 1)
            power.turnScreenOn(true)
            awaitCounts(2, 1)
            visible = false
            awaitCounts(2, 2)
            visible = true
            awaitCounts(3, 2)
            controller.pause().stop()
            shadowOf(android.os.Looper.getMainLooper()).idle()
            assertTrue(checkNotNull(gate).lifecycle.currentState <= androidx.lifecycle.Lifecycle.State.CREATED)
        }
    }
}
