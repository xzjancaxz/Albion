package com.dsh.albiontracker.data

/**
 * Error al consultar la API pública de precios de Albion Online Data Project.
 *
 * Cada instancia lleva un código estable ([ERR_NETWORK], [ERR_HTTP],
 * [ERR_PARSE]) y un detalle legible. La UI decide el mensaje; esta capa no
 * conoce recursos de Android.
 *
 * Portado de Java en la Fase 3 con la misma API: los dos constructores que ya
 * usaba el proyecto y los accesores `code()` y `detail()`.
 */
class PriceApiException @JvmOverloads constructor(
    private val errorCode: Int,
    detail: String?,
    cause: Throwable? = null
) : Exception(detail ?: "", cause) {

    /** Código del error: [ERR_NETWORK], [ERR_HTTP] o [ERR_PARSE]. */
    fun code(): Int = errorCode

    /** Detalle técnico (nunca se muestra tal cual al usuario). */
    fun detail(): String = message ?: ""

    companion object {
        private const val serialVersionUID = 1L

        /** Fallo de red: DNS, timeout, conexión rechazada, respuesta truncada. */
        const val ERR_NETWORK = 1

        /** El servidor respondió algo distinto de HTTP 200. */
        const val ERR_HTTP = 2

        /** El cuerpo no es el JSON esperado (o no se pudo codificar la petición). */
        const val ERR_PARSE = 3
    }
}
