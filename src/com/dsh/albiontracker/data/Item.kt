package com.dsh.albiontracker.data

import java.util.Locale

/**
 * Objeto del catálogo: identidad del juego, nombres y nivel.
 *
 * Inmutable. La API es exactamente la de la versión Java (`id()`, `name()`,
 * `tierLabel()`…), así que ninguna pantalla ni consulta cambia; lo que se gana
 * es la comprobación de nulos del compilador y no arrastrar setters.
 *
 * Portado en la Fase 3.
 */
class Item {

    private val id: String
    private val name: String
    private var nameEs: String = ""
    private val category: String
    private val subcategory: String
    private val tier: Int
    private val enchant: Int
    private val blackMarket: Boolean

    /**
     * @param id identificador del juego (no vacío)
     * @param name nombre visible (no vacío)
     * @param category categoría real del juego (vacía → "Otros")
     * @param subcategory subcategoría libre (null → cadena vacía)
     * @param tier nivel (0 si el objeto no tiene)
     * @param enchant encantamiento (0 = sin encantamiento)
     * @param blackMarket true si se comercia en el Mercado Negro
     */
    constructor(
        id: String?,
        name: String?,
        category: String?,
        subcategory: String?,
        tier: Int,
        enchant: Int,
        blackMarket: Boolean
    ) {
        require(!id.isNullOrEmpty()) { "id vacío" }
        require(!name.isNullOrEmpty()) { "name vacío" }
        this.id = id!!
        this.name = name!!
        this.category = if (category.isNullOrEmpty()) DEFAULT_CATEGORY else category
        this.subcategory = subcategory ?: DEFAULT_SUBCATEGORY
        this.tier = tier
        this.enchant = enchant
        this.blackMarket = blackMarket
    }

    /** Constructor con nombre en español. */
    constructor(
        id: String?,
        name: String?,
        nameEs: String?,
        category: String?,
        subcategory: String?,
        tier: Int,
        enchant: Int,
        blackMarket: Boolean
    ) : this(id, name, category, subcategory, tier, enchant, blackMarket) {
        this.nameEs = nameEs ?: ""
    }

    fun nameEs(): String = nameEs

    /** Nombre según el idioma de la app (español si hay traducción). */
    fun localizedName(): String {
        return if (nameEs.isNotEmpty() && "es" == Locale.getDefault().language) nameEs else name
    }

    fun id(): String = id

    fun name(): String = name

    /** Categoría real del juego (nunca null). */
    fun category(): String = category

    /** Subcategoría del catálogo (puede ser vacía, nunca null). */
    fun subcategory(): String = subcategory

    fun tier(): Int = tier

    fun enchant(): Int = enchant

    /** True si el objeto se comercia en el Mercado Negro. */
    fun isBlackMarket(): Boolean = blackMarket

    /**
     * Nombre para pintar en listas: añade el encantamiento cuando lo hay.
     *
     * Ej.: `"Expert's Claymore .2"`; sin encantamiento, el nombre tal cual.
     */
    fun displayName(): String = if (enchant > 0) "$name .$enchant" else name

    /** Id de la línea: sin tier, sin encantamiento y sin sufijo `_LEVEL`. */
    fun lineId(): String {
        var value = id
        if (value.length > 3 && value[0] == 'T' && Character.isDigit(value[1])
            && value[2] == '_'
        ) {
            value = value.substring(3)
        }
        val at = value.indexOf('@')
        if (at >= 0) {
            value = value.substring(0, at)
        }
        val level = value.indexOf("_LEVEL")
        if (level >= 0) {
            value = value.substring(0, level)
        }
        return value
    }

    /** Nombre de la línea sin el adjetivo de tier (Adept's Battleaxe → Battleaxe). */
    fun lineName(): String {
        resourceFamily(LANG_EN)?.let { return it }
        val value = name
        for (prefix in PREFIXES_EN) {
            if (value.startsWith(prefix)) {
                return value.substring(prefix.length)
            }
        }
        return value
    }

