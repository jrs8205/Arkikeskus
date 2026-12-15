package org.jrs82.fsclock.mobile.gps

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import java.util.concurrent.Executors

/** Ohjaimen lukko järjestää mittaukset ja komennot. Yksi IO-jono säilyttää saman järjestyksen
 * myös matkaa vaihdettaessa. Mittaus- ja pääsäie eivät odota levykirjoitusta. */
internal class RouteRecorder(private val storage: RouteStorage) {
    private val worker = Executors.newSingleThreadExecutor { r -> Thread(r, "TripRoute").apply { isDaemon = true } }
    private val displayVersion = MutableStateFlow(0L)
    private var memory = ArrayList<RoutePoint>()
    // Koko listan tilannekuva tarvitaan vain näkyvälle kerääjälle. Taustalla erän lisäys on lineaarinen erän koossa.
    val points = displayVersion.map { synchronized(this) { memory.toList() } }.flowOn(Dispatchers.Default)
    private val batch = mutableListOf<RoutePoint>()
    private val displayBatch = mutableListOf<RoutePoint>()
    private var lastDisplayMs: Long? = null
    private var last: RoutePoint? = null
    @Volatile private var selected: String? = null

    private fun enqueue(action: () -> Unit) {
        worker.execute {
            try { action() }
            catch (e: RuntimeException) { logTripWarning("Could not update trip route", e) }
        }
    }

    fun recover(active: String?, pending: Set<String>) = enqueue { storage.recover(active, pending) }

    @Synchronized fun select(id: String?, interruptedAt: Long? = null) {
        flush()
        selected = id
        last = null
        lastDisplayMs = null
        displayBatch.clear()
        memory = ArrayList()
        displayVersion.value++
        if (id != null) enqueue {
            val saved = storage.read(id).points
            val end = saved.lastOrNull()
            if (interruptedAt != null && end != null && !end.compacted) {
                storage.end(id, end.segment, (interruptedAt - end.runMs).coerceAtLeast(0))
            }
            publish(id, saved)
        }
    }

    @Synchronized fun add(point: RoutePoint) {
        if (selected == null) return
        displayBatch += point
        if (lastDisplayMs?.let { point.runMs - it >= 4000 } != false) publishBatch()
        batch += point
        last = point
        if (point.runMs - batch.first().runMs >= 10000 || batch.size >= 128) flush()
    }

    private fun publishBatch() {
        val id = selected ?: return
        if (displayBatch.isEmpty()) return
        val next = displayBatch.toList()
        displayBatch.clear()
        lastDisplayMs = next.last().runMs
        enqueue {
            synchronized(this) {
                if (selected == id) {
                    memory.addAll(next)
                    displayVersion.value++
                }
            }
        }
    }

    @Synchronized fun flush() {
        publishBatch()
        val id = selected ?: return
        if (batch.isEmpty()) return
        val pending = batch.toList()
        batch.clear()
        enqueue { storage.append(id, pending) }
    }

    @Synchronized fun endSegment(totalMs: Long) {
        val id = selected ?: return
        val point = last ?: return
        flush()
        val tail = (totalMs - point.runMs).coerceAtLeast(0)
        enqueue { storage.end(id, point.segment, tail) }
        last = null
    }

    @Synchronized fun finish() {
        val id = selected ?: return
        flush()
        enqueue { publish(id, storage.finish(id).points) }
    }

    @Synchronized fun discard() {
        val id = selected ?: return
        batch.clear()
        select(null)
        enqueue { storage.discard(id) }
    }

    @Synchronized private fun publish(id: String, value: List<RoutePoint>) {
        if (selected == id) {
            memory = ArrayList(value)
            displayVersion.value++
        }
    }

    /** Vain IO-kutsujalle. Viennin pitää nähdä kaikki sitä edeltävät lopetukset. */
    fun awaitWrites() { worker.submit {}.get() }
}
