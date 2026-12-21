package com.carpio.tv.data

private val VARIANTS = mapOf(
    'a' to "aAáÁàÀäÄâÂãÃåÅ", 'e' to "eEéÉèÈëËêÊ", 'i' to "iIíÍìÌïÏîÎ", 'o' to "oOóÓòÒöÖôÔõÕ",
    'u' to "uUúÚùÙüÜûÛ", 'n' to "nNñÑ", 'c' to "cCçÇ", 'y' to "yYýÝÿ",
)

private fun baseOf(c: Char): Char = VARIANTS.entries.firstOrNull { c in it.value }?.key ?: c.lowercaseChar()

/** Texto sin tildes y en minúsculas, para comparar. */
fun plain(s: String): String = buildString { s.forEach { append(baseOf(it)) } }

/**
 * Patrón GLOB de SQLite para buscar sin importar tildes ni mayúsculas ("espana" encuentra "España")
 * y con palabras sueltas en orden ("casa papel" encuentra "La casa de papel").
 */
fun globOf(q: String): String = q.trim().split(Regex("\\s+")).joinToString("*", "*", "*") { w ->
    buildString {
        w.forEach { c ->
            val v = VARIANTS[baseOf(c)]
            when {
                v != null -> append('[').append(v).append(']')
                c.isLetter() -> append('[').append(c.lowercaseChar()).append(c.uppercaseChar()).append(']')
                c == '*' || c == '?' || c == '[' -> append('[').append(c).append(']')
                else -> append(c)
            }
        }
    }
}

/** ¿Contiene [name] todas las palabras de [q], en orden? (mismo criterio que [globOf]). */
fun matches(name: String, q: String): Boolean {
    val n = plain(name); var from = 0
    q.trim().split(Regex("\\s+")).forEach { w -> val i = n.indexOf(plain(w), from); if (i < 0) return false; from = i + w.length }
    return true
}
