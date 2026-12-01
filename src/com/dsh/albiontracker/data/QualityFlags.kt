package com.dsh.albiontracker.data

import java.util.Collections

/**
 * Objetos que de verdad tienen calidades (`maxqualitylevel > 1` en el juego).
 *
 * Portado de Java en la Fase 3. La API pública es idéntica (`@JvmStatic`), así
 * que ninguna llamada cambia; lo que se gana es la comprobación de nulos del
 * compilador de Kotlin.
 */
object QualityFlags {

    @Volatile
    private var ids: Set<String>? = null

    /** Guarda la lista cargada de la base de datos. */
    @JvmStatic
    fun install(loaded: Set<String>) {
        ids = Collections.unmodifiableSet(HashSet(loaded))
    }

    /** ¿Se cargó ya la lista? */
    @JvmStatic
    fun isLoaded(): Boolean = ids != null

    /** ¿El id (sin `@N`) admite calidades? */
    @JvmStatic
    fun isQuality(itemId: String?): Boolean {
        val current = ids ?: return false
        val id = itemId ?: return false
        val at = id.indexOf('@')
        val base = if (at > 0) id.substring(0, at) else id
        return current.contains(base)
    }
}
