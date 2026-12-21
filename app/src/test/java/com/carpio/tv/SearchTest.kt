package com.carpio.tv

import com.carpio.tv.data.globOf
import com.carpio.tv.data.matches
import org.junit.Assert.*
import org.junit.Test

class SearchTest {
    @Test fun sinTildesNiMayusculas() {
        assertTrue(matches("ESPAÑA Directo", "espana"))
        assertTrue(matches("La Casa de Papel (2017)", "casa papel"))
        assertTrue(matches("Canción", "CANCIÓN"))
        assertFalse(matches("La Casa de Papel", "papel casa"))
        assertFalse(matches("Otra cosa", "casa"))
    }
    @Test fun patronGlob() {
        assertEquals("*", globOf("").replace("**", "*"))
        assertEquals("*4[kK]*", globOf(" 4k "))
        assertEquals("*[*][[][?]*", globOf("*[?"))
        assertEquals("*[bB][nNñÑ]*[dD]*", globOf("bñ  D"))
    }
}
