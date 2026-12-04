package com.dsh.albiontracker.data;

/**
 * Ciclo de vida de las órdenes de compra de la 9.4.0: tasas, estados y
 * devolución de unidades.
 *
 * <p>La tasa de publicación y la de modificación son el mismo <b>2,5 %</b>
 * sobre el valor de la orden (precio × cantidad), redondeado al sol más
 * cercano. El cálculo se delega en {@link SellListing#publicationFee(int, long)}
 * para que la orden de compra y la de venta no tengan dos aritméticas distintas
 * que se puedan separar con el tiempo.</p>
 *
 * <p>Reglas del ciclo (las mismas que aplica {@link TradeRepository}):</p>
 * <ul>
 *   <li><b>Publicar</b>: nace {@code open}, {@code fee_paid = tasa},
 *       {@code fee_lost = 0}, {@code closed_at = 0}.</li>
 *   <li><b>Modificar</b>: se cobra la tasa completa del valor nuevo (incluida
 *       la diferencia) y se acumula en {@code fee_paid}.</li>
 *   <li><b>Completar</b>: pasa a {@code filled}; la fila no se borra porque
 *       Operaciones necesita el historial.</li>
 *   <li><b>Cancelar</b>: pasa a {@code cancelled} y todo lo pagado se registra
 *       como pérdida ({@code fee_lost = fee_paid}).</li>
 *   <li><b>Cancelar una orden de venta</b>: las unidades no vendidas vuelven
 *       al Almacén con el coste original del lote.</li>
 * </ul>
 *
 * <p>Sin dependencias de Android: se prueba en la JVM sin base de datos.</p>
 */
public final class OrderCycle {

    /** Tabla lógica del libro de cargos para una orden de compra. */
    public static final String REF_TYPE = "order";

    /** Motivo del cargo de publicación en {@code fees.kind}. */
    public static final String KIND_PUBLICATION = "publication";

    /** Motivo del cargo de una modificación en {@code fees.kind}. */
    public static final String KIND_MODIFICATION = "modification";

    /** La orden está viva y admite unidades, cambios o cancelación. */
    public static final String STATUS_OPEN = "open";

    /** La orden se completó: todo lo pedido se recibió. */
    public static final String STATUS_FILLED = "filled";

    /** La orden se canceló: la fila se conserva como historial. */
    public static final String STATUS_CANCELLED = "cancelled";

    private OrderCycle() {
    }

    /**
     * Tasa de publicación o de modificación: 2,5 % del valor de la orden.
     *
     * @param quantity  unidades pedidas
     * @param unitPrice precio unitario en plata
     * @return tasa redondeada al sol más cercano (mitad hacia arriba)
     */
    public static long fee(int quantity, long unitPrice) {
        return SellListing.publicationFee(quantity, unitPrice);
    }

    /** Valor bruto de la orden: precio × cantidad (con tope, sin desbordar). */
    public static long total(int quantity, long unitPrice) {
        return SellListing.orderValue(quantity, unitPrice);
    }

    /**
     * Precio de los atajos −5 % / +5 % del diálogo de modificación, calculado
     * sobre el precio actual y redondeado al sol.
     *
     * <p>Delega en {@link SellListing#pricePercent(long, int)}: la orden de
     * compra y la de venta no pueden redondear distinto.</p>
     */
    public static long percentPrice(long unitPrice, int percent) {
        return SellListing.pricePercent(unitPrice, percent);
    }

    /**
     * Acumula un cargo nuevo a {@code fee_paid} sin desbordar.
     *
     * <p>Un valor imposible se queda en {@link Long#MAX_VALUE} en vez de
     * convertirse en negativo y falsear el historial.</p>
     */
    public static long accumulatedFee(long currentFeePaid, long newFee) {
        long paid = Math.max(0L, currentFeePaid);
        long fee = Math.max(0L, newFee);
        if (paid > Long.MAX_VALUE - fee) {
            return Long.MAX_VALUE;
        }
        return paid + fee;
    }

    /**
     * Una orden no puede pedir menos de lo que ya recibió.
     *
     * @param requested cantidad pedida nueva (debe ser al menos 1)
     * @param received  unidades ya recibidas
     */
    public static boolean validRequested(int requested, int received) {
        return requested >= 1 && requested >= received;
    }

    /**
     * Pérdida al cancelar una orden de compra: se pierde todo lo pagado.
     * El resultado nunca baja de 0.
     */
    public static long lossOnCancel(long feePaid) {
        return Math.max(0L, feePaid);
    }

    /**
     * Unidades que vuelven al Almacén al cancelar una orden de venta:
     * {@code listed - sold}, nunca negativo.
     */
    public static int unsoldUnits(int listed, int sold) {
        int left = Math.max(0, listed) - Math.max(0, sold);
        return left < 0 ? 0 : left;
    }

    /**
     * Nuevo {@code received} al aplicar una carta de compra completada: suma
     * las unidades de la carta con <b>tope</b> en lo pedido. Así dos avisos de
     * la misma orden no pueden dejar {@code received > requested}.
     *
     * @param requested unidades pedidas en la orden
     * @param received  unidades ya recibidas
     * @param quantity  unidades de la carta (se recortan a lo pendiente)
     */
    public static int cappedReceived(int requested, int received, int quantity) {
        int wanted = Math.max(0, requested);
        int got = Math.min(Math.max(0, received), wanted);
        int add = Math.max(0, quantity);
        int pending = wanted - got;
        return add >= pending ? wanted : got + add;
    }

    /**
     * Nuevo {@code sold} al aplicar una carta de venta completada: suma las
     * unidades vendidas con <b>tope</b> en lo publicado.
     *
     * @param listed   unidades publicadas
     * @param sold     unidades ya vendidas
     * @param quantity unidades de la carta (se recortan a lo pendiente)
     */
    public static int cappedSold(int listed, int sold, int quantity) {
        return cappedReceived(listed, sold, quantity);
    }

    /**
     * Progreso de una orden en tanto por ciento, redondeado al entero más
     * cercano y limitado a 0–100.
     *
     * <p>Es la cifra que la fila de Órdenes pinta a la derecha de «Llenadas x
     * de y»: 0 de 6 → 0 %, 3 de 6 → 50 % y 6 de 6 → 100 %. Sin objetivo (una
     * fila incompleta) no hay porcentaje que enseñar y devuelve 0.</p>
     *
     * @param filled unidades llenadas o vendidas
     * @param target unidades pedidas o publicadas
     */
    public static int progressPercent(int filled, int target) {
        int goal = Math.max(0, target);
        if (goal <= 0) {
            return 0;
        }
        long got = Math.min(Math.max(0, filled), goal);
        long percent = (got * 100L + goal / 2L) / goal;
        if (percent < 0L) {
            return 0;
        }
        return percent > 100L ? 100 : (int) percent;
    }

    /** True si el estado es uno de los tres del ciclo. */
    public static boolean isKnownStatus(String status) {
        return STATUS_OPEN.equals(status) || STATUS_FILLED.equals(status)
                || STATUS_CANCELLED.equals(status);
    }
}
