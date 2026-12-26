package com.carpio.tv

import com.carpio.tv.data.Sync
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class SyncTest {
    data class R(val id: Long, val name: String, val idx: Int)
    private val db = HashMap<Long, R>()

    /** Sincroniza y comprueba que lo guardado queda exactamente igual que la lista, en su orden. Devuelve (escritos, borrados). */
    private fun sync(items: List<Pair<Long, String>>): Pair<Int, Int> = runBlocking {
        val s = Sync(db.values.associate { it.id to it.idx }, R::id, { r, i -> r.copy(idx = i) },
            { ids -> ids.mapNotNull { db[it] } }, { l -> l.forEach { db[it.id] = it } }, { ids -> ids.forEach { db.remove(it) } })
        items.forEach { s.add(R(it.first, it.second, 0)) }
        s.finish()
        assertEquals(items, db.values.sortedBy { it.idx }.map { it.id to it.name })
        assertEquals(items.size, db.values.map { it.idx }.toSet().size)
        s.written to s.removed
    }
    private val base = (1L..3000L).map { it to "n$it" }

    @Test fun sinCambiosNoEscribe() { assertEquals(3000 to 0, sync(base)); assertEquals(0 to 0, sync(base)) }
    @Test fun nuevoEnMedio() { sync(base); assertEquals(2 to 0, sync(base.take(10) + (9001L to "a") + (9002L to "b") + base.drop(10))) }
    @Test fun nuevoAlPrincipioYAlFinal() { sync(base); assertEquals(2 to 0, sync(listOf(9001L to "a") + base + (9002L to "b"))) }
    @Test fun borradoYRenombrado() { sync(base); assertEquals(1 to 5, sync(base.drop(5).map { if (it.first == 700L) 700L to "x" else it })) }
    @Test fun movido() {
        sync(base)
        assertTrue(sync(listOf(base.last()) + base.dropLast(1)).first <= 2)
        assertTrue(sync(base).first <= 2)
    }
    @Test fun muchosNuevosEnUnHueco() { sync(base); sync(base.take(5) + (10_001L..12_500L).map { it to "z" } + base.drop(5)); sync(base) }
    @Test fun ordenAlAzarYVersionAnterior() {
        val rnd = java.util.Random(1)
        base.forEachIndexed { i, (id, n) -> db[id] = R(id, n, i) }   // guardado sin huecos por una versión anterior
        repeat(20) { sync(base.shuffled(rnd).take(500 + rnd.nextInt(2500))) }
    }
}