    /**
     * Nombre de la línea en español, sin el adjetivo de tier ni el
     * encantamiento: `"Espada ancha del experto .2"` → `"Espada ancha"`.
     *
     * Sin `nameEs` devuelve cadena vacía (nunca null), para que
     * [localizedLineName] pueda caer al inglés.
     */
    fun lineNameEs(): String {
        resourceFamily(LANG_ES)?.let { return it }
        var value = nameEs.trim()
        if (value.isEmpty()) {
            return ""
        }
        val enchantAt = value.lastIndexOf(" .")
        if (enchantAt > 0 && enchantAt + 2 < value.length) {
            var digits = true
            for (i in enchantAt + 2 until value.length) {
                if (!Character.isDigit(value[i])) {
                    digits = false
                    break
                }
            }
            if (digits) {
                value = value.substring(0, enchantAt).trim()
            }
        }
        for (suffix in TIER_SUFFIXES_ES) {
            val at = value.length - suffix.length
            if (at > 0 && value.regionMatches(at, suffix, 0, suffix.length, true)) {
                return value.substring(0, at).trim()
            }
        }
        return value
    }

    /**
     * Nombre de la línea para la interfaz: el español sin adjetivo de tier
     * cuando el idioma es `"es"` y hay traducción; si no, [lineName].
     */
    fun localizedLineName(): String {
        if ("es" == Locale.getDefault().language) {
            val translated = lineNameEs()
            if (translated.isNotEmpty()) {
                return translated
            }
        }
        return lineName()
    }

    /**
     * Nombre base de una familia de recursos ("Madera"/"Wood", "Piedra"/"Stone"…),
     * o null si el objeto no es materia prima.
     *
     * <p>El nombre depende del idioma: [lineName] es el respaldo en inglés y no
     * debe devolver literales en español.</p>
     */
    private fun resourceFamily(language: String): String? {
        if (!id.startsWith("T")) {
            return null
        }
        val bar = id.indexOf('_')
        if (bar <= 1) {
            return null
        }
        val rest = id.substring(bar + 1)
        for (family in RESOURCE_FAMILIES) {
            if (rest.startsWith(family[0]) || rest.startsWith(family[1])) {
                return if (LANG_ES == language) family[2] else family[3]
            }
        }
        return null
    }

    /** ¿El objeto puede tener calidad? Solo equipo (armas, armaduras, capas…). */
    fun hasQuality(): Boolean {
        if (QualityFlags.isLoaded()) {
            return QualityFlags.isQuality(id)
        }
        return category in QUALITY_CATEGORIES
    }

    fun tierLabel(): String = if (enchant > 0) "T$tier.$enchant" else "T$tier"

    override fun toString(): String =
        "Item{$id, $name, $category/$subcategory, T$tier.$enchant" +
            (if (blackMarket) ", BM" else "") + "}"

    private companion object {
        private const val DEFAULT_CATEGORY = "Otros"
        private const val DEFAULT_SUBCATEGORY = ""

        private const val LANG_ES = "es"
        private const val LANG_EN = "en"

        /**
         * Familias de materia prima: prefijos del id, nombre en español y
         * nombre en inglés (el respaldo que usa [lineName]).
         */
        private val RESOURCE_FAMILIES = arrayOf(
            arrayOf("WOOD", "PLANKS", "Madera", "Wood"),
            arrayOf("ROCK", "STONEBLOCK", "Piedra", "Stone"),
            arrayOf("ORE", "METALBAR", "Mineral", "Ore"),
            arrayOf("FIBER", "CLOTH", "Fibra", "Fiber"),
            arrayOf("HIDE", "LEATHER", "Cuero", "Leather")
        )

        /** Adjetivos de tier en inglés que se quitan del nombre de la línea. */
        private val PREFIXES_EN = arrayOf(
            "Novice's ", "Journeyman's ", "Adept's ", "Expert's ",
            "Master's ", "Grandmaster's ", "Elder's "
        )

        /** Adjetivos de tier en español, del T3 al T8. */
        private val TIER_SUFFIXES_ES = arrayOf(
            " del obrero", " del iniciado", " del experto",
            " del maestro", " del gran maestro", " del anciano"
        )

        private val QUALITY_CATEGORIES = setOf(
            "Armas", "Armadura de Pecho", "Armadura de Cabeza", "Armadura de Pies",
            "Armas Secundarias", "Capas", "Bolsas", "Montura"
        )
    }
}
