package com.carpio.tv.data

/**
 * Pone al día una tabla escribiendo solo lo que cambia: antes se borraba y reescribía entera en cada actualización.
 *
 * [old]: id -> posición de lo guardado. Las posiciones llevan huecos de [GAP]: algo nuevo en medio de la lista
 * entra en un hueco y no obliga a renumerar todo lo que va detrás.
 */
class Sync<T>(
    private val old: Map<Long, Int>,
    private val idOf: (T) -> Long,
    private val at: (T, Int) -> T,
    private val load: suspend (List<Long>) -> List<T>,
    private val put: suspend (List<T>) -> Unit,
    private val delete: suspend (List<Long>) -> Unit,
) {
    private val gone = HashSet(old.keys)
    private val pending = ArrayList<T>(CHUNK + 1)
    private var prev = 0
    // Sin huecos (primera vez, o guardado por una versión anterior): se numera todo de nuevo
    private val renumber = old.isEmpty() || (old.values.maxOrNull() ?: 0) / old.size < GAP / 4
    var written = 0; private set
    var removed = 0; private set

    /** Añade el siguiente elemento, en el orden de la lista. */
    suspend fun add(item: T) {
        pending += item
        if (pending.size > CHUNK) flush(CHUNK)
    }

    suspend fun finish() {
        flush(pending.size)
        gone.chunked(CHUNK).forEach { delete(it) }
        removed = gone.size
    }

    private suspend fun flush(n: Int) {
        if (n == 0) return
        val ready = (0 until n).map { k -> val i = pending[k]; at(i, place(idOf(i), pending.getOrNull(k + 1)?.let { old[idOf(it)] })) }
        repeat(n) { pending.removeAt(0) }
        val saved = load(ready.map(idOf)).associateBy(idOf)
        val changed = ready.filter { saved[idOf(it)] != it }
        if (changed.isNotEmpty()) put(changed)
        written += changed.size
        ready.forEach { gone.remove(idOf(it)) }
    }

    /** Conserva la posición guardada si sigue en orden; si no (nuevo o movido de sitio), justo detrás del anterior. */
    private fun place(id: Long, next: Int?): Int {
        val o = old[id]
        prev = when {
            renumber -> prev + GAP
            // Si el siguiente estaba antes que este, es este el que se ha movido
            o != null && o > prev && (next == null || next > o || next <= prev) -> o
            else -> prev + 1
        }
        return prev
    }

    companion object { const val GAP = 1000; const val CHUNK = 500 }
}
